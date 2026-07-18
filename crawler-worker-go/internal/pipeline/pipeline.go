package pipeline

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"log"
	"sync"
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

var errTaskStopped = errors.New("crawler task stopped")

var taskCancelPollInterval = 2 * time.Second

type TaskBackend interface {
	GetTask(ctx context.Context, taskID string) (backend.TaskState, bool, error)
	Progress(ctx context.Context, taskID string, progress backend.Progress) error
	Complete(ctx context.Context, taskID string) error
	Fail(ctx context.Context, taskID, message string) error
	Rules(ctx context.Context, ruleType string) ([]map[string]any, error)
	SaveArticle(ctx context.Context, article model.Article) error
	SaveArticleChapter(ctx context.Context, article model.Article, chapter model.Chapter) error
	ArticleSummary(ctx context.Context, siteCode, sourceID string) (uaa.ArticleSummary, error)
	SessionBundle(ctx context.Context, siteCode, profileID string) (browser.SessionBundle, error)
	UpdateBrowserInstance(ctx context.Context, taskID, managerProfileID, status, lastCDPURL, lastError string) error
}

type Queue interface {
	EnsureGroup(ctx context.Context) error
	ClaimPending(ctx context.Context, capacity int) ([]redisqueue.Message, error)
	ReadNew(ctx context.Context, capacity int) ([]redisqueue.Message, error)
	Ack(ctx context.Context, messageID string) error
	AcquireTaskLock(ctx context.Context, taskID, lockValue string) (bool, error)
	RefreshTaskLock(ctx context.Context, taskID, lockValue string) error
	ReleaseTaskLock(ctx context.Context, taskID, lockValue string) error
}

type Runner struct {
	cfg     config.Config
	backend TaskBackend
	queue   Queue
	store   checkpoint.Store
}

type TaskMessage struct {
	TaskID      string
	Site        string
	QueueToken  string
	RequestJSON string
}

func NewRunner(cfg config.Config, backend TaskBackend, queue Queue, store checkpoint.Store) *Runner {
	return &Runner{cfg: cfg, backend: backend, queue: queue, store: store}
}

func (r *Runner) Run(ctx context.Context) error {
	if err := r.queue.EnsureGroup(ctx); err != nil {
		return err
	}
	log.Printf("crawler-worker-go consumer started stream=%s group=%s consumer=%s", r.cfg.TaskStream, r.cfg.ConsumerGroup, r.cfg.ConsumerName)
	for {
		select {
		case <-ctx.Done():
			return ctx.Err()
		default:
		}
		messages, err := r.queue.ClaimPending(ctx, r.cfg.MaxConcurrentTasks)
		if err != nil {
			return err
		}
		if len(messages) == 0 {
			messages, err = r.queue.ReadNew(ctx, r.cfg.MaxConcurrentTasks)
			if err != nil {
				return err
			}
		}
		r.processBatch(ctx, messages)
	}
}

func (r *Runner) processBatch(ctx context.Context, messages []redisqueue.Message) {
	if len(messages) == 0 {
		return
	}
	if r.cfg.MaxConcurrentTasks <= 1 || len(messages) == 1 {
		for _, message := range messages {
			r.processMessageWithFailureHandling(ctx, message)
		}
		return
	}

	var wg sync.WaitGroup
	for _, message := range messages {
		message := message
		wg.Add(1)
		go func() {
			defer wg.Done()
			r.processMessageWithFailureHandling(ctx, message)
		}()
	}
	wg.Wait()
}

func (r *Runner) processMessageWithFailureHandling(ctx context.Context, message redisqueue.Message) {
	if message.ID != "" {
		log.Printf("crawler-worker-go received redis message id=%s taskId=%s site=%s", message.ID, message.Fields["taskId"], message.Fields["site"])
	}
	if err := r.ProcessMessage(ctx, message); err != nil {
		log.Printf("crawler-worker-go failed to process redis message id=%s taskId=%s: %v", message.ID, message.Fields["taskId"], err)
		if message.Fields["taskId"] != "" {
			_ = r.backend.Fail(context.Background(), message.Fields["taskId"], err.Error())
		}
		if message.ID != "" {
			_ = r.queue.Ack(context.Background(), message.ID)
		}
	}
}

