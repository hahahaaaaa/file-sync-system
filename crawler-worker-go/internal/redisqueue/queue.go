package redisqueue

import (
	"context"
	"errors"
	"fmt"
	"strings"
	"sync"
	"time"

	"github.com/redis/go-redis/v9"

	"file-sync-system/crawler-worker-go/internal/config"
)

const releaseLockScript = "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end"

// noBlock 让 go-redis 不下发 BLOCK 参数（真正非阻塞）。Block: 0 会被下发成
// `BLOCK 0`＝永久阻塞，见 XReadGroupArgs.Block 的用法（stream_commands.go: if a.Block >= 0）。
const noBlock time.Duration = -1 * time.Millisecond

type Queue struct {
	cfg    config.Config
	Client redis.UniversalClient

	// messageStream 记录消息来自哪个 Stream：追更任务走独立 Stream，ACK 必须回到原 Stream。
	streamMu      sync.Mutex
	messageStream map[string]string
}

type Message struct {
	ID     string
	Fields map[string]string
	// Stream 记录消息来源 Stream（追更 / 普通），用于 ACK 回到正确队列。
	Stream string
}

func New(cfg config.Config, client redis.UniversalClient) *Queue {
	return &Queue{cfg: cfg, Client: client, messageStream: map[string]string{}}
}

// taskStreams 返回需要建组 / 消费的 Stream：追更 Stream 优先，其次普通任务 Stream。
func (q *Queue) taskStreams() []string {
	streams := make([]string, 0, 2)
	if strings.TrimSpace(q.cfg.FollowTaskStream) != "" {
		streams = append(streams, q.cfg.FollowTaskStream)
	}
	streams = append(streams, q.cfg.TaskStream)
	return streams
}

func NewRedisClient(cfg config.Config) (redis.UniversalClient, error) {
	options, err := redis.ParseURL(cfg.RedisURL)
	if err != nil {
		return nil, err
	}
	return redis.NewClient(options), nil
}

func (q *Queue) EnsureGroup(ctx context.Context) error {
	for _, stream := range q.taskStreams() {
		err := q.Client.XGroupCreateMkStream(ctx, stream, q.cfg.ConsumerGroup, "0").Err()
		if err == nil || errors.Is(err, redis.Nil) || isBusyGroup(err) {
			continue
		}
		return err
	}
	return nil
}

func (q *Queue) ClaimPending(ctx context.Context, capacity int) ([]Message, error) {
	if capacity <= 0 {
		return nil, nil
	}
	count := min(q.cfg.PendingClaimCount, capacity)
	messages := make([]Message, 0, count)
	for _, stream := range q.taskStreams() {
		if len(messages) >= count {
			break
		}
		result, _, err := q.Client.XAutoClaim(ctx, &redis.XAutoClaimArgs{
			Stream:   stream,
			Group:    q.cfg.ConsumerGroup,
			Consumer: q.cfg.ConsumerName,
			MinIdle:  q.cfg.PendingClaimIdle,
			Start:    "0-0",
			Count:    int64(count - len(messages)),
		}).Result()
		if err != nil && !errors.Is(err, redis.Nil) {
			return messages, err
		}
		messages = append(messages, convertMessages(result, stream)...)
	}
	q.track(messages)
	return messages, nil
}

func (q *Queue) ReadNew(ctx context.Context, capacity int) ([]Message, error) {
	if capacity <= 0 {
		return nil, nil
	}
	count := min(q.cfg.StreamReadCount, capacity)
	// 1) 先非阻塞 drain 追更 Stream：追更优先级高于普通采集（D20）
	if follow := strings.TrimSpace(q.cfg.FollowTaskStream); follow != "" {
		streams, err := q.Client.XReadGroup(ctx, &redis.XReadGroupArgs{
			Group:    q.cfg.ConsumerGroup,
			Consumer: q.cfg.ConsumerName,
			Streams:  []string{follow, ">"},
			Count:    int64(count),
			// 注意：go-redis 的 Block 语义是「>= 0 才下发 BLOCK 参数」，因此
			// Block: 0 会被翻译成 `BLOCK 0`（Redis 侧＝永久阻塞），不是「不阻塞」。
			// 追更 Stream 为空时这里会永久卡住，普通采集任务再也读不到（线上任务长期 PENDING 事故）。
			// 想不阻塞必须传负数（不追加 BLOCK 参数）。
			Block: noBlock,
		}).Result()
		if err != nil && !errors.Is(err, redis.Nil) {
			return nil, err
		}
		messages := make([]Message, 0)
		for _, stream := range streams {
			messages = append(messages, convertMessages(stream.Messages, follow)...)
		}
		if len(messages) > 0 {
			q.track(messages)
			return messages, nil
		}
	}
	// 2) 追更队列为空时才阻塞消费普通任务 Stream
	streams, err := q.Client.XReadGroup(ctx, &redis.XReadGroupArgs{
		Group:    q.cfg.ConsumerGroup,
		Consumer: q.cfg.ConsumerName,
		Streams:  []string{q.cfg.TaskStream, ">"},
		Count:    int64(count),
		Block:    q.cfg.StreamBlock,
	}).Result()
	if err == redis.Nil {
		return nil, nil
	}
	if err != nil {
		return nil, err
	}
	messages := make([]Message, 0)
	for _, stream := range streams {
		messages = append(messages, convertMessages(stream.Messages, q.cfg.TaskStream)...)
	}
	q.track(messages)
	return messages, nil
}

