package uaaschedule

import (
	"context"
	"crypto/rand"
	"encoding/json"
	"errors"
	"strconv"
	"time"

	"github.com/redis/go-redis/v9"
)

// One entry per live task, not per chapter. Never queue a whole book on
// an account. ARGV contains only owner, operation, eligible IDs and task ID.
var allocate = redis.NewScript(`
local t=redis.call('TIME')
local now=t[1]*1000+math.floor(t[2]/1000)
local owner,op=ARGV[1],ARGV[2]
local rows=redis.call('HGETALL',KEYS[1])
local tasks,busy={},{}
for i=1,#rows,2 do
  local r=cjson.decode(rows[i+1])
  if r.untilMs<=now then
    redis.call('HDEL',KEYS[1],rows[i])
  else
    tasks[rows[i]]=r
    for id,_ in pairs(r.held) do busy[id]=true end
  end
end
if op=='close' then return redis.call('HDEL',KEYS[1],owner) end
local me=tasks[owner]
if not me and op~='start' then return -1 end
me=me or {id=ARGV[4],held={},want={},turn=0}
tasks[owner]=me
me.untilMs=now+15000
local chosen=0
if op=='release' then me.held[ARGV[3]]=nil end
if op=='claim' then
  me.want={}
  local ids=cjson.decode(ARGV[3])
  for _,id in ipairs(ids) do me.want[id]=true end
  me.ready=now+1500
  local function count(row)
    local n=0
    for _,_ in pairs(row.held) do n=n+1 end
    return n
  end
  for _,id in ipairs(ids) do
    if not busy[id] then
      local best=me
      for _,r in pairs(tasks) do
        if r.want[id] and r.ready>now and
            (count(r)<count(best) or (count(r)==count(best) and
            (r.turn<best.turn or (r.turn==best.turn and r.id<best.id)))) then best=r end
      end
      if best==me then
        me.held[id]=true
        me.want={}
        me.turn=redis.call('INCR',KEYS[2])
        chosen=tonumber(id)
        break
      end
    end
  end
end
redis.call('HSET',KEYS[1],owner,cjson.encode(me))
redis.call('EXPIRE',KEYS[1],60)
return chosen
`)

type Status struct {
	AccountID int64  `json:"accountId"`
	State     string `json:"state"`
	Position  int64  `json:"position"`
	Tasks     int    `json:"tasks"`
}

func (t *Task) allocate(ctx context.Context, op, arg string) (int64, error) {
	n, err := allocate.Run(ctx, t.s.client, []string{t.s.prefix + "dispatch", t.s.prefix + "turn"},
		t.owner, op, arg, t.id).Int64()
	if err == nil && n < 0 {
		err = errors.New("UAA 调度租约失效")
	}
	return n, err
}

func (t *Task) EnableFair(ctx context.Context) error {
	t.mu.Lock()
	defer t.mu.Unlock()
	if _, err := t.allocate(ctx, "start", ""); err != nil {
		return err
	}
	t.active = make(map[int64]Status)
	return nil
}

func (t *Task) Claim(ctx context.Context, ids []int64, pending, saved, completed int) (int64, error) {
	keys := make([]string, len(ids))
	for i, id := range ids {
		keys[i] = strconv.FormatInt(id, 10)
	}
	raw, _ := json.Marshal(keys)
	t.mu.Lock()
	defer t.mu.Unlock()
	changed := t.pending != pending || t.saved != saved || t.completed != completed
	t.pending, t.saved, t.completed = pending, saved, completed
	id, err := t.allocate(ctx, "claim", string(raw))
	if err == nil && id > 0 {
		t.active[id] = Status{id, "ASSIGNED", 0, 1}
		changed = true
	}
	if err == nil && changed {
		t.publishFair(ctx)
	}
	return id, err
}

func (t *Task) Release(id int64) error {
	ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
	defer cancel()
	t.mu.Lock()
	defer t.mu.Unlock()
	_, err := t.allocate(ctx, "release", strconv.FormatInt(id, 10))
	delete(t.active, id)
	t.publishFair(ctx)
	return err
}

// Count a waiting task only while its request is fresh, once per account.
var sharedCounts = redis.NewScript(`
local t=redis.call('TIME')
local now=t[1]*1000+math.floor(t[2]/1000)
local users,counts={},{}
for _,raw in ipairs(redis.call('HVALS',KEYS[1])) do
  local r=cjson.decode(raw)
  if r.untilMs>now then
    for i,id in ipairs(ARGV) do
      users[i]=users[i] or {}
      counts[i]=counts[i] or 0
      if not users[i][r.id] and (r.held[id] or (r.want[id] and r.ready>now)) then
        users[i][r.id]=true
        counts[i]=counts[i]+1
      end
    end
  end
end
return counts`)

func (t *Task) publishFair(ctx context.Context) {
	rows := make([]Status, 0, len(t.active))
	ids := make([]any, 0, len(t.active))
	for _, row := range t.active {
		rows = append(rows, row)
		ids = append(ids, row.AccountID)
	}
	if len(ids) > 0 {
		counts, err := sharedCounts.Run(ctx, t.s.client, []string{t.s.prefix + "dispatch"}, ids...).Int64Slice()
		if err == nil && len(counts) == len(rows) {
			for i := range rows {
				rows[i].Tasks = int(counts[i])
			}
		}
	}
	data, _ := json.Marshal(map[string]any{"owner": t.owner, "accounts": rows,
		"pendingChapters": t.pending, "savedChapters": t.saved, "completedPrefix": t.completed})
	t.s.client.Set(ctx, t.s.prefix+"task:"+t.id, data, 15*time.Second)
}

// Hold the source chapter until storage acknowledges it. A second task
// rechecks persisted content after the first owner completes.
type ChapterLease struct {
	task       *Task
	key, token string
	stop       context.CancelFunc
	done       chan struct{}
}

var unlockChapter = redis.NewScript(`
if redis.call('GET',KEYS[1])==ARGV[1] then
  if ARGV[2]=='1' then redis.call('SET',KEYS[2],'1','EX',300) end
  return redis.call('DEL',KEYS[1])
end
return 0`)

func (t *Task) LockChapter(ctx context.Context, source string) (*ChapterLease, bool, error) {
	key := t.s.prefix + "chapter:" + source
	token := rand.Text()
	ok, err := t.s.client.SetNX(ctx, key, token, 30*time.Second).Result()
	if !ok || err != nil {
		return nil, false, err
	}
	live, cancel := context.WithCancel(ctx)
	l := &ChapterLease{t, key, token, cancel, make(chan struct{})}
	go func() {
		defer close(l.done)
		ticker := time.NewTicker(8 * time.Second)
		defer ticker.Stop()
		for {
			select {
			case <-live.Done():
				return
			case <-ticker.C:
				ok, err := renew.Run(live, t.s.client, []string{key}, token).Int()
				if live.Err() == nil && (err != nil || ok != 1) {
					t.cancel()
					return
				}
			}
		}
	}()
	n, err := t.s.client.Exists(ctx, key+":saved").Result()
	if err != nil {
		l.Close(false)
		return nil, false, err
	}
	return l, n > 0, nil
}

func (l *ChapterLease) Close(saved bool) {
	l.stop()
	<-l.done
	ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
	defer cancel()
	unlockChapter.Run(ctx, l.task.s.client, []string{l.key, l.key + ":saved"}, l.token, saved)
}

func (t *Task) Context() context.Context { return t.ctx }
