package redisqueue

import (
	"context"
	"errors"
	"fmt"
	"strings"
	"time"

	"github.com/redis/go-redis/v9"

	"file-sync-system/crawler-worker-go/internal/config"
)

const releaseLockScript = "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end"

type Queue struct {
	cfg    config.Config
	Client redis.UniversalClient
}

type Message struct {
	ID     string
	Fields map[string]string
}

func New(cfg config.Config, client redis.UniversalClient) *Queue {
	return &Queue{cfg: cfg, Client: client}
}

func NewRedisClient(cfg config.Config) (redis.UniversalClient, error) {
	options, err := redis.ParseURL(cfg.RedisURL)
	if err != nil {
		return nil, err
	}
	return redis.NewClient(options), nil
}

func (q *Queue) EnsureGroup(ctx context.Context) error {
	err := q.Client.XGroupCreateMkStream(ctx, q.cfg.TaskStream, q.cfg.ConsumerGroup, "0").Err()
	if err == nil {
		return nil
	}
	if errors.Is(err, redis.Nil) {
		return nil
	}
	if isBusyGroup(err) {
		return nil
	}
	return err
}

func (q *Queue) ClaimPending(ctx context.Context, capacity int) ([]Message, error) {
	if capacity <= 0 {
		return nil, nil
	}
	count := min(q.cfg.PendingClaimCount, capacity)
	result, _, err := q.Client.XAutoClaim(ctx, &redis.XAutoClaimArgs{
		Stream:   q.cfg.TaskStream,
		Group:    q.cfg.ConsumerGroup,
		Consumer: q.cfg.ConsumerName,
		MinIdle:  q.cfg.PendingClaimIdle,
		Start:    "0-0",
		Count:    int64(count),
	}).Result()
	if err != nil {
		return nil, err
	}
	return convertMessages(result), nil
}

func (q *Queue) ReadNew(ctx context.Context, capacity int) ([]Message, error) {
	if capacity <= 0 {
		return nil, nil
	}
	count := min(q.cfg.StreamReadCount, capacity)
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
		messages = append(messages, convertMessages(stream.Messages)...)
	}
	return messages, nil
}

func (q *Queue) Ack(ctx context.Context, messageID string) error {
	return q.Client.XAck(ctx, q.cfg.TaskStream, q.cfg.ConsumerGroup, messageID).Err()
}

func (q *Queue) AcquireTaskLock(ctx context.Context, taskID, lockValue string) (bool, error) {
	return q.Client.SetNX(ctx, TaskLockKey(q.cfg, taskID), lockValue, maxDuration(time.Second, q.cfg.TaskLockTTL)).Result()
}

func (q *Queue) RefreshTaskLock(ctx context.Context, taskID, lockValue string) error {
	key := TaskLockKey(q.cfg, taskID)
	current, err := q.Client.Get(ctx, key).Result()
	if err == redis.Nil {
		return errors.New("task lock no longer exists")
	}
	if err != nil {
		return err
	}
	if current != lockValue {
		return errors.New("task lock value changed")
	}
	return q.Client.PExpire(ctx, key, maxDuration(time.Second, q.cfg.TaskLockTTL)).Err()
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

func convertMessages(messages []redis.XMessage) []Message {
	result := make([]Message, 0, len(messages))
	for _, message := range messages {
		fields := make(map[string]string, len(message.Values))
		for key, value := range message.Values {
			fields[key] = toString(value)
		}
		result = append(result, Message{ID: message.ID, Fields: fields})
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
