package checkpoint

import (
	"context"
	"encoding/json"
	"fmt"
	"sort"

	"github.com/redis/go-redis/v9"

	"file-sync-system/crawler-worker-go/internal/config"
	"file-sync-system/crawler-worker-go/internal/model"
)

type Store interface {
	Get(ctx context.Context, key string) (string, error)
	Set(ctx context.Context, key string, value string) error
	Del(ctx context.Context, key string) error
}

type RedisStore struct {
	Client redis.UniversalClient
}

func (s RedisStore) Get(ctx context.Context, key string) (string, error) {
	value, err := s.Client.Get(ctx, key).Result()
	if err == redis.Nil {
		return "", nil
	}
	return value, err
}

func (s RedisStore) Set(ctx context.Context, key string, value string) error {
	return s.Client.Set(ctx, key, value, 0).Err()
}

func (s RedisStore) Del(ctx context.Context, key string) error {
	return s.Client.Del(ctx, key).Err()
}

type TaskCheckpoint struct {
	store  Store
	key    string
	taskID string
	State  State
}

type State struct {
	Refs             []model.DetailRef      `json:"refs,omitempty"`
	Total            int                    `json:"total,omitempty"`
	NextIndex        int                    `json:"nextIndex,omitempty"`
	CurrentIndex     int                    `json:"currentIndex,omitempty"`
	CurrentRef       *model.DetailRef       `json:"currentRef,omitempty"`
	LastSuccessIndex int                    `json:"lastSuccessIndex,omitempty"`
	SuccessCount     int                    `json:"successCount,omitempty"`
	FailedCount      int                    `json:"failedCount,omitempty"`
	SuccessIDs       []string               `json:"successIds,omitempty"`
	FailedRefs       map[string]FailedRef   `json:"failedRefs,omitempty"`
	FirstFailed      *int                   `json:"firstFailedIndex,omitempty"`
	LastRetryCount   int                    `json:"lastRetryCount,omitempty"`
	Phase            string                 `json:"phase,omitempty"`
	ProgressPercent  int                    `json:"progressPercent,omitempty"`
	Message          string                 `json:"message,omitempty"`
	CurrentURL       string                 `json:"currentUrl,omitempty"`
	Extra            map[string]interface{} `json:"-"`
}

type FailedRef struct {
	Index   int             `json:"index"`
	Ref     model.DetailRef `json:"ref"`
	Message string          `json:"message"`
}

func New(cfg config.Config, taskID string, store Store) *TaskCheckpoint {
	return &TaskCheckpoint{
		store:  store,
		key:    fmt.Sprintf("%s:%s:checkpoint", cfg.CheckpointPrefix, taskID),
		taskID: taskID,
		State: State{
			FailedRefs: map[string]FailedRef{},
		},
	}
}

func (c *TaskCheckpoint) Key() string {
	return c.key
}

func (c *TaskCheckpoint) Load(ctx context.Context) error {
	raw, err := c.store.Get(ctx, c.key)
	if err != nil || raw == "" {
		return err
	}
	var state State
	if err := json.Unmarshal([]byte(raw), &state); err != nil {
		c.State = State{FailedRefs: map[string]FailedRef{}}
		return nil
	}
	if state.FailedRefs == nil {
		state.FailedRefs = map[string]FailedRef{}
	}
	c.State = state
	return nil
}

func (c *TaskCheckpoint) Save(ctx context.Context) error {
	encoded, err := json.Marshal(c.State)
	if err != nil {
		return err
	}
	return c.store.Set(ctx, c.key, string(encoded))
}

func (c *TaskCheckpoint) Clear(ctx context.Context) error {
	c.State = State{FailedRefs: map[string]FailedRef{}}
	return c.store.Del(ctx, c.key)
}

func (c *TaskCheckpoint) SaveRefs(ctx context.Context, refs []model.DetailRef, resetCounts bool) error {
	c.State.Refs = refs
	c.State.Total = len(refs)
	if c.State.NextIndex < 0 {
		c.State.NextIndex = 0
	}
	if resetCounts {
		c.State.SuccessCount = 0
		c.State.FailedCount = 0
		c.State.SuccessIDs = []string{}
		c.State.FailedRefs = map[string]FailedRef{}
		c.State.FirstFailed = nil
	} else if c.State.FailedRefs == nil {
		c.State.FailedRefs = map[string]FailedRef{}
	}
	return c.Save(ctx)
}

func (c *TaskCheckpoint) Refs() []model.DetailRef {
	return c.State.Refs
}

func (c *TaskCheckpoint) HasRefs() bool {
	return len(c.State.Refs) > 0
}

func (c *TaskCheckpoint) NextIndex() int {
	return max(0, c.State.NextIndex)
}

func (c *TaskCheckpoint) SuccessIDs() map[string]bool {
	ids := map[string]bool{}
	for _, id := range c.State.SuccessIDs {
		ids[id] = true
	}
	return ids
}

