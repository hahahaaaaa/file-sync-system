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
