package pipeline

import (
	"context"
	"errors"
	"sync"
	"testing"
	"time"

	"github.com/playwright-community/playwright-go"

	"file-sync-system/crawler-worker-go/internal/adapter"
	"file-sync-system/crawler-worker-go/internal/adapter/uaa"
	"file-sync-system/crawler-worker-go/internal/backend"
	"file-sync-system/crawler-worker-go/internal/browser"
	"file-sync-system/crawler-worker-go/internal/checkpoint"
	"file-sync-system/crawler-worker-go/internal/config"
	"file-sync-system/crawler-worker-go/internal/model"
	"file-sync-system/crawler-worker-go/internal/redisqueue"
)

func TestShouldSkipTaskSkipsStaleQueueToken(t *testing.T) {
	backend := &fakeBackend{task: backend.TaskState{Status: "PENDING", QueueToken: "current-token"}, ok: true}
	skip, err := ShouldSkipTask(context.Background(), backend, map[string]string{"taskId": "42", "queueToken": "old-token"})
	if err != nil {
		t.Fatal(err)
	}
	if !skip {
		t.Fatal("expected stale queue token to skip")
	}
}

func TestShouldSkipTaskKeepsCurrentQueueToken(t *testing.T) {
	backend := &fakeBackend{task: backend.TaskState{Status: "PENDING", QueueToken: "current-token"}, ok: true}
	skip, err := ShouldSkipTask(context.Background(), backend, map[string]string{"taskId": "42", "queueToken": "current-token"})
	if err != nil {
		t.Fatal(err)
	}
	if skip {
		t.Fatal("expected current queue token to be kept")
	}
}

func TestShouldSkipTaskContinuesWhenBackendStatusFails(t *testing.T) {
	backend := &fakeBackend{getTaskErr: errors.New("backend unavailable")}
	skip, err := ShouldSkipTask(context.Background(), backend, map[string]string{"taskId": "42", "queueToken": "current-token"})
	if err != nil {
		t.Fatal(err)
	}
	if skip {
		t.Fatal("expected backend status failure to continue processing")
	}
}

func TestGroupRefsIfSupportedUsesOptionalAdapterHook(t *testing.T) {
	refs := []model.DetailRef{{SourceID: "1"}, {SourceID: "2"}}
	grouped := groupRefsIfSupported(fakeGroupingAdapter{}, refs, map[string]any{})
	if len(grouped) != 1 || grouped[0].SourceID != "grouped" {
		t.Fatalf("unexpected grouped refs: %#v", grouped)
	}
	plain := groupRefsIfSupported(fakePlainAdapter{}, refs, map[string]any{})
	if len(plain) != 2 || plain[0].SourceID != "1" || plain[1].SourceID != "2" {
		t.Fatalf("unexpected plain refs: %#v", plain)
	}
}

func TestRefreshRulesIfSupportedUsesOptionalAdapterHook(t *testing.T) {
	request := map[string]any{}
	adapter := &fakeRefreshingAdapter{}
	if err := refreshRulesIfSupported(context.Background(), adapter, request); err != nil {
		t.Fatalf("refresh rules: %v", err)
	}
	if !adapter.called {
		t.Fatal("expected refresh hook to be called")
	}
	if err := refreshRulesIfSupported(context.Background(), fakePlainAdapter{}, request); err != nil {
		t.Fatalf("plain adapter refresh: %v", err)
	}
}

func TestDetailConcurrencyCapsToPendingItemCount(t *testing.T) {
	cfg := config.Config{DetailConcurrency: 4}
	if got := detailConcurrency(cfg, 2); got != 2 {
		t.Fatalf("unexpected capped detail concurrency: %d", got)
	}
	if got := detailConcurrency(cfg, 0); got != 1 {
		t.Fatalf("unexpected empty detail concurrency: %d", got)
	}
}

