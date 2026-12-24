package pipeline

import (
	"context"
	"errors"
	"strings"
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
	"file-sync-system/crawler-worker-go/internal/verification"
)

func TestCancelledTaskIsTerminal(t *testing.T) {
	if !isTaskTerminal(backend.TaskState{Status: "CANCELLED"}) {
		t.Fatal("cancelled task must stop")
	}
}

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

func TestProcessMessageLeavesPendingWhenTaskLockHeld(t *testing.T) {
	backend := &fakeBackend{task: backend.TaskState{Status: "RUNNING"}, ok: true}
	queue := &fakeQueue{failAcquire: true}
	runner := NewRunner(config.Config{}, backend, queue, newFakeCheckpointStore())

	err := runner.ProcessMessage(context.Background(), redisqueue.Message{
		ID:     "23-0",
		Fields: map[string]string{"taskId": "23"},
	})
	if err != nil {
		t.Fatalf("process message: %v", err)
	}
	if queue.ackCount("23-0") != 0 {
		t.Fatalf("message must stay pending when lock is held, acked=%#v", queue.ackedSnapshot())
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

func TestApplyX11ClickOptionsUsesHelperRhythmAndForcedPoint(t *testing.T) {
	options := verification.DefaultAutoOptions(nil)
	options.X11ClickURL = "http://crawler-x11-click:8090"

	applyX11ClickOptions(&options, config.Config{
		X11ClickMaxAttempts:   1,
		X11ClickPostClickWait: 30 * time.Second,
		X11ClickForceCSS:      "600,300",
	})

	if options.MaxAttempts != 1 {
		t.Fatalf("unexpected x11 attempts: %d", options.MaxAttempts)
	}
	if options.PostClickWait != 30*time.Second {
		t.Fatalf("unexpected x11 post click wait: %s", options.PostClickWait)
	}
	if !options.X11ForceSet || options.X11ForceX != 600 || options.X11ForceY != 300 {
		t.Fatalf("unexpected forced point: %v %v %v", options.X11ForceSet, options.X11ForceX, options.X11ForceY)
	}
}

func TestApplyX11ClickOptionsKeepsLegacyRhythmWithoutHelper(t *testing.T) {
	options := verification.DefaultAutoOptions(nil)

	applyX11ClickOptions(&options, config.Config{
		X11ClickMaxAttempts:   1,
		X11ClickPostClickWait: 30 * time.Second,
		X11ClickForceCSS:      "600,300",
	})

	if options.MaxAttempts != 10 || options.PostClickWait != 10*time.Second {
		t.Fatalf("legacy rhythm changed: attempts=%d wait=%s", options.MaxAttempts, options.PostClickWait)
	}
	if options.X11ForceSet {
		t.Fatal("forced point should stay disabled without helper")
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
	// runtimeConfig 为空时按直连返回；报告的实际代理记在 effectiveProxy。
	runtimeConfig  *backend.RuntimeConfig
	effectiveProxy map[string]string
	// articleExists 控制 ArticleSummary 返回的 exists（空跑保存用例）。
	articleExists   bool
	summaryErr      error
	saveArticleHits int
	logMessages     []string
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
func (b *fakeBackend) SaveArticle(context.Context, model.Article) error {
	b.saveArticleHits++
	return nil
}
func (b *fakeBackend) SaveArticleChapter(context.Context, model.Article, model.Chapter) (bool, error) {
	return true, nil
}

func (b *fakeBackend) FinalizeArticle(context.Context, string, string, bool) error { return nil }
func (b *fakeBackend) ArticleSummary(context.Context, string, string) (uaa.ArticleSummary, error) {
	if b.summaryErr != nil {
		return uaa.ArticleSummary{}, b.summaryErr
	}
	return uaa.ArticleSummary{Exists: b.articleExists}, nil
}
func (b *fakeBackend) ChapterContentIDs(context.Context, string, string, string, string) ([]string, error) {
	return nil, nil
}
func (b *fakeBackend) CrossSiteDuplicate(context.Context, string, string, string) (model.CrossSiteDuplicate, error) {
	return model.CrossSiteDuplicate{}, nil
}

func (b *fakeBackend) SiteConfig(context.Context, string) (backend.SiteConfig, error) {
	return backend.SiteConfig{}, nil
}
func (b *fakeBackend) CrawlerFilters(context.Context, string) backend.CrawlerFilterList {
	return backend.CrawlerFilterList{}
}
func (b *fakeBackend) BackfillChapterVolumes(context.Context, string, string, []uaa.ChapterVolumeInfo) error {
	return nil
}
func (b *fakeBackend) AccountPool(context.Context, string, bool) (model.AccountPool, error) {
	return model.AccountPool{}, nil
}
func (b *fakeBackend) ReportUsage(context.Context, backend.UsageReport) error { return nil }
func (b *fakeBackend) ReserveChapterQuota(context.Context, int64, int64) (backend.QuotaReservation, error) {
	return backend.QuotaReservation{Allowed: true}, nil
}
func (b *fakeBackend) ReleaseChapterQuota(context.Context, int64) error        { return nil }
func (b *fakeBackend) PauseTask(context.Context, string, string, string) error { return nil }
func (b *fakeBackend) SessionBundle(context.Context, string, string) (browser.SessionBundle, error) {
	return browser.SessionBundle{}, nil
}
func (b *fakeBackend) UpdateBrowserInstance(context.Context, string, string, string, string, string) error {
	return nil
}

func (b *fakeBackend) RuntimeConfig(context.Context, string) (backend.RuntimeConfig, bool, error) {
	cfg := backend.RuntimeConfig{ProxyMode: "NONE", ProxySource: "DIRECT"}
	if b.runtimeConfig != nil {
		cfg = *b.runtimeConfig
	}
	return cfg, true, nil
}

func (b *fakeBackend) ReportEffectiveProxy(_ context.Context, taskID, source, summary string) error {
	if b.effectiveProxy == nil {
		b.effectiveProxy = map[string]string{}
	}
	b.effectiveProxy[taskID] = source + "|" + summary
	return nil
}

func (b *fakeBackend) Logs(_ context.Context, _ string, entries []map[string]string) error {
	for _, entry := range entries {
		b.logMessages = append(b.logMessages, entry["message"])
	}
	return nil
}
func (b *fakeBackend) NetworkOnline(context.Context) (bool, error) { return true, nil }

type fakePlainAdapter struct{}

func (fakePlainAdapter) Metadata() model.Metadata                       { return model.Metadata{Code: "fake"} }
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
	mu          sync.Mutex
	batches     [][]redisqueue.Message
	acked       []string
	failAcquire bool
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
	return !q.failAcquire, nil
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

func TestFilterSkipRefsSkipsBySourceIDAndURL(t *testing.T) {
	refs := []model.DetailRef{
		{SiteCode: "uaa", SourceID: "18", SourceURL: "https://uaa.com/book/18"},
		{SiteCode: "uaa", SourceID: "39", SourceURL: "https://uaa.com/book/39"},
		{SiteCode: "uaa", SourceID: "40", SourceURL: "https://uaa.com/book/40"},
	}
	request := map[string]any{
		"options": map[string]any{"skipSourceIds": []any{"18", "https://uaa.com/book/40"}},
	}
	kept, skipped := filterSkipRefs(refs, request)
	if len(kept) != 1 || kept[0].SourceID != "39" {
		t.Fatalf("expected only book 39 kept, got %+v", kept)
	}
	if len(skipped) != 2 {
		t.Fatalf("expected 2 skipped, got %d", len(skipped))
	}
}

func TestFilterSkipRefsAcceptsCommaString(t *testing.T) {
	refs := []model.DetailRef{{SourceID: "1"}, {SourceID: "2"}}
	request := map[string]any{"options": map[string]any{"skipSourceIds": "1, 2"}}
	kept, skipped := filterSkipRefs(refs, request)
	if len(kept) != 0 || len(skipped) != 2 {
		t.Fatalf("expected all skipped, kept=%d skipped=%d", len(kept), len(skipped))
	}
}

func TestFilterSkipRefsNoOptionKeepsAll(t *testing.T) {
	refs := []model.DetailRef{{SourceID: "1"}}
	kept, skipped := filterSkipRefs(refs, map[string]any{})
	if len(kept) != 1 || len(skipped) != 0 {
		t.Fatalf("expected untouched refs, kept=%d skipped=%d", len(kept), len(skipped))
	}
}

// ---- 采集全局黑白名单（复用 file_filter_list，scope=CRAWL） ----

func crawlerFilters(black, white []backend.FilterEntry) backend.CrawlerFilterList {
	return backend.CrawlerFilterList{Blacklist: black, Whitelist: white}
}

func TestFilterSkipRefsUsesGlobalBlacklistByID(t *testing.T) {
	refs := []model.DetailRef{
		{SiteCode: "uaa", SourceID: "1329267420749238272", Title: "大唐逍遥驸马爷"},
		{SiteCode: "uaa", SourceID: "888", Title: "正常书"},
	}
	request := map[string]any{
		"_crawler_filters": crawlerFilters([]backend.FilterEntry{
			{MatchType: "ID", Value: "1329267420749238272"},
		}, nil),
	}
	kept, skipped := filterSkipRefs(refs, request)
	if len(kept) != 1 || kept[0].SourceID != "888" {
		t.Fatalf("全局黑名单命中应按 ID 跳过，实际 kept=%+v", kept)
	}
	if len(skipped) != 1 {
		t.Fatalf("expected 1 skipped, got %d", len(skipped))
	}
}

func TestFilterSkipRefsGlobalBlacklistMatchesTitleByContains(t *testing.T) {
	refs := []model.DetailRef{
		{SiteCode: "uaa", SourceID: "1", Title: "五等分的 雨姐 1"},
		{SiteCode: "uaa", SourceID: "2", Title: "别的书"},
	}
	request := map[string]any{
		"_crawler_filters": crawlerFilters([]backend.FilterEntry{
			{MatchType: "TITLE", Value: "五等分的雨姐"},
		}, nil),
	}
	kept, _ := filterSkipRefs(refs, request)
	if len(kept) != 1 || kept[0].SourceID != "2" {
		t.Fatalf("书名归一化后应包含命中，实际 kept=%+v", kept)
	}
}

func TestFilterSkipRefsWhitelistOverridesBlacklist(t *testing.T) {
	ref, other := model.DetailRef{SiteCode: "uaa", SourceID: "1", Title: "书"}, model.DetailRef{SiteCode: "uaa", SourceID: "2"}
	request := map[string]any{
		// 任务级 skipSourceIds 也拉了同一本：白名单必须覆盖它
		"options":          map[string]any{"skipSourceIds": []any{"1", "2"}},
		"_crawler_filters": crawlerFilters(nil, []backend.FilterEntry{{MatchType: "ID", Value: "1"}}),
	}
	kept, skipped := filterSkipRefs([]model.DetailRef{ref, other}, request)
	if len(kept) != 1 || kept[0].SourceID != "1" {
		t.Fatalf("白名单作品应被强制采集，实际 kept=%+v", kept)
	}
	if len(skipped) != 1 || skipped[0].SourceID != "2" {
		t.Fatalf("黑名单作品仍应跳过，实际 skipped=%+v", skipped)
	}
}

func TestBuildWorkFilterOnlyWhitelistDoesNotNarrowScope(t *testing.T) {
	request := map[string]any{
		"_crawler_filters": crawlerFilters(nil, []backend.FilterEntry{{MatchType: "ID", Value: "1"}}),
	}
	kept, _ := filterSkipRefs([]model.DetailRef{
		{SiteCode: "uaa", SourceID: "1"},
		{SiteCode: "uaa", SourceID: "2"},
		{SiteCode: "uaa", SourceID: "3"},
	}, request)
	// 白名单只做豁免，不能把采集范围收成「只采白名单」
	if len(kept) != 3 {
		t.Fatalf("只有白名单时不应收窄采集范围，实际 kept=%d", len(kept))
	}
}

func TestNormalizeFilterTextDropsWhitespaceAndCase(t *testing.T) {
	if normalizeFilterText(" 五等分的\u3000雨姐 ") != normalizeFilterText("五等分的雨姐") {
		t.Fatal("空白/不可见字符应被归一化掉")
	}
	if normalizeFilterText("ABC") != "abc" {
		t.Fatal("书名比对应转小写")
	}
}

func TestIsNetworkError(t *testing.T) {
	cases := map[string]bool{
		"dial tcp 1.2.3.4:443: connect: connection refused":               true,
		"Get \"https://uaa.com\": dial tcp: lookup uaa.com: no such host": true,
		"net/http: TLS handshake timeout":                                 true,
		"context deadline exceeded":                                       true,
		"unexpected EOF":                                                  true,
		"status 500 from upstream":                                        false,
		"详情解析失败: 找不到章节列表":                                                 false,
	}
	for message, want := range cases {
		if got := isNetworkError(errors.New(message)); got != want {
			t.Fatalf("isNetworkError(%q)=%v, want %v", message, got, want)
		}
	}
	if isNetworkError(nil) {
		t.Fatal("nil error must not be treated as network error")
	}
}

// 回归 2026-12-02：会员号额度用尽后，任务被误报「所有 UAA 账号今日额度已用尽」并暂停，
// 而免费账户还有额度却从未被尝试。
//
// 根因：换号只在「当前账号所属的池」里挑（会员章失败 → 只在会员池换 → 池空即放弃）。
// 修复后：换号遍历所有未尝试过的账号（会员优先、免费兜底）。
func TestAnyNextAccountFallsBackToFreePool(t *testing.T) {
	request := map[string]any{
		"_uaa_member_accounts": []model.AccountItem{{ID: 1, Label: "会员A", Member: true}},
		"_uaa_free_accounts":   []model.AccountItem{{ID: 2, Label: "免费B"}},
	}

	// 会员号优先
	next, ok, _ := uaa.ChooseTaskAccount(context.Background(), request, map[int64]bool{})
	if !ok || next.ID != 1 {
		t.Fatalf("应优先选会员号，实际: %+v ok=%t", next, ok)
	}
	// 会员号试过之后必须能落到免费号（这正是之前缺的那一步）
	next, ok, _ = uaa.ChooseTaskAccount(context.Background(), request, map[int64]bool{1: true})
	if !ok || next.ID != 2 {
		t.Fatalf("会员号试完后应回落到免费号，实际: %+v ok=%t", next, ok)
	}
	// 全部试过：返回 false，由调用方决定暂停
	if _, ok, _ := uaa.ChooseTaskAccount(context.Background(), request, map[int64]bool{1: true, 2: true}); ok {
		t.Fatal("全部试过之后不应再返回账号")
	}
	// 待人工处理（478）的账号不参与调度
	request["_uaa_free_accounts"] = []model.AccountItem{{ID: 2, Label: "免费B", CaptchaRequired: true}}
	if _, ok, _ := uaa.ChooseTaskAccount(context.Background(), request, map[int64]bool{1: true}); ok {
		t.Fatal("待人工处理的账号不应被选中")
	}
}

// 暂停文案必须与实际尝试过的账户一致：不能在有免费账户时谎报「全部用尽」。
func TestDailyQuotaPauseMessageReflectsTriedAccounts(t *testing.T) {
	request := map[string]any{
		"_uaa_member_accounts": []model.AccountItem{{ID: 1, Label: "会员A", Member: true}},
		"_uaa_free_accounts":   []model.AccountItem{{ID: 2, Label: "免费B"}},
	}

	// 只试过会员号、免费号没试：不能说「全部用尽」
	partial := dailyQuotaPauseMessage(request, map[int64]bool{1: true})
	if strings.Contains(partial, "全部") {
		t.Fatalf("还有未尝试的免费号时不应谎报全部用尽: %s", partial)
	}
	if !strings.Contains(partial, "免费") {
		t.Fatalf("应提示免费账户仍然可用: %s", partial)
	}

	// 两个都试过：可以如实说全部用尽
	full := dailyQuotaPauseMessage(request, map[int64]bool{1: true, 2: true})
	if !strings.Contains(full, "全部") || !strings.Contains(full, "2") {
		t.Fatalf("全部试过时应如实报告: %s", full)
	}
}