func (r *Runner) ProcessMessage(ctx context.Context, message redisqueue.Message) error {
	log.Printf("crawler-worker-go checking task status before lock id=%s taskId=%s", message.ID, message.Fields["taskId"])
	if skip, err := ShouldSkipTask(ctx, r.backend, message.Fields); skip || err != nil {
		if skip {
			log.Printf("crawler-worker-go ack skipped message before lock id=%s taskId=%s", message.ID, message.Fields["taskId"])
			return r.queue.Ack(ctx, message.ID)
		}
		return err
	}
	taskID := message.Fields["taskId"]
	if taskID == "" {
		log.Printf("crawler-worker-go ack message without taskId id=%s", message.ID)
		return r.queue.Ack(ctx, message.ID)
	}
	lockValue := redisqueue.TaskLockValue(message.ID, message.Fields)
	log.Printf("crawler-worker-go acquiring task lock taskId=%s messageId=%s", taskID, message.ID)
	acquired, err := r.queue.AcquireTaskLock(ctx, taskID, lockValue)
	if err != nil {
		return err
	}
	if !acquired {
		log.Printf("crawler-worker-go skip duplicate active task message id=%s taskId=%s", message.ID, taskID)
		return r.queue.Ack(ctx, message.ID)
	}
	refreshCtx, stopRefresh := context.WithCancel(ctx)
	defer stopRefresh()
	done := make(chan struct{})
	go func() {
		defer close(done)
		r.refreshLock(refreshCtx, taskID, lockValue)
	}()
	defer func() {
		stopRefresh()
		<-done
		_ = r.queue.ReleaseTaskLock(context.Background(), taskID, lockValue)
	}()

	log.Printf("crawler-worker-go checking task status after lock id=%s taskId=%s", message.ID, taskID)
	if skip, err := ShouldSkipTask(ctx, r.backend, message.Fields); skip || err != nil {
		if skip {
			log.Printf("crawler-worker-go ack skipped message after lock id=%s taskId=%s", message.ID, taskID)
			return r.queue.Ack(ctx, message.ID)
		}
		return err
	}
	if err := r.HandleTask(ctx, message.Fields); err != nil {
		return err
	}
	log.Printf("crawler-worker-go completed redis message id=%s taskId=%s", message.ID, taskID)
	return r.queue.Ack(ctx, message.ID)
}

func (r *Runner) HandleTask(ctx context.Context, fields map[string]string) error {
	message := TaskMessage{
		TaskID:      fields["taskId"],
		Site:        fields["site"],
		QueueToken:  fields["queueToken"],
		RequestJSON: fields["requestJson"],
	}
	if message.RequestJSON == "" {
		message.RequestJSON = "{}"
	}
	var request map[string]any
	if err := json.Unmarshal([]byte(message.RequestJSON), &request); err != nil {
		return r.fail(ctx, message.TaskID, err)
	}
	if message.Site == "" {
		if value, ok := request["site"].(string); ok {
			message.Site = value
		}
	}
	siteAdapter, err := adapter.Resolve(message.Site)
	if err != nil {
		return r.fail(ctx, message.TaskID, err)
	}
	log.Printf("crawler-worker-go start task taskId=%s site=%s", message.TaskID, siteAdapter.SiteCode())
	if err := r.RunCrawlTask(ctx, message.TaskID, siteAdapter, request); err != nil {
		return r.fail(ctx, message.TaskID, err)
	}
	return nil
}