func TestPendingDetailItemsSkipsSuccessfulRefs(t *testing.T) {
	cp := &checkpoint.TaskCheckpoint{
		State: checkpoint.State{
			SuccessIDs: []string{"uaa:done"},
		},
	}
	refs := []model.DetailRef{
		{SiteCode: "uaa", SourceID: "done"},
		{SiteCode: "uaa", SourceID: "todo"},
	}
	items := pendingDetailItems(cp, refs, 0)
	if len(items) != 1 || items[0].ref.SourceID != "todo" {
		t.Fatalf("unexpected pending items: %#v", items)
	}
}

func TestRecoveryOptionsUseTaskOverrides(t *testing.T) {
	runner := NewRunner(config.Config{
		CDPRecoveryEnabled:     true,
		CDPRecoveryMaxAttempts: 1,
		CDPRecoveryRestartWait: 3 * time.Second,
		CDPRecoveryBackoff:     5 * time.Second,
	}, &fakeBackend{}, &fakeQueue{}, newFakeCheckpointStore())

	options := runner.recoveryOptions("42", map[string]any{
		"options": map[string]any{
			"cdpRecoveryEnabled":            false,
			"cdpRecoveryMaxAttempts":        float64(2),
			"cdpRecoveryRestartWaitSeconds": float64(4),
			"cdpRecoveryBackoffSeconds":     float64(6),
		},
	})

	if options.Enabled {
		t.Fatal("expected task override to disable recovery")
	}
	if options.MaxAttempts != 2 {
		t.Fatalf("unexpected attempts: %d", options.MaxAttempts)
	}
	if options.RestartWait != 4*time.Second {
		t.Fatalf("unexpected restart wait: %s", options.RestartWait)
	}
	if options.Backoff != 6*time.Second {
		t.Fatalf("unexpected backoff: %s", options.Backoff)
	}
}

func TestRunContinuesAfterMessageFailure(t *testing.T) {
	ctx, cancel := context.WithCancel(context.Background())
	queue := &fakeQueue{
		batches: [][]redisqueue.Message{
			{{ID: "1-0", Fields: map[string]string{"taskId": "1", "site": "missing-site", "requestJson": "{}"}}},
			{{ID: "2-0", Fields: map[string]string{"taskId": "2"}}},
		},
	}
	backend := &fakeBackend{tasks: map[string]backend.TaskState{
		"1": {Status: "PENDING"},
		"2": {Status: "SUCCESS"},
	}}
	runner := NewRunner(config.Config{
		TaskStream:         "crawler:tasks",
		ConsumerGroup:      "crawler-workers",
		ConsumerName:       "test-worker",
		MaxConcurrentTasks: 1,
	}, backend, queue, newFakeCheckpointStore())

	errCh := make(chan error, 1)
	go func() {
		errCh <- runner.Run(ctx)
	}()

	deadline := time.After(2 * time.Second)
	for {
		if queue.ackCount("2-0") > 0 {
			cancel()
			break
		}
		select {
		case <-deadline:
			cancel()
			t.Fatalf("runner did not continue to second message; acked=%#v failed=%#v", queue.acked, backend.failed)
		case <-time.After(10 * time.Millisecond):
		}
	}
	if err := <-errCh; err != context.Canceled {
		t.Fatalf("unexpected run error: %v", err)
	}
	if queue.ackCount("1-0") == 0 {
		t.Fatalf("failed message was not acked: %#v", queue.acked)
	}
	if backend.failed["1"] == "" {
		t.Fatalf("failed task was not reported: %#v", backend.failed)
	}
}

