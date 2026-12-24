// Package uaaschedule coordinates UAA chapter reads across workers and online readers.
package uaaschedule

import (
	"context"
	"crypto/rand"
	"errors"
	"fmt"
	"log"
	mathrand "math/rand/v2"
	"strconv"
	"sync"
	"time"

	"github.com/redis/go-redis/v9"

	"file-sync-system/crawler-worker-go/internal/model"
)

type Scheduler struct {
	client redis.UniversalClient
	prefix string
	delay  time.Duration
	jitter time.Duration
}

func New(client redis.UniversalClient, delay, jitter time.Duration) *Scheduler {
	return &Scheduler{client: client, prefix: "crawler:{uaa}:account:", delay: delay, jitter: jitter}
}

// 所有候选在同一条 Redis 脚本内选择并登记。候选顺序由章节权限策略决定。
var assign = redis.NewScript(`
local t=redis.call('TIME')
local now=t[1]*1000+math.floor(t[2]/1000)
local best,load,quota=nil,nil,nil
for i=2,#KEYS do
  local key=KEYS[i]
  redis.call('ZREMRANGEBYSCORE',key,'-inf',now)
  local n=redis.call('ZCARD',key)
  local left=tonumber(ARGV[i])
  if key==KEYS[1] and redis.call('ZSCORE',key,ARGV[1]) then best=i; break end
  if not best or n<load or (n==load and left>quota) then best=i; load=n; quota=left end
end
if KEYS[1]~=KEYS[best] then redis.call('ZREM',KEYS[1],ARGV[1]) end
redis.call('ZADD',KEYS[best],now+30000,ARGV[1])
redis.call('EXPIRE',KEYS[best],60)
return best-1
`)

// 状态独立于任务进度，不覆盖 WS 上的阶段、百分比和错误消息。
var publish = redis.NewScript(`
local t=redis.call('TIME')
local now=t[1]*1000+math.floor(t[2]/1000)
redis.call('ZREMRANGEBYSCORE',KEYS[1],'-inf',now)
redis.call('ZADD',KEYS[1],now+30000,ARGV[1])
redis.call('EXPIRE',KEYS[1],60)
local info=cjson.encode({owner=ARGV[1],accountId=tonumber(ARGV[2]),state=ARGV[3],
  position=tonumber(ARGV[4]),tasks=redis.call('ZCARD',KEYS[1])})
redis.call('SET',KEYS[2],info,'EX',15)
return 1
`)

var detach = redis.NewScript(`
redis.call('ZREM',KEYS[1],ARGV[1])
local value=redis.call('GET',KEYS[2])
if value and cjson.decode(value).owner==ARGV[1] then redis.call('DEL',KEYS[2]) end
return 1
`)

type Task struct {
	ctx                       context.Context
	active                    map[int64]Status
	pending, saved, completed int
	s                         *Scheduler
	id                        string
	owner                     string
	mu                        sync.Mutex
	account                   int64
	state                     string
	pos                       int64
	cancel                    context.CancelFunc
	done                      chan struct{}
}

func (s *Scheduler) Start(ctx context.Context, id string) *Task {
	ctx, cancel := context.WithCancel(ctx)
	t := &Task{ctx: ctx, s: s, id: id, owner: rand.Text(), cancel: cancel, done: make(chan struct{})}
	go func() {
		defer close(t.done)
		ticker := time.NewTicker(2 * time.Second)
		defer ticker.Stop()
		for {
			select {
			case <-ctx.Done():
				return
			case <-ticker.C:
				t.mu.Lock()
				if t.active != nil {
					if _, err := t.allocate(ctx, "heartbeat", ""); err != nil {
						t.cancel()
					}
				}
				t.publish(ctx)
				t.mu.Unlock()
			}
		}
	}()
	return t
}

func (t *Task) members(id int64) string {
	return t.s.prefix + strconv.FormatInt(id, 10) + ":tasks"
}

func (t *Task) keys() []string {
	return []string{t.members(t.account), t.s.prefix + "task:" + t.id}
}

func (t *Task) Close() {
	t.cancel()
	<-t.done
	if t.active != nil {
		ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
		defer cancel()
		t.allocate(ctx, "close", "")
	}
	if t.account != 0 || t.active != nil {
		ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
		defer cancel()
		if err := detach.Run(ctx, t.s.client, t.keys(), t.owner).Err(); err != nil {
			log.Printf("UAA 解除账户分配失败 task=%s: %v", t.id, err)
		}
	}
}

func (t *Task) publish(ctx context.Context) {
	if t.active != nil {
		t.publishFair(ctx)
	} else if t.account > 0 {
		if err := publish.Run(ctx, t.s.client, t.keys(), t.owner, t.account, t.state, t.pos).Err(); err != nil && ctx.Err() == nil {
			log.Printf("UAA 调度状态写入失败 task=%s: %v", t.id, err)
		}
	}
}

func (t *Task) update(ctx context.Context, id int64, state string, position int64) {
	t.mu.Lock()
	defer t.mu.Unlock()
	if t.active != nil {
		row := Status{id, state, position, 1}
		if t.active[id] != row {
			t.active[id] = row
			t.publishFair(ctx)
		}
		return
	}
	if t.state != state || t.pos != position {
		t.state, t.pos = state, position
		t.publish(ctx)
	}
}