func (r *Runner) RunCrawlTask(ctx context.Context, taskID string, siteAdapter adapter.SiteAdapter, request map[string]any) error {
	cp := checkpoint.New(r.cfg, taskID, r.store)
	if err := cp.Load(ctx); err != nil {
		return err
	}
	if err := r.reportProgress(ctx, cp, taskID, "browser_starting", 3, "worker已领取任务", nil, nil, nil, ""); err != nil {
		return err
	}

	request["_save_chapter"] = func(article model.Article, chapter model.Chapter) error {
		if err := verification.RejectVerificationChapter(article, chapter); err != nil {
			return err
		}
		return r.backend.SaveArticleChapter(ctx, article, chapter)
	}
	request["_article_summary"] = func(siteCode, sourceID string) (uaa.ArticleSummary, error) {
		return r.backend.ArticleSummary(ctx, siteCode, sourceID)
	}
	request["_rule_loader"] = func(loaderCtx context.Context, ruleType string) ([]map[string]any, error) {
		items, err := r.backend.Rules(loaderCtx, ruleType)
		if err != nil {
			return nil, nil
		}
		return items, nil
	}
	request["_cancel_check"] = func(checkCtx context.Context) error {
		return ensureTaskActive(checkCtx, r.backend, taskID)
	}
	request["_uaa_content_read_delay"] = r.cfg.UAAContentReadDelay
	request["_uaa_content_read_delay_jitter"] = r.cfg.UAAContentReadDelayJitter
	request["_ensure_page_ready"] = func(readyCtx context.Context, candidatePage playwright.Page, url string, normalContentSelectors []string) (playwright.Page, error) {
		if len(normalContentSelectors) == 0 {
			normalContentSelectors = siteAdapter.NormalContentSelectors()
		}
		required, err := verification.VerificationRequired(candidatePage, normalContentSelectors)
		if err != nil || !required {
			return candidatePage, err
		}
		options := verification.DefaultAutoOptions(normalContentSelectors)
		options.MaxAttempts = r.cfg.VerificationAutoAttempts
		options.ControlWait = r.cfg.VerificationControlWait
		options.RetryDelay = r.cfg.VerificationRetryDelay
		options.PostClickWait = r.cfg.VerificationPostClickWait
		cleared, err := verification.AttemptAutoVerification(readyCtx, candidatePage, options)
		if err != nil {
			return candidatePage, err
		}
		if !cleared {
			if err := r.reportProgress(readyCtx, cp, taskID, "verification_required", 15, verification.ManualVerificationMessage(""), nil, nil, nil, url); err != nil {
				return candidatePage, err
			}
			candidatePage, skipped, err := verification.WaitForManualVerification(readyCtx, candidatePage, url, options.ManualWait, func(checkCtx context.Context) (bool, error) {
				task, ok, err := r.backend.GetTask(checkCtx, taskID)
				if err != nil || !ok {
					return false, err
				}
				return task.Phase == "verification_skip_requested", nil
			}, normalContentSelectors)
			if err != nil {
				return candidatePage, err
			}
			if skipped {
				if err := r.reportProgress(readyCtx, cp, taskID, "verification_skipped", 15, "已手动跳过验证检测，继续解析当前页面", nil, nil, nil, url); err != nil {
					return candidatePage, err
				}
				return candidatePage, nil
			}
		}
		return candidatePage, verification.AssertNotVerificationPage(candidatePage, url, normalContentSelectors)
	}
	if err := refreshRulesIfSupported(ctx, siteAdapter, request); err != nil {
		return err
	}

	sessionBundle, _ := r.backend.SessionBundle(ctx, siteAdapter.SiteCode(), "")
	recovery := r.recoveryOptions(taskID, request)
	remote, err := browser.OpenRemoteWithRecovery(ctx, r.cfg, sessionBundle, siteAdapter.SiteCode(), "", recovery)
	if err != nil {
		return err
	}
	defer remote.Close()
	ctx, stopCancelMonitor := r.withTaskCancellation(ctx, taskID, remote.Close)
	defer stopCancelMonitor()
	_ = r.backend.UpdateBrowserInstance(ctx, taskID, remote.ManagerProfileID, "RUNNING", remote.CDPURL, "")
	defer r.backend.UpdateBrowserInstance(context.Background(), taskID, remote.ManagerProfileID, "STOPPED", remote.CDPURL, "")

	refs := cp.Refs()
	if len(refs) == 0 {
		listURLs, err := siteAdapter.BuildListURLs(request)
		if err != nil {
			return err
		}
		for i, listURL := range listURLs {
			totalCount := len(listURLs)
			if err := r.reportProgress(ctx, cp, taskID, "fetching_list", percentFor(i+1, totalCount, 5, 30), fmt.Sprintf("抓取列表页 %d/%d", i+1, totalCount), &totalCount, nil, nil, listURL); err != nil {
				return err
			}
			discovered, err := siteAdapter.DiscoverDetails(ctx, remote.Page, listURL, request)
			if err != nil {
				return err
			}
			refs = append(refs, discovered...)
			sleep(ctx, r.cfg.RequestDelay)
		}
		refs = dedupeRefs(refs)
		refs = groupRefsIfSupported(siteAdapter, refs, request)
		refs = dedupeRefs(refs)
		if r.cfg.MaxDetailPerTask > 0 && len(refs) > r.cfg.MaxDetailPerTask {
			refs = refs[:r.cfg.MaxDetailPerTask]
		}
		if err := cp.SaveRefs(ctx, refs, true); err != nil {
			return err
		}
	}

	total := len(refs)
	success := cp.State.SuccessCount
	failed := len(cp.FailedRefs())
	if err := r.reportProgress(ctx, cp, taskID, "discovering", 35, discoverMessage(total, success), &total, &success, &failed, ""); err != nil {
		return err
	}

	startIndex := cp.NextIndex()
	if retryStart := cp.RetryStartIndex(); retryStart != nil {
		startIndex = *retryStart
	}
	items := pendingDetailItems(cp, refs, startIndex)
	if concurrency := detailConcurrency(r.cfg, len(items)); concurrency > 1 {
		log.Printf("crawler-worker-go detail concurrency enabled taskId=%s concurrency=%d refs=%d", taskID, concurrency, len(items))
		if err := r.processDetailsConcurrently(ctx, cp, taskID, siteAdapter, request, remote, items, total, concurrency); err != nil {
			return err
		}
	} else {
		for _, item := range items {
			if err := r.processDetailItem(ctx, cp, nil, taskID, siteAdapter, request, remote.Page, item, total); err != nil {
				return err
			}
		}
	}

	if failed := len(cp.FailedRefs()); failed > 0 {
		return r.backend.Fail(ctx, taskID, fmt.Sprintf("详情采集存在失败，共 %d 条；已成功 %d 条，可从失败点重试", failed, cp.State.SuccessCount))
	}
	if err := r.backend.Complete(ctx, taskID); err != nil {
		return err
	}
	return cp.Clear(ctx)
}