func TestRunProcessesBatchConcurrently(t *testing.T) {
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()

	entered := make(chan struct{}, 2)
	release := make(chan struct{})
	backend := &fakeBackend{
		tasks: map[string]backend.TaskState{
			"1": {Status: "SUCCESS"},
			"2": {Status: "SUCCESS"},
		},
		getTaskHook: func() {
			entered <- struct{}{}
			<-release
		},
	}
	queue := &fakeQueue{
		batches: [][]redisqueue.Message{{
			{ID: "1-0", Fields: map[string]string{"taskId": "1"}},
			{ID: "2-0", Fields: map[string]string{"taskId": "2"}},
		}},
	}
	runner := NewRunner(config.Config{
		TaskStream:            "crawler:tasks",
		ConsumerGroup:         "crawler-workers",
		ConsumerName:          "test-worker",
		MaxConcurrentTasks:    2,
		DetailConcurrency:     1,
		PendingClaimCount:     2,
		StreamReadCount:       2,
		TaskLockTTL:           time.Minute,
		TaskLockRefresh:       time.Second,
		CheckpointPrefix:      "crawler:task",
		CloakManagerURL:       "http://manager:8080",
		BrowserEngine:         config.DefaultBrowserEngine,
		BackendBaseURL:        config.DefaultBackendBaseURL,
		RedisURL:              config.DefaultRedisURL,
		CloakManagerToken:     "",
		CloakFingerprint:      "",
		CloakFingerprintScope: "profile",
	}, backend, queue, newFakeCheckpointStore())

	errCh := make(chan error, 1)
	go func() {
		errCh <- runner.Run(ctx)
	}()

	for i := 0; i < 2; i++ {
		select {
		case <-entered:
		case <-time.After(2 * time.Second):
			close(release)
			t.Fatalf("message %d did not enter processing concurrently; acked=%#v", i+1, queue.ackedSnapshot())
		}
	}
	close(release)

	deadline := time.After(2 * time.Second)
	for {
		if queue.ackCount("1-0") > 0 && queue.ackCount("2-0") > 0 {
			cancel()
			break
		}
		select {
		case <-deadline:
			cancel()
			t.Fatalf("batch was not acked: %#v", queue.ackedSnapshot())
		case <-time.After(10 * time.Millisecond):
		}
	}
	if err := <-errCh; err != context.Canceled {
		t.Fatalf("unexpected run error: %v", err)
	}
}

func TestWithTaskCancellationClosesRemoteWhenBackendTaskStops(t *testing.T) {
	oldInterval := taskCancelPollInterval
	taskCancelPollInterval = 10 * time.Millisecond
	defer func() { taskCancelPollInterval = oldInterval }()

	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	backend := &fakeBackend{task: backend.TaskState{Status: "FAILED", Phase: "cancelled"}, ok: true}
	runner := NewRunner(config.Config{}, backend, &fakeQueue{}, newFakeCheckpointStore())

	closed := make(chan struct{})
	taskCtx, stop := runner.withTaskCancellation(ctx, "1", func() {
		close(closed)
	})
	defer stop()

	select {
	case <-taskCtx.Done():
	case <-time.After(time.Second):
		t.Fatal("task context was not cancelled")
	}
	select {
	case <-closed:
	case <-time.After(time.Second):
		t.Fatal("remote close callback was not called")
	}
}

type fakeBackend struct {
	task        backend.TaskState
	tasks       map[string]backend.TaskState
	ok          bool
	failed      map[string]string
	getTaskErr  error
	getTaskHook func()
}

func (b *fakeBackend) GetTask(_ context.Context, taskID string) (backend.TaskState, bool, error) {
	if b.getTaskHook != nil {
		b.getTaskHook()
	}
	if b.getTaskErr != nil {
		return backend.TaskState{}, false, b.getTaskErr
	}
	if b.tasks != nil {
		task, ok := b.tasks[taskID]
		return task, ok, nil
	}
	return b.task, b.ok, nil
}

func (b *fakeBackend) Progress(context.Context, string, backend.Progress) error { return nil }
func (b *fakeBackend) Complete(context.Context, string) error                   { return nil }
func (b *fakeBackend) Fail(_ context.Context, taskID string, message string) error {
	if b.failed == nil {
		b.failed = map[string]string{}
	}
	b.failed[taskID] = message
	return nil
}
func (b *fakeBackend) Rules(context.Context, string) ([]map[string]any, error) { return nil, nil }
func (b *fakeBackend) SaveArticle(context.Context, model.Article) error        { return nil }
func (b *fakeBackend) SaveArticleChapter(context.Context, model.Article, model.Chapter) error {
	return nil
}
func (b *fakeBackend) ArticleSummary(context.Context, string, string) (uaa.ArticleSummary, error) {
	return uaa.ArticleSummary{}, nil
}
func (b *fakeBackend) SessionBundle(context.Context, string, string) (browser.SessionBundle, error) {
	return browser.SessionBundle{}, nil
}
func (b *fakeBackend) UpdateBrowserInstance(context.Context, string, string, string, string, string) error {
	return nil
}