func (c *TaskCheckpoint) FailedRefs() map[string]FailedRef {
	if c.State.FailedRefs == nil {
		c.State.FailedRefs = map[string]FailedRef{}
	}
	return c.State.FailedRefs
}

func (c *TaskCheckpoint) RetryStartIndex() *int {
	var result *int
	for _, failed := range c.FailedRefs() {
		index := failed.Index
		if result == nil || index < *result {
			copied := index
			result = &copied
		}
	}
	return result
}

// ReopenLastSuccess 修复旧版先记成功、再因额度暂停的断点。只回退当前书，
// 不清空列表、已完成的其它书或失败记录。调用方在上报新阶段前保存断点。
func (c *TaskCheckpoint) ReopenLastSuccess() bool {
	state := &c.State
	i := state.CurrentIndex
	if state.Phase != "saving" || state.CurrentRef == nil || i < 0 || i >= len(state.Refs) || state.LastSuccessIndex != i {
		return false
	}
	key := RefKey(*state.CurrentRef)
	ids := c.SuccessIDs()
	if RefKey(state.Refs[i]) != key || !ids[key] {
		return false
	}
	delete(ids, key)
	state.SuccessIDs = sortedKeys(ids)
	state.SuccessCount = max(0, state.SuccessCount-1)
	state.NextIndex = min(c.NextIndex(), i)
	state.LastSuccessIndex = 0
	for j := i - 1; j >= 0; j-- {
		if ids[RefKey(state.Refs[j])] {
			state.LastSuccessIndex = j
			break
		}
	}
	return true
}

func (c *TaskCheckpoint) MarkRunning(ctx context.Context, index int, ref model.DetailRef) error {
	c.State.CurrentIndex = index
	c.State.CurrentRef = &ref
	return c.Save(ctx)
}

func (c *TaskCheckpoint) MarkSuccess(ctx context.Context, index int, ref model.DetailRef, successIncrement int) error {
	key := RefKey(ref)
	successIDs := c.SuccessIDs()
	alreadySuccessful := successIDs[key]
	successIDs[key] = true
	delete(c.FailedRefs(), key)
	c.State.SuccessIDs = sortedKeys(successIDs)
	c.State.NextIndex = max(c.NextIndex(), index+1)
	c.State.LastSuccessIndex = index
	c.State.FailedCount = len(c.FailedRefs())
	if !alreadySuccessful {
		c.State.SuccessCount += max(0, successIncrement)
	}
	return c.Save(ctx)
}