func (r *Runner) recoveryOptions(taskID string, request map[string]any) browser.RecoveryOptions {
	options, _ := request["options"].(map[string]any)
	enabled := optionBool(options, "cdpRecoveryEnabled", r.cfg.CDPRecoveryEnabled)
	maxAttempts := optionInt(options, "cdpRecoveryMaxAttempts", r.cfg.CDPRecoveryMaxAttempts)
	restartWait := optionSeconds(options, "cdpRecoveryRestartWaitSeconds", r.cfg.CDPRecoveryRestartWait)
	backoff := optionSeconds(options, "cdpRecoveryBackoffSeconds", r.cfg.CDPRecoveryBackoff)
	return browser.RecoveryOptions{
		Enabled:     enabled,
		MaxAttempts: max(0, min(maxAttempts, config.MaxCDPRecoveryMaxAttempts)),
		RestartWait: restartWait,
		Backoff:     backoff,
		OnStatus: func(status, profileID, cdpURL, lastError string) {
			_ = r.backend.UpdateBrowserInstance(context.Background(), taskID, profileID, status, cdpURL, lastError)
		},
	}
}

type detailItem struct {
	index int
	ref   model.DetailRef
}

func pendingDetailItems(cp *checkpoint.TaskCheckpoint, refs []model.DetailRef, startIndex int) []detailItem {
	successIDs := cp.SuccessIDs()
	items := make([]detailItem, 0, len(refs))
	for index := startIndex; index < len(refs); index++ {
		ref := refs[index]
		if successIDs[checkpoint.RefKey(ref)] {
			continue
		}
		items = append(items, detailItem{index: index, ref: ref})
	}
	return items
}

func detailConcurrency(cfg config.Config, itemCount int) int {
	if itemCount <= 1 {
		return 1
	}
	return min(max(1, cfg.DetailConcurrency), itemCount)
}