func (q *Queue) track(messages []Message) {
	for _, message := range messages {
		q.rememberStream(message.ID, message.Stream)
	}
}

func (q *Queue) Ack(ctx context.Context, messageID string) error {
	q.streamMu.Lock()
	stream := q.messageStream[messageID]
	delete(q.messageStream, messageID)
	q.streamMu.Unlock()
	if stream == "" {
		stream = q.cfg.TaskStream
	}
	return q.Client.XAck(ctx, stream, q.cfg.ConsumerGroup, messageID).Err()
}

func (q *Queue) rememberStream(messageID, stream string) {
	if messageID == "" || stream == "" {
		return
	}
	q.streamMu.Lock()
	q.messageStream[messageID] = stream
	q.streamMu.Unlock()
}

func (q *Queue) AcquireTaskLock(ctx context.Context, taskID, lockValue string) (bool, error) {
	return q.Client.SetNX(ctx, TaskLockKey(q.cfg, taskID), lockValue, maxDuration(time.Second, q.cfg.TaskLockTTL)).Result()
}

func (q *Queue) RefreshTaskLock(ctx context.Context, taskID, lockValue string) error {
	key := TaskLockKey(q.cfg, taskID)
	const renew = "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('pexpire', KEYS[1], ARGV[2]) else return 0 end"
	ok, err := q.Client.Eval(ctx, renew, []string{key}, lockValue, maxDuration(time.Second, q.cfg.TaskLockTTL).Milliseconds()).Int()
	if err != nil {
		return err
	}
	if ok != 1 {
		return errors.New("task lock value changed")
	}
	return nil
}

func (q *Queue) ReleaseTaskLock(ctx context.Context, taskID, lockValue string) error {
	_, err := q.Client.Eval(ctx, releaseLockScript, []string{TaskLockKey(q.cfg, taskID)}, lockValue).Result()
	return err
}

func TaskLockKey(cfg config.Config, taskID string) string {
	return cfg.CheckpointPrefix + ":" + taskID + ":lock"
}

func TaskLockValue(messageID string, fields map[string]string) string {
	if fields["queueToken"] != "" {
		return fields["queueToken"]
	}
	return messageID
}

func RefreshInterval(cfg config.Config) time.Duration {
	ttl := maxDuration(time.Second, cfg.TaskLockTTL)
	configured := cfg.TaskLockRefresh
	if configured <= 0 {
		configured = time.Minute
	}
	upper := ttl / 3
	if upper < time.Second {
		upper = time.Second
	}
	if configured > upper {
		return upper
	}
	if configured < time.Second {
		return time.Second
	}
	return configured
}

func convertMessages(messages []redis.XMessage, stream string) []Message {
	result := make([]Message, 0, len(messages))
	for _, message := range messages {
		fields := make(map[string]string, len(message.Values))
		for key, value := range message.Values {
			fields[key] = toString(value)
		}
		result = append(result, Message{ID: message.ID, Fields: fields, Stream: stream})
	}
	return result
}

func toString(value any) string {
	if value == nil {
		return ""
	}
	if typed, ok := value.(string); ok {
		return typed
	}
	return fmt.Sprint(value)
}

func isBusyGroup(err error) bool {
	return err != nil && strings.Contains(err.Error(), "BUSYGROUP")
}

func maxDuration(a, b time.Duration) time.Duration {
	if a > b {
		return a
	}
	return b
}