// FilterRefs 从 checkpoint 的 refs 里剔除命中的条目（任务 options.skipSourceIds 白名单），
// 并把依赖下标的进度字段一起重排。
//
// 背景（任务 26 事故）：白名单原先只在「重新发现列表」时生效，续跑直接用 cp.Refs()，
// 于是编辑任务加了白名单之后点「运行/重试」仍然会把命中的书完整采集一遍。
//
// 剔除 refs 元素会让后面的下标整体前移，所以必须同时重算：
//   - FailedRefs[].Index（MarkFailure 记录的是绝对下标，不重算会把失败点指到别的书上）；
//   - NextIndex（续跑起点）与 CurrentIndex / LastSuccessIndex；
//   - SuccessCount / FailedCount（以过滤后的 refs 为准重新计数）。
//
// 已经成功过的条目被白名单剔除时，只把它的 key 从 SuccessIDs 里移除，不重新抓取：
// 用户说的是「别再采集这本」，不是「把这本删掉重来」。
//
// 返回被剔除的 refs 与过滤后的总数；没有可剔除的条目时不动状态、不写 Redis。
func (c *TaskCheckpoint) FilterRefs(ctx context.Context, skip func(model.DetailRef) bool) ([]model.DetailRef, error) {
	if len(c.State.Refs) == 0 || skip == nil {
		return nil, nil
	}
	// 旧下标 → 旧 ref：重排失败点时按 key 取回原始 ref，避免引用被过滤掉的条目。
	oldRefs := make([]model.DetailRef, len(c.State.Refs))
	copy(oldRefs, c.State.Refs)

	kept := make([]model.DetailRef, 0, len(c.State.Refs))
	removed := make([]model.DetailRef, 0)
	newIndexOf := make(map[string]int, len(c.State.Refs))
	for _, ref := range c.State.Refs {
		if skip(ref) {
			removed = append(removed, ref)
			continue
		}
		newIndexOf[RefKey(ref)] = len(kept)
		kept = append(kept, ref)
	}
	if len(removed) == 0 {
		return nil, nil
	}

	beforeNextIndex := c.NextIndex()
	c.State.Refs = kept
	c.State.Total = len(kept)

	// 失败点重排：只保留仍在 refs 里的条目，index 改成过滤后的下标。
	failed := make(map[string]FailedRef, len(c.State.FailedRefs))
	minFailedIndex := -1
	for key, entry := range c.FailedRefs() {
		newIndex, ok := newIndexOf[key]
		if !ok {
			continue
		}
		entry.Index = newIndex
		failed[key] = entry
		if minFailedIndex < 0 || newIndex < minFailedIndex {
			minFailedIndex = newIndex
		}
	}
	c.State.FailedRefs = failed
	c.State.FailedCount = len(failed)
	if minFailedIndex >= 0 {
		firstFailed := minFailedIndex
		c.State.FirstFailed = &firstFailed
	} else {
		c.State.FirstFailed = nil
	}

	// 成功 key 只保留仍在 refs 里的（被剔除的条目不再参与续跑判重）。
	keptKeys := make(map[string]bool, len(kept))
	for _, ref := range kept {
		keptKeys[RefKey(ref)] = true
	}
	successIDs := make(map[string]bool, len(c.State.SuccessIDs))
	for _, key := range c.State.SuccessIDs {
		if keptKeys[key] {
			successIDs[key] = true
		}
	}
	c.State.SuccessIDs = sortedKeys(successIDs)
	c.State.SuccessCount = len(successIDs)

	// 续跑起点：过滤前的水位在旧 refs 里对应「前面已经有 beforeNextIndex 条」。
	// 直译为过滤后下标会越界到没处理过的书，所以按「旧下标在 [0, beforeNextIndex) 里还剩几条」重算。
	// 注意不能把 beforeNextIndex 再和 len(旧 refs) 取小：MarkFailure 会把 nextIndex 推过末尾，
	// 那种情况下「前面已处理」的本来就是全部旧 refs。
	processed := 0
	for index := 0; index < beforeNextIndex && index < len(oldRefs); index++ {
		if _, ok := newIndexOf[RefKey(oldRefs[index])]; ok {
			processed++
		}
	}
	c.State.NextIndex = processed

	// 当前条目 / 最后成功位置同样按过滤后的下标重算；指向被剔除条目就清空。
	if c.State.CurrentRef != nil {
		if newIndex, ok := newIndexOf[RefKey(*c.State.CurrentRef)]; ok {
			c.State.CurrentIndex = newIndex
			current := *c.State.CurrentRef
			c.State.CurrentRef = &current
		} else {
			c.State.CurrentIndex = 0
			c.State.CurrentRef = nil
		}
	}
	if c.State.LastSuccessIndex >= 0 && c.State.LastSuccessIndex < len(oldRefs) {
		if newIndex, ok := newIndexOf[RefKey(oldRefs[c.State.LastSuccessIndex])]; ok {
			c.State.LastSuccessIndex = newIndex
		} else {
			c.State.LastSuccessIndex = 0
		}
	}

	if err := c.Save(ctx); err != nil {
		return removed, err
	}
	return removed, nil
}

func (c *TaskCheckpoint) MarkSkipped(ctx context.Context, index int, ref model.DetailRef) error {
	key := RefKey(ref)
	successIDs := c.SuccessIDs()
	alreadySuccessful := successIDs[key]
	successIDs[key] = true
	delete(c.FailedRefs(), key)
	c.State.SuccessIDs = sortedKeys(successIDs)
	c.State.NextIndex = max(c.NextIndex(), index+1)
	c.State.FailedCount = len(c.FailedRefs())
	if !alreadySuccessful {
		c.State.SuccessCount++
	}
	return c.Save(ctx)
}

func (c *TaskCheckpoint) MarkFailure(ctx context.Context, index int, ref model.DetailRef, message string) error {
	key := RefKey(ref)
	c.FailedRefs()[key] = FailedRef{Index: index, Ref: ref, Message: message}
	c.State.NextIndex = max(c.NextIndex(), index+1)
	c.State.FailedCount = len(c.FailedRefs())
	c.State.FirstFailed = c.RetryStartIndex()
	return c.Save(ctx)
}

func (c *TaskCheckpoint) MarkRetrySeen(ctx context.Context, retryCount int) error {
	c.State.LastRetryCount = max(0, retryCount)
	return c.Save(ctx)
}

func (c *TaskCheckpoint) SaveProgress(ctx context.Context, phase string, percent int, message string, totalCount, successCount, failedCount *int, currentURL string) error {
	c.State.Phase = phase
	c.State.ProgressPercent = clamp(percent, 0, 100)
	c.State.Message = message
	if totalCount != nil {
		c.State.Total = max(0, *totalCount)
	}
	if successCount != nil {
		c.State.SuccessCount = max(0, *successCount)
	}
	if failedCount != nil {
		c.State.FailedCount = max(0, *failedCount)
	}
	if currentURL != "" {
		c.State.CurrentURL = currentURL
	}
	return c.Save(ctx)
}

func RefKey(ref model.DetailRef) string {
	return ref.SiteCode + ":" + ref.SourceID
}

func sortedKeys(values map[string]bool) []string {
	keys := make([]string, 0, len(values))
	for key := range values {
		keys = append(keys, key)
	}
	sort.Strings(keys)
	return keys
}

func clamp(value, minValue, maxValue int) int {
	if value < minValue {
		return minValue
	}
	if value > maxValue {
		return maxValue
	}
	return value
}