func (r *Runner) processDetailsConcurrently(ctx context.Context, cp *checkpoint.TaskCheckpoint, taskID string, siteAdapter adapter.SiteAdapter, request map[string]any, remote *browser.RemoteBrowser, items []detailItem, total, concurrency int) error {
	workCtx, cancel := context.WithCancel(ctx)
	defer cancel()

	itemCh := make(chan detailItem)
	errCh := make(chan error, concurrency)
	var cpMu sync.Mutex
	var wg sync.WaitGroup

	for workerNo := 0; workerNo < concurrency; workerNo++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			page, err := remote.Context.NewPage()
			if err != nil {
				select {
				case errCh <- err:
				default:
				}
				cancel()
				return
			}
			defer page.Close()
			page.SetDefaultTimeout(float64(maxDurationValue(time.Second, r.cfg.PageTimeout).Milliseconds()))
			for item := range itemCh {
				if err := r.processDetailItem(workCtx, cp, &cpMu, taskID, siteAdapter, request, page, item, total); err != nil {
					select {
					case errCh <- err:
					default:
					}
					cancel()
					return
				}
			}
		}()
	}

sendLoop:
	for _, item := range items {
		select {
		case <-workCtx.Done():
			break sendLoop
		case itemCh <- item:
		}
	}
	close(itemCh)
	wg.Wait()
	select {
	case err := <-errCh:
		return err
	default:
		return nil
	}
}

func (r *Runner) processDetailItem(ctx context.Context, cp *checkpoint.TaskCheckpoint, cpMu *sync.Mutex, taskID string, siteAdapter adapter.SiteAdapter, request map[string]any, page playwright.Page, item detailItem, total int) error {
	index := item.index
	ref := item.ref
	if err := ensureTaskActive(ctx, r.backend, taskID); err != nil {
		return err
	}
	if err := r.withCheckpointLock(cpMu, func() error {
		if err := cp.MarkRunning(ctx, index, ref); err != nil {
			return err
		}
		success := cp.State.SuccessCount
		failed := len(cp.FailedRefs())
		return r.reportProgress(ctx, cp, taskID, "fetching_detail", percentFor(index+1, max(total, 1), 35, 82), fmt.Sprintf("抓取详情 %d/%d", index+1, total), &total, &success, &failed, ref.SourceURL)
	}); err != nil {
		return err
	}
	articles, err := siteAdapter.ParseDetail(ctx, page, ref, request)
	if err != nil {
		if verification.IsRequiredError(err) {
			return r.withCheckpointLock(cpMu, func() error {
				return r.markVerificationRequired(ctx, cp, taskID, index, ref, err, total)
			})
		}
		if verification.IsTargetClosedError(err) {
			return fmt.Errorf("浏览器页面已关闭，任务已停止；请恢复浏览器后重试: %w", err)
		}
		message := "详情失败: " + err.Error()
		return r.withCheckpointLock(cpMu, func() error {
			if markErr := cp.MarkFailure(ctx, index, ref, message); markErr != nil {
				return markErr
			}
			success := cp.State.SuccessCount
			failed := len(cp.FailedRefs())
			_ = r.reportProgress(ctx, cp, taskID, "retrying", percentFor(index+1, max(total, 1), 35, 98), message, &total, &success, &failed, ref.SourceURL)
			return nil
		})
	}
	if len(articles) == 0 {
		return r.withCheckpointLock(cpMu, func() error {
			if err := cp.MarkSkipped(ctx, index, ref); err != nil {
				return err
			}
			success := cp.State.SuccessCount
			failed := len(cp.FailedRefs())
			return r.reportProgress(ctx, cp, taskID, "skipped", percentFor(index+1, max(total, 1), 90, 98), fmt.Sprintf("已跳过已有文章 %d/%d", index+1, total), &total, &success, &failed, ref.SourceURL)
		})
	}
	for _, article := range articles {
		if err := verification.RejectVerificationArticle(article); err != nil {
			return r.withCheckpointLock(cpMu, func() error {
				return r.markVerificationRequired(ctx, cp, taskID, index, ref, err, total)
			})
		}
	}
	savedCount := 0
	for _, article := range articles {
		if err := r.backend.SaveArticle(ctx, article); err != nil {
			if verification.IsTargetClosedError(err) {
				return fmt.Errorf("浏览器页面已关闭，任务已停止；请恢复浏览器后重试: %w", err)
			}
			return err
		}
		savedCount++
	}
	if err := r.withCheckpointLock(cpMu, func() error {
		if err := cp.MarkSuccess(ctx, index, ref, savedCount); err != nil {
			return err
		}
		success := cp.State.SuccessCount
		failed := len(cp.FailedRefs())
		return r.reportProgress(ctx, cp, taskID, "saving", percentFor(index+1, max(total, 1), 90, 98), fmt.Sprintf("已保存 %d/%d", success, total), &total, &success, &failed, ref.SourceURL)
	}); err != nil {
		return err
	}
	sleep(ctx, r.cfg.RequestDelay)
	return nil
}