// Choose receives only eligible accounts of one permission tier.
func (t *Task) Choose(ctx context.Context, candidates []model.AccountItem) (model.AccountItem, error) {
	t.mu.Lock()
	defer t.mu.Unlock()
	if len(candidates) == 0 {
		return model.AccountItem{}, errors.New("没有可分配的 UAA 账户")
	}
	keys := []string{t.members(t.account)}
	args := []any{t.owner}
	for _, account := range candidates {
		keys = append(keys, t.members(account.ID))
		left := account.TodayRemaining
		if account.DailyChapterLimit <= 0 {
			left = 1<<31 - 1
		}
		args = append(args, left)
	}
	index, err := assign.Run(ctx, t.s.client, keys, args...).Int()
	if err != nil {
		return model.AccountItem{}, fmt.Errorf("分配 UAA 账户失败: %w", err)
	}
	selected := candidates[index-1]
	t.account, t.state, t.pos = selected.ID, "ASSIGNED", 0
	t.publish(ctx)
	return selected, nil
}

// 队列中只保留尚未放行的请求。等待者用短租约保活，持有者独立续租。
// 在线阅读与采集共用队列，崩溃的等待者在下次轮询时自动清理。
var enter = redis.NewScript(`
local t=redis.call('TIME')
local now=t[1]*1000+math.floor(t[2]/1000)
local stale=redis.call('ZRANGEBYSCORE',KEYS[2],'-inf',now)
for _,v in ipairs(stale) do redis.call('ZREM',KEYS[1],v) end
redis.call('ZREMRANGEBYSCORE',KEYS[2],'-inf',now)
if not redis.call('ZSCORE',KEYS[1],ARGV[1]) then
  redis.call('ZADD',KEYS[1],redis.call('INCR',KEYS[3]),ARGV[1])
end
redis.call('ZADD',KEYS[2],now+5000,ARGV[1])
for i=1,3 do redis.call('EXPIRE',KEYS[i],60) end
local pos=redis.call('ZRANK',KEYS[1],ARGV[1])
if pos==0 and redis.call('SET',KEYS[4],ARGV[1],'NX','PX',30000) then
  redis.call('ZREM',KEYS[1],ARGV[1])
  redis.call('ZREM',KEYS[2],ARGV[1])
  return 0
end
return pos+1
`)

var leave = redis.NewScript(`
redis.call('ZREM',KEYS[1],ARGV[1])
redis.call('ZREM',KEYS[2],ARGV[1])
if redis.call('GET',KEYS[4])==ARGV[1] then redis.call('DEL',KEYS[4]) end
return 1
`)

var renew = redis.NewScript(`
if redis.call('GET',KEYS[1])==ARGV[1] then return redis.call('PEXPIRE',KEYS[1],30000) end
return 0
`)

type ReadFunc func(context.Context) error

func (t *Task) Read(ctx context.Context, accountID int64, fn ReadFunc) error {
	return t.s.read(ctx, accountID, t, fn)
}

func (s *Scheduler) Online(ctx context.Context, accountID int64, fn ReadFunc) error {
	return s.read(ctx, accountID, nil, fn)
}

func (s *Scheduler) read(ctx context.Context, accountID int64, task *Task, fn ReadFunc) error {
	if accountID <= 0 {
		return fn(ctx)
	}
	key := s.prefix + strconv.FormatInt(accountID, 10)
	keys := []string{key + ":queue", key + ":live", key + ":seq", key + ":lock"}
	token := rand.Text()
	defer func() {
		cleanup, cancel := context.WithTimeout(context.Background(), 3*time.Second)
		defer cancel()
		if err := leave.Run(cleanup, s.client, keys, token).Err(); err != nil {
			log.Printf("UAA 释放正文请求失败 account=%d: %v", accountID, err)
		}
		if task != nil {
			task.update(ctx, accountID, "ASSIGNED", 0)
		}
	}()
	for {
		position, err := enter.Run(ctx, s.client, keys, token).Int64()
		if err != nil {
			return fmt.Errorf("UAA 正文排队失败: %w", err)
		}
		if position == 0 {
			break
		}
		if task != nil {
			task.update(ctx, accountID, "WAITING", position)
		}
		select {
		case <-ctx.Done():
			return ctx.Err()
		case <-time.After(250 * time.Millisecond):
		}
	}
	readCtx, cancel := context.WithCancel(ctx)
	done := make(chan struct{})
	go func() {
		defer close(done)
		ticker := time.NewTicker(8 * time.Second)
		defer ticker.Stop()
		for {
			select {
			case <-readCtx.Done():
				return
			case <-ticker.C:
				ok, err := renew.Run(readCtx, s.client, keys[3:], token).Int()
				if err != nil || ok != 1 {
					cancel()
					return
				}
			}
		}
	}()
	defer func() { cancel(); <-done }()
	// 先取得独占权，再等待原有的完整间隔，避免两个任务的 sleep 同时结束。
	if task != nil {
		task.update(ctx, accountID, "INTERVAL", 0)
	}
	delay := s.delay
	if s.jitter > 0 {
		delay += time.Duration(mathrand.Int64N(int64(s.jitter)*2)) - s.jitter
	}
	select {
	case <-readCtx.Done():
		return readCtx.Err()
	case <-time.After(delay):
	}
	if task != nil {
		task.update(ctx, accountID, "READING", 0)
	}
	if err := readCtx.Err(); err != nil {
		return err
	}
	return fn(readCtx)
}