type fakePlainAdapter struct{}

func (fakePlainAdapter) SiteCode() string                               { return "fake" }
func (fakePlainAdapter) AllowedDomains() []string                       { return nil }
func (fakePlainAdapter) NormalContentSelectors() []string               { return nil }
func (fakePlainAdapter) BuildListURLs(map[string]any) ([]string, error) { return nil, nil }
func (fakePlainAdapter) DiscoverDetails(context.Context, playwright.Page, string, map[string]any) ([]model.DetailRef, error) {
	return nil, nil
}
func (fakePlainAdapter) ParseDetail(context.Context, playwright.Page, model.DetailRef, map[string]any) ([]model.Article, error) {
	return nil, nil
}

type fakeGroupingAdapter struct {
	fakePlainAdapter
}

var _ adapter.DetailRefGrouper = fakeGroupingAdapter{}

func (fakeGroupingAdapter) GroupDetailRefs([]model.DetailRef, map[string]any) []model.DetailRef {
	return []model.DetailRef{{SourceID: "grouped"}}
}

type fakeRefreshingAdapter struct {
	fakePlainAdapter
	called bool
}

var _ adapter.RuleRefresher = (*fakeRefreshingAdapter)(nil)

func (a *fakeRefreshingAdapter) RefreshRules(context.Context, map[string]any) error {
	a.called = true
	return nil
}

type fakeQueue struct {
	mu      sync.Mutex
	batches [][]redisqueue.Message
	acked   []string
}

func (q *fakeQueue) EnsureGroup(context.Context) error { return nil }

func (q *fakeQueue) ClaimPending(context.Context, int) ([]redisqueue.Message, error) {
	return nil, nil
}

func (q *fakeQueue) ReadNew(context.Context, int) ([]redisqueue.Message, error) {
	if len(q.batches) == 0 {
		time.Sleep(10 * time.Millisecond)
		return nil, nil
	}
	batch := q.batches[0]
	q.batches = q.batches[1:]
	return batch, nil
}

func (q *fakeQueue) Ack(_ context.Context, messageID string) error {
	q.mu.Lock()
	defer q.mu.Unlock()
	q.acked = append(q.acked, messageID)
	return nil
}

func (q *fakeQueue) AcquireTaskLock(context.Context, string, string) (bool, error) {
	return true, nil
}

func (q *fakeQueue) RefreshTaskLock(context.Context, string, string) error {
	return errors.New("stop refresh")
}

func (q *fakeQueue) ReleaseTaskLock(context.Context, string, string) error {
	return nil
}

func (q *fakeQueue) ackCount(messageID string) int {
	q.mu.Lock()
	defer q.mu.Unlock()
	count := 0
	for _, acked := range q.acked {
		if acked == messageID {
			count++
		}
	}
	return count
}

func (q *fakeQueue) ackedSnapshot() []string {
	q.mu.Lock()
	defer q.mu.Unlock()
	return append([]string(nil), q.acked...)
}

type fakeCheckpointStore struct {
	values map[string]string
}

func newFakeCheckpointStore() *fakeCheckpointStore {
	return &fakeCheckpointStore{values: map[string]string{}}
}

func (s *fakeCheckpointStore) Get(_ context.Context, key string) (string, error) {
	return s.values[key], nil
}

func (s *fakeCheckpointStore) Set(_ context.Context, key string, value string) error {
	s.values[key] = value
	return nil
}

func (s *fakeCheckpointStore) Del(_ context.Context, key string) error {
	delete(s.values, key)
	return nil
}