func (r *Runner) withCheckpointLock(mu *sync.Mutex, fn func() error) error {
	if mu == nil {
		return fn()
	}
	mu.Lock()
	defer mu.Unlock()
	return fn()
}

func maxDurationValue(a, b time.Duration) time.Duration {
	if a > b {
		return a
	}
	return b
}

func (r *Runner) markVerificationRequired(ctx context.Context, cp *checkpoint.TaskCheckpoint, taskID string, index int, ref model.DetailRef, err error, total int) error {
	if markErr := cp.MarkFailure(ctx, index, ref, err.Error()); markErr != nil {
		return markErr
	}
	success := cp.State.SuccessCount
	failed := len(cp.FailedRefs())
	return r.reportProgress(ctx, cp, taskID, "verification_required", percentFor(index+1, max(total, 1), 35, 98), err.Error(), &total, &success, &failed, ref.SourceURL)
}

func ShouldSkipTask(ctx context.Context, backend TaskBackend, fields map[string]string) (bool, error) {
	taskID := fields["taskId"]
	if taskID == "" {
		return true, nil
	}
	task, ok, err := backend.GetTask(ctx, taskID)
	if err != nil {
		log.Printf("crawler-worker-go failed to load task status before processing taskId=%s: %v", taskID, err)
		return false, nil
	}
	if !ok {
		log.Printf("crawler-worker-go task status not found before processing taskId=%s; continue", taskID)
		return false, nil
	}
	log.Printf("crawler-worker-go task status taskId=%s status=%s phase=%s queueToken=%s", taskID, task.Status, task.Phase, task.QueueToken)
	if isTaskTerminal(task) {
		log.Printf("crawler-worker-go skip finished task from redis stream taskId=%s status=%s", taskID, task.Status)
		return true, nil
	}
	if task.QueueToken != "" && fields["queueToken"] != task.QueueToken {
		log.Printf("crawler-worker-go skip stale task message taskId=%s messageQueueToken=%s currentQueueToken=%s", taskID, fields["queueToken"], task.QueueToken)
		return true, nil
	}
	return false, nil
}

func ensureTaskActive(ctx context.Context, backend TaskBackend, taskID string) error {
	task, ok, err := backend.GetTask(ctx, taskID)
	if err != nil || !ok {
		return err
	}
	if isTaskTerminal(task) {
		return fmt.Errorf("%w: status=%s phase=%s", errTaskStopped, task.Status, task.Phase)
	}
	return nil
}

func isTaskTerminal(task backend.TaskState) bool {
	return task.Status == "SUCCESS" || task.Status == "FAILED"
}

func (r *Runner) withTaskCancellation(ctx context.Context, taskID string, onCancel func()) (context.Context, func()) {
	taskCtx, cancel := context.WithCancel(ctx)
	done := make(chan struct{})
	go func() {
		defer close(done)
		ticker := time.NewTicker(taskCancelPollInterval)
		defer ticker.Stop()
		for {
			select {
			case <-taskCtx.Done():
				return
			case <-ticker.C:
				task, ok, err := r.backend.GetTask(taskCtx, taskID)
				if err != nil || !ok {
					continue
				}
				if isTaskTerminal(task) {
					log.Printf("crawler-worker-go detected stopped task taskId=%s status=%s phase=%s", taskID, task.Status, task.Phase)
					cancel()
					if onCancel != nil {
						onCancel()
					}
					return
				}
			}
		}
	}()
	stop := func() {
		cancel()
		<-done
	}
	return taskCtx, stop
}

func (r *Runner) reportProgress(ctx context.Context, cp *checkpoint.TaskCheckpoint, taskID, phase string, percent int, message string, totalCount, successCount, failedCount *int, currentURL string) error {
	if err := cp.SaveProgress(ctx, phase, percent, message, totalCount, successCount, failedCount, currentURL); err != nil {
		return err
	}
	return r.backend.Progress(ctx, taskID, backend.Progress{
		Phase:           phase,
		ProgressPercent: percent,
		Message:         message,
		TotalCount:      totalCount,
		SuccessCount:    successCount,
		FailedCount:     failedCount,
		CurrentURL:      currentURL,
	})
}

func (r *Runner) refreshLock(ctx context.Context, taskID, lockValue string) {
	ticker := time.NewTicker(redisqueue.RefreshInterval(r.cfg))
	defer ticker.Stop()
	for {
		select {
		case <-ctx.Done():
			return
		case <-ticker.C:
			if err := r.queue.RefreshTaskLock(ctx, taskID, lockValue); err != nil {
				return
			}
		}
	}
}

func (r *Runner) fail(ctx context.Context, taskID string, err error) error {
	if taskID != "" {
		_ = r.backend.Fail(ctx, taskID, err.Error())
	}
	return err
}

func dedupeRefs(refs []model.DetailRef) []model.DetailRef {
	result := make([]model.DetailRef, 0, len(refs))
	seen := map[string]bool{}
	for _, ref := range refs {
		key := checkpoint.RefKey(ref)
		if seen[key] {
			continue
		}
		seen[key] = true
		result = append(result, ref)
	}
	return result
}

func groupRefsIfSupported(siteAdapter adapter.SiteAdapter, refs []model.DetailRef, request map[string]any) []model.DetailRef {
	grouper, ok := siteAdapter.(adapter.DetailRefGrouper)
	if !ok {
		return refs
	}
	return grouper.GroupDetailRefs(refs, request)
}

func refreshRulesIfSupported(ctx context.Context, siteAdapter adapter.SiteAdapter, request map[string]any) error {
	refresher, ok := siteAdapter.(adapter.RuleRefresher)
	if !ok {
		return nil
	}
	return refresher.RefreshRules(ctx, request)
}

func percentFor(index, total, start, end int) int {
	if total <= 0 {
		return start
	}
	span := end - start
	return start + (span*index)/total
}

func discoverMessage(total, success int) string {
	if total == 0 {
		return "未发现可采集详情"
	}
	if success > 0 {
		return fmt.Sprintf("已发现 %d 条详情，已完成 %d 条", total, success)
	}
	return fmt.Sprintf("已发现 %d 条详情", total)
}

func sleep(ctx context.Context, duration time.Duration) {
	if duration <= 0 {
		return
	}
	timer := time.NewTimer(duration)
	defer timer.Stop()
	select {
	case <-ctx.Done():
	case <-timer.C:
	}
}

func optionBool(options map[string]any, key string, fallback bool) bool {
	if options == nil {
		return fallback
	}
	switch value := options[key].(type) {
	case bool:
		return value
	case string:
		switch value {
		case "true", "1", "yes", "on":
			return true
		case "false", "0", "no", "off":
			return false
		}
	}
	return fallback
}

func optionInt(options map[string]any, key string, fallback int) int {
	if options == nil {
		return fallback
	}
	switch value := options[key].(type) {
	case int:
		return value
	case int64:
		return int(value)
	case float64:
		return int(value)
	case json.Number:
		parsed, err := value.Int64()
		if err == nil {
			return int(parsed)
		}
	}
	return fallback
}

func optionSeconds(options map[string]any, key string, fallback time.Duration) time.Duration {
	value := optionInt(options, key, -1)
	if value < 0 {
		return fallback
	}
	return time.Duration(value) * time.Second
}
