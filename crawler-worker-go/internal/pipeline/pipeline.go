package pipeline

import (
	"context"
	"crypto/rand"
	"encoding/json"
	"errors"
	"fmt"
	"log"
	"net/http"
	"runtime/debug"
	"strconv"
	"strings"
	"sync"
	"time"
	"unicode/utf8"

	"github.com/playwright-community/playwright-go"

	"file-sync-system/crawler-worker-go/internal/adapter"
	"file-sync-system/crawler-worker-go/internal/adapter/pixiv"
	"file-sync-system/crawler-worker-go/internal/adapter/uaa"
	"file-sync-system/crawler-worker-go/internal/backend"
	"file-sync-system/crawler-worker-go/internal/browser"
	"file-sync-system/crawler-worker-go/internal/checkpoint"
	"file-sync-system/crawler-worker-go/internal/config"
	"file-sync-system/crawler-worker-go/internal/httpx"
	"file-sync-system/crawler-worker-go/internal/model"
	"file-sync-system/crawler-worker-go/internal/redisqueue"
	"file-sync-system/crawler-worker-go/internal/uaaschedule"
	"file-sync-system/crawler-worker-go/internal/verification"
)

var errTaskStopped = errors.New("crawler task stopped")
var errTaskPaused = errors.New("crawler task paused")

var taskCancelPollInterval = 2 * time.Second

type TaskBackend interface {
	GetTask(ctx context.Context, taskID string) (backend.TaskState, bool, error)
	Progress(ctx context.Context, taskID string, progress backend.Progress) error
	Complete(ctx context.Context, taskID string) error
	Fail(ctx context.Context, taskID, message string) error
	Rules(ctx context.Context, ruleType string) ([]map[string]any, error)
	SaveArticle(ctx context.Context, article model.Article) error
	SaveArticleChapter(ctx context.Context, article model.Article, chapter model.Chapter) (bool, error)
	// FinalizeArticle 逐章落库结束后的收尾：跑一次保存后排重合并（同 bookKey 择优合并）并推阅读器事件。
	FinalizeArticle(ctx context.Context, siteCode, sourceID string, dedupe bool) error
	// BackfillChapterVolumes 把分卷元数据回填到已有章节（只改元数据、不重抓正文）。
	BackfillChapterVolumes(ctx context.Context, siteCode, sourceID string, chapters []uaa.ChapterVolumeInfo) error
	ArticleSummary(ctx context.Context, siteCode, sourceID string) (uaa.ArticleSummary, error)
	ChapterContentIDs(ctx context.Context, siteCode, sourceID, title, author string) ([]string, error)
	CrossSiteDuplicate(ctx context.Context, siteCode, title, author string) (model.CrossSiteDuplicate, error)
	SiteConfig(ctx context.Context, siteCode string) (backend.SiteConfig, error)
	// CrawlerFilters 读采集全局黑白名单（所有任务共用一份，和任务级 skipSourceIds 合并生效）。
	CrawlerFilters(ctx context.Context, siteCode string) backend.CrawlerFilterList
	AccountPool(ctx context.Context, siteCode string, memberChapters bool) (model.AccountPool, error)
	ReportUsage(ctx context.Context, report backend.UsageReport) error
	ReserveChapterQuota(ctx context.Context, accountID, taskID int64) (backend.QuotaReservation, error)
	ReleaseChapterQuota(ctx context.Context, accountID int64) error
	PauseTask(ctx context.Context, taskID, reason, message string) error
	SessionBundle(ctx context.Context, siteCode, profileID string) (browser.SessionBundle, error)
	UpdateBrowserInstance(ctx context.Context, taskID, managerProfileID, status, lastCDPURL, lastError string) error
	RuntimeConfig(ctx context.Context, taskID string) (backend.RuntimeConfig, bool, error)
	ReportEffectiveProxy(ctx context.Context, taskID, source, summary string) error
	// Logs 批量写任务日志：逐章落库（适配器边抓边存 / pipeline 整本返回后逐章存）每章写一行。
	Logs(ctx context.Context, taskID string, entries []map[string]string) error
	// NetworkOnline 读后端外网连通性；false 时任务应暂停而不是把条目记失败。
	NetworkOnline(ctx context.Context) (bool, error)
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
	cfg      config.Config
	backend  TaskBackend
	queue    Queue
	store    checkpoint.Store
	Schedule *uaaschedule.Scheduler
}

type TaskMessage struct {
	TaskID      string
	Site        string
	Adapter     string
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
	maxTasks := r.cfg.MaxConcurrentTasks
	if maxTasks <= 0 {
		maxTasks = 1
	}
	log.Printf("crawler-worker-go consumer started stream=%s group=%s consumer=%s maxConcurrentTasks=%d", r.cfg.TaskStream, r.cfg.ConsumerGroup, r.cfg.ConsumerName, maxTasks)
	slots := make(chan struct{}, maxTasks)
	var inflight sync.Map
	execute := func(message redisqueue.Message) {
		taskID := message.Fields["taskId"]
		defer func() {
			<-slots
			inflight.Delete(taskID)
			if recovered := recover(); recovered != nil {
				log.Printf("crawler-worker-go panic recovered taskId=%s: %v\n%s", taskID, recovered, debug.Stack())
				if taskID != "" {
					_ = r.backend.Fail(context.Background(), taskID, fmt.Sprintf("worker panic: %v", recovered))
				}
				if message.ID != "" {
					_ = r.queue.Ack(context.Background(), message.ID)
				}
			}
		}()
		r.processMessageWithFailureHandling(ctx, message)
	}
	for {
		select {
		case <-ctx.Done():
			return ctx.Err()
		default:
		}
		capacity := maxTasks - len(slots)
		if capacity <= 0 {
			// 所有槽位都在跑任务，等一个完成再补位。
			select {
			case <-ctx.Done():
				return ctx.Err()
			case <-time.After(200 * time.Millisecond):
			}
			continue
		}
		messages, err := r.queue.ClaimPending(ctx, capacity)
		if err != nil {
			return err
		}
		if len(messages) == 0 {
			messages, err = r.queue.ReadNew(ctx, capacity)
			if err != nil {
				return err
			}
		}
		for _, message := range messages {
			taskID := message.Fields["taskId"]
			if taskID != "" {
				if _, loaded := inflight.LoadOrStore(taskID, struct{}{}); loaded {
					// 该任务已经在跑；XAUTOCLAIM 会反复投递自己 pending 的消息，直接跳过。
					continue
				}
			}
			select {
			case <-ctx.Done():
				return ctx.Err()
			case slots <- struct{}{}:
				go execute(message)
			}
		}
	}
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
		// 锁可能仍被重启前的旧 worker 持有。不能 ack，否则锁过期后消息丢失，
		// 任务会永久停留在 RUNNING；保留 pending，等锁过期后由 XAUTOCLAIM 重新处理。
		log.Printf("crawler-worker-go task lock held, leave message pending message id=%s taskId=%s", message.ID, taskID)
		return nil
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
	err = r.HandleTask(ctx, message.Fields)
	if ctx.Err() != nil {
		return nil
	}
	if err != nil {
		return err
	}
	log.Printf("crawler-worker-go completed redis message id=%s taskId=%s", message.ID, taskID)
	return r.queue.Ack(ctx, message.ID)
}

func (r *Runner) HandleTask(ctx context.Context, fields map[string]string) error {
	message := TaskMessage{
		TaskID:      fields["taskId"],
		Site:        fields["site"],
		Adapter:     fields["adapter"],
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
	if message.Adapter == "" {
		if value, ok := request["adapter"].(string); ok {
			message.Adapter = value
		}
	}
	if message.Adapter == "" {
		message.Adapter = message.Site
	}
	if message.Site == "rule" && fields["taskSource"] == "READER_CACHE" {
		return r.runReaderCache(ctx, message, request)
	}
	siteAdapter, err := adapter.Resolve(message.Adapter)
	if err != nil {
		return r.fail(ctx, message.TaskID, err)
	}
	request["_site_code"] = message.Site
	request["_quota_resume"] = fields["quotaResume"] == "true"
	log.Printf("crawler-worker-go start task taskId=%s site=%s adapter=%s", message.TaskID, message.Site, adapter.Code(siteAdapter))
	if err := r.RunCrawlTask(ctx, message.TaskID, siteAdapter, request); err != nil {
		if errors.Is(err, errTaskPaused) {
			log.Printf("crawler-worker-go task paused taskId=%s", message.TaskID)
			return nil
		}
		return r.fail(ctx, message.TaskID, err)
	}
	return nil
}

// skipCrossSiteDuplicate 任务选项 skipCrossSiteDuplicate，默认开启。
func (r *Runner) skipCrossSiteDuplicate(request map[string]any) bool {
	options, ok := request["options"].(map[string]any)
	if !ok {
		return true
	}
	value, ok := options["skipCrossSiteDuplicate"]
	if !ok {
		return true
	}
	switch typed := value.(type) {
	case bool:
		return typed
	case string:
		return typed != "false"
	default:
		return true
	}
}

func (r *Runner) applyCrossSiteOption(request map[string]any, article *model.Article) {
	if (article.SiteCode == pixiv.SiteCode || article.SiteCode == uaa.SiteCode) && !r.skipCrossSiteDuplicate(request) {
		if article.Metadata == nil {
			article.Metadata = make(map[string]any)
		}
		article.Metadata["skipCrossSiteDuplicate"] = false
	}
}

func (r *Runner) RunCrawlTask(ctx context.Context, taskID string, siteAdapter adapter.SiteAdapter, request map[string]any) error {
	cp := checkpoint.New(r.cfg, taskID, r.store)
	if err := cp.Load(ctx); err != nil {
		return err
	}
	// 旧版额度暂停前已把缺章的书计为成功。必须在覆盖原阶段前修复，
	// 下方 reportProgress 会把修复后的断点和新阶段一起写回。
	if request["_quota_resume"] == true && adapter.Code(siteAdapter) == uaa.SiteCode && cp.ReopenLastSuccess() {
		log.Printf("crawler-worker-go reopen quota-paused book taskId=%s index=%d", taskID, cp.State.CurrentIndex)
	}
	if err := r.reportProgress(ctx, cp, taskID, "browser_starting", 3, "worker已领取任务", nil, nil, nil, ""); err != nil {
		return err
	}
	// 后端 NetworkStatusService 判定外网不可用时直接暂停：不要去请求站点，
	// 否则每条详情都会被记成失败，任务就变成「跳过上一本继续下一本」。
	if err := r.ensureNetwork(ctx, taskID); err != nil {
		return err
	}

	request["_skip_state"] = newSkipState()
	// 抓一章、落库一章、写一行日志：适配器每存成功一章，这里立刻写任务日志，
	// 任务详情里实时看到逐章推进（不等整本抓完）。总章数由适配器拿到目录后写入 _chapter_total，
	// 拿不到时日志不带 (n/N) 进度。
	request["_save_chapter"] = func(article model.Article, chapter model.Chapter) error {
		if err := verification.RejectVerificationChapter(article, chapter); err != nil {
			return err
		}
		if skippedChapter(request, chapter.Title, chapter.ChapterNo, chapter.ContentHash) {
			log.Printf("crawler-worker-go skip cross-site chapter title=%q no=%d", chapter.Title, chapter.ChapterNo)
			return nil
		}
		// 记下已落库的章：pipeline 拿到整本后不会再重复保存它（pixiv 等边抓边存的适配器）。
		progress := chapterSaveProgressOf(request)
		// 少于 N 字的章节不入库（需求 #6）。放在这里是因为适配器传进来的正文已经过正文规则清洗，
		// 带壳广告的章节不会被误判成短章；漫画按「话」计，不参与字数过滤。
		if min := minChapterWords(request); min > 0 && chapter.ContentType != "comic" {
			if words := chapterBodyWords(chapter); words > 0 && words < min {
				progress.markShort(chapter)
				log.Printf("crawler-worker-go skip short chapter title=%q no=%d words=%d min=%d",
					chapter.Title, chapter.ChapterNo, words, min)
				_ = r.backend.Logs(ctx, taskID, tooShortChapterLogEntry(
					chapter.ChapterNo, chapterLogTitle(chapter), words, min,
					progress.count(), chapterTotal(request)))
				return nil
			}
		}
		r.applyCrossSiteOption(request, &article)
		created, err := r.backend.SaveArticleChapter(ctx, article, chapter)
		if err != nil {
			return err
		}
		if created {
			insertedCounterOf(request).inc()
		}
		progress.mark(chapter)
		// 漫画按「话」上报图片进度（runComicTask 的 Progress），不写小说章节日志。
		if chapter.ContentType != "comic" {
			_ = r.backend.Logs(ctx, taskID, chapterSaveLogEntry(chapter, chapterLogTitle(chapter), progress.count(), chapterTotal(request)))
		}
		return nil
	}
	request["_chapter_save_progress"] = newChapterSaveProgress()
	// 分卷元数据回填：增量采集会跳过「已有正文」的章节，存量书因此拿不到 V43 的卷字段。
	// 适配器解析完目录后把「作品 + 整批卷信息」交过来，这里只更新元数据、不重抓正文。
	request["_backfill_volumes"] = func(siteCode, sourceID string, chapters []uaa.ChapterVolumeInfo) error {
		return r.backend.BackfillChapterVolumes(ctx, siteCode, sourceID, chapters)
	}
	// 需求 #5：新增章数计数器（只统计后端返回 created=true 的行）
	request["_inserted_count"] = &insertedCounter{}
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
			normalContentSelectors = siteAdapter.Metadata().NormalSelectors
		}
		required, err := verification.VerificationRequired(candidatePage, normalContentSelectors)
		if err != nil || !required {
			return candidatePage, err
		}
		options := verification.DefaultAutoOptions(normalContentSelectors)
		options.MaxAttempts = r.cfg.VerificationAutoAttempts
		options.AutoWait = r.cfg.VerificationAutoWait
		options.ControlWait = r.cfg.VerificationControlWait
		options.RetryDelay = r.cfg.VerificationRetryDelay
		options.PostClickWait = r.cfg.VerificationPostClickWait
		if value, ok := request["_x11_helper_url"].(string); ok {
			options.X11ClickURL = value
		}
		if value, ok := request["_x11_profile_id"].(string); ok {
			options.X11ProfileID = value
		}
		applyX11ClickOptions(&options, r.cfg)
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
		} else {
			// Turnstile/CF 通过后页面通常还停留在 challenge DOM，必须重新加载再取正文；
			// 否则会把已通过验证的页面误判为验证页。
			sleep(readyCtx, 2*time.Second)
			if _, reloadErr := candidatePage.Reload(); reloadErr == nil {
				_ = candidatePage.WaitForLoadState(playwright.PageWaitForLoadStateOptions{State: playwright.LoadStateDomcontentloaded})
				sleep(readyCtx, 2*time.Second)
			}
		}
		return candidatePage, verification.AssertNotVerificationPage(candidatePage, url, normalContentSelectors)
	}
	if err := refreshRulesIfSupported(ctx, siteAdapter, request); err != nil {
		return err
	}

	// 代理只有一个来源：后端 runtime-config 解析出的有效代理（§A4.2）。
	// 拿不到就报错，不自行回退站点参数、CloakBrowser Profile 或环境变量。
	runtimeCfg, ok, err := r.backend.RuntimeConfig(ctx, taskID)
	if err != nil {
		return fmt.Errorf("读取任务运行时配置失败: %w", err)
	}
	if !ok {
		return fmt.Errorf("任务运行时配置不存在: taskId=%s", taskID)
	}
	if strings.TrimSpace(runtimeCfg.ProxyError) != "" {
		return fmt.Errorf("任务代理不可用（%s）：请重新选择任务代理后再运行", runtimeCfg.ProxyError)
	}
	applyEffectiveProxy(request, runtimeCfg)
	log.Printf("crawler-worker-go effective proxy taskId=%s site=%s mode=%s source=%s proxy=%s",
		taskID, runtimeCfg.SiteCode, runtimeCfg.ProxyMode, stringValue(request["_effective_proxy_source"]), httpx.ProxyLabel(request))
	if reportErr := r.backend.ReportEffectiveProxy(ctx, taskID,
		stringValue(request["_effective_proxy_source"]),
		firstNonEmptyString(proxySummary(runtimeCfg.Proxy), "direct")); reportErr != nil {
		log.Printf("crawler-worker-go report effective proxy failed taskId=%s: %v", taskID, reportErr)
	}

	// 站点级配置：options/profile/域名池全部由后端站点设置提供，不再按站点 switch 环境变量。
	siteCode := adapter.Code(siteAdapter)
	if value, ok := request["_site_code"].(string); ok && strings.TrimSpace(value) != "" {
		siteCode = strings.TrimSpace(value)
	}
	siteCfg, siteCfgErr := r.backend.SiteConfig(ctx, siteCode)
	if siteCfgErr != nil {
		log.Printf("crawler-worker-go site config load failed site=%s: %v", siteCode, siteCfgErr)
	} else {
		request["_site_options"] = siteCfg.Options
		request["_site_profile_id"] = siteCfg.ProfileID
		request["_site_domains"] = siteCfg.Domains
	}
	// 采集全局黑白名单：所有任务共用一份（存量任务里的 options.skipSourceIds 仍兼容为黑名单）。
	// 取不到（后端未升级 / 网络抖动）时返回空名单，不阻断采集。
	request["_crawler_filters"] = r.backend.CrawlerFilters(ctx, siteCode)
	profileID, _ := request["_site_profile_id"].(string)
	siteOptions, _ := request["_site_options"].(map[string]any)
	options, _ := request["options"].(map[string]any)
	profileID = firstNonEmptyString(
		stringValue(request["sessionProfileId"]),
		stringValue(request["browserProfileId"]),
		stringValue(options["sessionProfileId"]),
		stringValue(options["browserProfileId"]),
		profileID,
	)

	// Cookie 以运行时实时读取为准（CloakBrowser profile，见 md/爬虫Cookie公共组件.md）。
	request["_http_cookie"] = ""
	// 没有会话 profile（任务/站点都没配 CloakBrowser 在线 profile）时不注册 cookie 提供者：
	// 直接按「未登录」处理，避免拼一个不存在的 <site>-main 名字去读 CDP。
	hasSessionProfile := strings.TrimSpace(profileID) != ""
	// Pixiv 必须登录（cf_clearance / cookie 来自 CloakBrowser 在线 profile）：
	// 没配会话时直接给出可操作提示，而不是自动建一个空 profile 再撞 Cloudflare。
	if adapter.Code(siteAdapter) == "pixiv" && !hasSessionProfile {
		return fmt.Errorf("Pixiv 采集需要浏览器会话：请在任务或站点设置里选择 CloakBrowser 在线 profile")
	}
	if cookieSite, ok := siteAdapter.(adapter.HTTPCookieSite); ok && hasSessionProfile {
		if domain := strings.TrimSpace(cookieSite.HTTPCookieDomain()); domain != "" {
			request["_http_cookie_provider"] = httpx.NewCookieProvider(browser.CDPCookieSource{
				Cfg:        r.cfg,
				SiteCode:   siteCode,
				ProfileRef: profileID,
				Domain:     domain,
			}, 10*time.Minute)
			// cf_clearance 过期后只刷新 Cookie 是救不回来的：让浏览器真的过一次验证再回读。
			// 自动点击只用 xdotool；不行就转人工（UI 上显示"等待人工验证"）。
			request["_http_recover"] = challengeRecovery(r.cfg, profileID, domain, siteAdapter.Metadata().NormalSelectors,
				func(statusCtx context.Context, phase, message string) {
					_ = r.reportProgress(statusCtx, cp, taskID, phase, 15, message, nil, nil, nil, "")
				})
		}
	}
	if hasSessionProfile {
		if bundle, err := r.backend.SessionBundle(ctx, siteCode, profileID); err == nil {
			if strings.TrimSpace(bundle.UserAgent) != "" {
				request["_http_user_agent"] = bundle.UserAgent
			}
			if cookie := cookieHeaderFromBundle(bundle); cookie != "" {
				request["_http_cookie"] = cookie
			}
		} else {
			log.Printf("crawler-worker-go session bundle unavailable site=%s profile=%s: %v", siteCode, profileID, err)
		}
	} else {
		log.Printf("crawler-worker-go no session profile site=%s (direct/http mode, no cookie)", siteCode)
	}
	// SIS001 默认走 HTTP 直连；只有站点设置中明确开启「使用浏览器」才启动浏览器。
	if adapter.Code(siteAdapter) == "sis001" {
		useBrowser := false
		if siteOptions != nil {
			if value, ok := siteOptions["useBrowser"].(bool); ok {
				useBrowser = value
			}
		}
		request["_http_direct_enabled"] = !useBrowser
	}
	// 代理已在上面按 runtime-config 统一注入。站点参数里的 options.proxy 属于历史隐藏字段
	// （V7 已删除），worker 不再读取；CloakBrowser Profile 自带的代理也不是来源。
	// HTTP 直连时 UA / 请求头必须与签发 cf_clearance 的浏览器一致（实测写死 Chrome/146
	// 或不发 UA 都会被 SIS001 判成人机验证页，浏览器自报 UA 才是 200）。
	// 会话包没有 UA 时，UA 与配套请求头都从 CDP 读，不在代码里写死。
	if strings.TrimSpace(stringValue(request["_http_user_agent"])) == "" && strings.TrimSpace(profileID) != "" {
		readyTimeout := r.cfg.PageTimeout
		if readyTimeout <= 0 {
			readyTimeout = config.DefaultPageTimeout
		}
		readyCtx, readyCancel := context.WithTimeout(ctx, readyTimeout)
		session, sessErr := browser.ReadProfileSession(readyCtx, r.cfg, profileID)
		readyCancel()
		if sessErr == nil {
			request["_http_user_agent"] = session.UserAgent
			if len(session.Headers) > 0 {
				request["_http_headers"] = session.Headers
			}
			log.Printf("crawler-worker-go http session from profile site=%s ua=%q headers=%d", siteCode, session.UserAgent, len(session.Headers))
		} else {
			log.Printf("crawler-worker-go read profile session failed site=%s: %v", siteCode, sessErr)
		}
	}
	directAdapter, hasDirectAdapter := siteAdapter.(adapter.DirectHTTPAdapter)
	useDirectHTTP := hasDirectAdapter && directAdapter.UseDirectHTTP(request)
	if useDirectHTTP {
		log.Printf("crawler-worker-go direct HTTP mode taskId=%s site=%s", taskID, siteCode)
	}
	// 漫画采集只用 App API，任何时候都不启动浏览器
	useBrowser := !useDirectHTTP && !isComicRequest(request) &&
		!(adapter.Code(siteAdapter) == uaa.SiteCode && r.cfg.UAAAPIEnabled)
	var remote *browser.RemoteBrowser
	if useBrowser {
		sessionBundle, _ := r.backend.SessionBundle(ctx, siteCode, profileID)
		recovery := r.recoveryOptions(taskID, request)
		opened, err := browser.OpenRemoteWithRecovery(ctx, r.cfg, sessionBundle, siteCode, profileID, recovery)
		if err != nil {
			return err
		}
		remote = opened
		defer remote.Close()
		_ = r.backend.UpdateBrowserInstance(ctx, taskID, remote.ManagerProfileID, "RUNNING", remote.CDPURL, "")
		defer r.backend.UpdateBrowserInstance(context.Background(), taskID, remote.ManagerProfileID, "STOPPED", remote.CDPURL, "")
		request["_x11_profile_id"] = remote.ManagerProfileID
	} else if adapter.Code(siteAdapter) == uaa.SiteCode {
		log.Printf("crawler-worker-go UAA API mode without browser taskId=%s", taskID)
	}
	ctx, stopCancelMonitor := r.withTaskCancellation(ctx, taskID, func() {
		if remote != nil {
			remote.Close()
		}
	})
	defer stopCancelMonitor()
	request["_uaa_browser_only"] = r.cfg.UAABrowserOnly
	request["_uaa_allow_empty_cookie"] = r.cfg.UAAAllowEmptyCookie
	request["_uaa_api_enabled"] = r.cfg.UAAAPIEnabled
	request["_uaa_api_login"] = ""
	request["_uaa_api_password"] = ""
	request["_uaa_member_chapters"] = r.cfg.UAAMemberChapters
	request["_uaa_api_viewid_novels"] = r.cfg.UAAAPIViewIDNovels
	request["_uaa_api_bootstrap"] = r.cfg.UAAAPIBootstrap
	if adapter.Code(siteAdapter) == uaa.SiteCode {
		// 需求 3.1（2026-12-01）：不再由任务上的「会员采集开关」决定用哪类账号。
		// 一个任务同时拿免费账户池与会员账户池：免费章节用免费账户取，会员章节用会员账户取；
		// 谁有谁没有决定采集范围（都有→正常采集，只有免费→只采免费章，只有会员→也能采免费章，
		// 都没有→任务明确失败）。账户是否会员由后端按 UAA user/info 的 isVip 自动判定。
		pool, err := r.backend.AccountPool(ctx, siteCode, true)
		if err != nil {
			return fmt.Errorf("读取 UAA 账号池失败: %w", err)
		}
		request["_uaa_member_chapters"] = !pool.GuestMode
		if pool.GuestMode {
			log.Printf("crawler-worker-go uaa guest mode site=%s (no login, random viewId)", siteCode)
		} else if allAccountsDailyExhausted(pool) && len(pool.MemberAccounts)+len(pool.FreeAccounts) == 0 {
			return r.pauseUAAQuota(ctx, taskID)
		} else if !r.installUAAAccountPools(request, pool) {
			return fmt.Errorf("UAA 没有可用账号（免费账户与会员账户都没有），请先在站点设置中配置或重置账号")
		} else {
			r.installUAAChapterQuotaHooks(request, taskID)
			request["_uaa_usage"] = func(account model.AccountItem, outcome string) {
				r.reportUAAUsage(ctx, taskID, request, account, outcome, "")
			}
			if r.Schedule != nil {
				session := r.Schedule.Start(ctx, taskID)
				defer session.Close()
				request["_uaa_schedule"] = session
				if r.cfg.UAAAPIEnabled && !isComicRequest(request) {
					if err := session.EnableFair(ctx); err != nil {
						return err
					}
					request["_uaa_filtered"] = func(ch model.Chapter) bool {
						words := chapterBodyWords(ch)
						return skippedChapter(request, ch.Title, ch.ChapterNo, ch.ContentHash) || (words > 0 && words < minChapterWords(request))
					}
					request["_uaa_attempt"] = r.quotaAttempt(taskID)
				} else {
					account, ok, err := uaa.ChooseTaskAccount(ctx, request, nil)
					if err != nil {
						return err
					}
					if ok {
						applyUAAAccount(request, account)
					} else if isComicRequest(request) {
						return r.pauseUAAQuota(ctx, taskID)
					}
				}
			}
		}
		if apiDomains := pool.Domains["api"]; len(apiDomains) > 0 {
			request["_uaa_api_base"] = apiDomains[0].URL
			request["_uaa_api_bootstrap"] = apiDomains[0].URL
			if len(apiDomains) > 1 {
				request["_uaa_api_backup"] = apiDomains[1].URL
			}
		} else {
			return fmt.Errorf("UAA 站点没有启用的 API 域名")
		}
	}

	// 漫画任务：账号池 / 代理 / RuntimeConfig 都已就绪，直接走漫画分支
	// （列表采集 = 翻 N 页漫画列表，详情采集 = 指定作品全量抓话）。
	if adapter.Code(siteAdapter) == uaa.SiteCode && isComicRequest(request) {
		var comicErr error
		if strings.EqualFold(stringValue(request["taskType"]), "crawl_list") {
			comicErr = r.runComicListTask(ctx, cp, taskID, request)
		} else {
			comicErr = r.runComicTask(ctx, cp, taskID, request)
		}
		switch {
		case uaa.IsDailyQuotaError(comicErr):
			return r.pauseUAAQuota(ctx, taskID)
		case uaa.IsDailyQuotaCheckError(comicErr):
			if err := r.backend.PauseTask(ctx, taskID, "DAILY_QUOTA_CHECK_FAILED", "漫画额度校验失败，请检查后端后恢复"); err != nil {
				return err
			}
			return errTaskPaused
		case uaa.IsCaptchaRequired(comicErr):
			if err := r.backend.PauseTask(ctx, taskID, "VERIFICATION_REQUIRED", "漫画读取需要人工完成 478 图形验证"); err != nil {
				return err
			}
			return errTaskPaused
		}
		return comicErr
	}

	request["_x11_helper_url"] = r.cfg.X11ClickURL
	// 适配器在内部串行翻页（Pixiv 的 lastId / last_order 游标）时按这个间隔停顿，
	// 与 pipeline 在列表页之间 sleep 的节奏保持一致。
	request["_request_delay"] = r.cfg.RequestDelay

	refs := cp.Refs()
	if len(refs) > 0 {
		// 续跑的任务：checkpoint 里的 refs 是上次抓取时归并的结果。
		// 归并规则升级后（例如新增「同书名同作者」合并），必须重新归一次再继续，
		// 否则会把同一本书的帖子继续按单帖写成多篇。
		if regrouped := groupRefsIfSupported(siteAdapter, refs, request); len(regrouped) != len(refs) {
			refs = dedupeRefs(regrouped)
			// resetCounts=false：重归只改变 refs 结构，已经保存成功的条目和计数必须保留，
			// 否则续跑任务会在中途把 successCount/failedCount 清零，进度看起来像从头开始。
			if err := cp.SaveRefs(ctx, refs, false); err != nil {
				return err
			}
			log.Printf("crawler-worker-go regrouped checkpoint refs taskId=%s before=%d after=%d", taskID, len(cp.Refs()), len(refs))
		}
	}
	// 失败白名单对「续跑」同样必须生效（任务 26 事故：白名单只在重新发现列表时过滤，
	// 续跑直接用 checkpoint 里的 refs，于是编辑任务加了白名单后点「运行/重试」照样把命中的书采完）。
	// 过滤要连带重排 checkpoint 里的失败点/续跑下标，见 checkpoint.FilterRefs。
	skipMatcher := skipRefMatcher(request)
	if skipMatcher != nil {
		if removed, err := cp.FilterRefs(ctx, skipMatcher); err != nil {
			return err
		} else if len(removed) > 0 {
			refs = cp.Refs()
			log.Printf("crawler-worker-go skip source ids taskId=%s skipped=%d remaining=%d source=checkpoint",
				taskID, len(removed), len(refs))
		}
	}
	if len(refs) == 0 {

		listURLs, err := siteAdapter.BuildListURLs(request)
		if err != nil {
			return err
		}
		if fetchAllListPages(request) {
			if enumerator, ok := siteAdapter.(adapter.ListPageEnumerator); ok {
				expanded, err := enumerator.EnumerateListURLs(ctx, browserPage(remote), request)
				if err != nil {
					return err
				}
				if len(expanded) > 0 {
					listURLs = expanded
				}
			}
		}
		for i, listURL := range listURLs {
			totalCount := len(listURLs)
			if err := r.reportProgress(ctx, cp, taskID, "fetching_list", percentFor(i+1, totalCount, 5, 30), fmt.Sprintf("抓取列表页 %d/%d", i+1, totalCount), &totalCount, nil, nil, listURL); err != nil {
				return err
			}
			discovered, err := siteAdapter.DiscoverDetails(ctx, browserPage(remote), listURL, request)
			if err != nil {
				return err
			}
			refs = append(refs, discovered...)
			if adapter.Code(siteAdapter) != uaa.SiteCode {
				sleep(ctx, r.cfg.RequestDelay)
			}
		}
		refs = dedupeRefs(refs)
		refs = groupRefsIfSupported(siteAdapter, refs, request)
		refs = dedupeRefs(refs)
		// 失败白名单：任务 options.skipSourceIds 里的条目不进详情队列。
		// 用于「某本书在源站稳定 500」这类坏条目，避免一条坏书把整批列表判失败。
		refs, skippedRefs := filterSkipRefs(refs, request)
		if len(skippedRefs) > 0 {
			log.Printf("crawler-worker-go skip source ids taskId=%s skipped=%d remaining=%d",
				taskID, len(skippedRefs), len(refs))
		}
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
	chapters := newChapterProgress(total, success)
	request["_chapter_progress"] = func(ref model.DetailRef, bookTitle string, chapterTotal, done, chapterNo int, chapterTitle string) {
		if !chapters.update(ref, bookTitle, chapterTotal, done, chapterNo, chapterTitle) {
			return
		}
		snapshot := chapters.snapshot()
		snapshot.InsertedTotal = insertedCounterOf(request).value()
		if err := r.reportChapterProgress(ctx, taskID, chapters.percent(), chapterMessage(snapshot), total, ref.SourceURL, snapshot); err != nil && ctx.Err() == nil {
			log.Printf("crawler-worker-go failed to report chapter progress taskId=%s: %v", taskID, err)
		}
	}
	// P0/P1：跳过事件与入库进度分离。
	//
	// 适配器在「因额度/478/游客限制跳过某章」时也会推进 ChapterProgress（进度条语义需要），
	// 但那样界面会把跳过显示成「已处理 第N章」（2026-12-02 误报）。这里额外接一个
	// ChapterSkipped：① 写一条明确的任务日志，② 累计到任务级统计随进度上报。
	skipStats := newChapterSkipStats()
	request["_chapter_skipped"] = func(ref model.DetailRef, bookTitle string, chapterTotal, done, chapterNo int, chapterTitle, reason string) {
		skipStats.record(reason)
		message := fmt.Sprintf("跳过第 %d 章：%s（%s）· 本书 %d/%d · 累计跳过 %d 章",
			chapterNo, chapterTitle, chapterSkipReasonLabel(reason), done, chapterTotal, skipStats.total())
		// 进度消息写成「跳过…」，界面不会再把它当「已处理」。
		if err := r.reportChapterProgress(ctx, taskID, chapters.percent(), message, total, ref.SourceURL, chapters.snapshot()); err != nil && ctx.Err() == nil {
			log.Printf("crawler-worker-go failed to report skipped chapter taskId=%s: %v", taskID, err)
		}
		// 写一条任务日志（前端日志抽屉直接可见，带原因），而不是只留 worker stdout。
		_ = r.backend.Logs(ctx, taskID, skippedChapterLogEntry(chapterNo, chapterTitle, reason, done, chapterTotal))
	}
	if err := r.reportProgress(ctx, cp, taskID, "discovering", 35, discoverMessage(total, success), &total, &success, &failed, ""); err != nil {
		return err
	}

	startIndex := cp.NextIndex()
	if retryStart := cp.RetryStartIndex(); retryStart != nil {
		startIndex = min(startIndex, *retryStart)
	}
	items := pendingDetailItems(cp, refs, startIndex)
	if concurrency := detailConcurrency(r.cfg, len(items)); concurrency > 1 {
		log.Printf("crawler-worker-go detail concurrency enabled taskId=%s concurrency=%d refs=%d", taskID, concurrency, len(items))
		if err := r.processDetailsConcurrently(ctx, cp, taskID, siteAdapter, request, remote, items, total, concurrency, chapters); err != nil {
			return err
		}
	} else {
		for _, item := range items {
			if err := r.processDetailItem(ctx, cp, nil, taskID, siteAdapter, request, browserPage(remote), item, total, chapters); err != nil {
				return err
			}
		}
	}

	if failed := len(cp.FailedRefs()); failed > 0 {
		success := cp.State.SuccessCount
		if success == 0 {
			return r.backend.Fail(ctx, taskID, fmt.Sprintf("详情采集全部失败，共 %d 条；请查看日志定位原因", failed))
		}
		// 单条失败不阻塞整本列表：已经成功的条目已经入库，再把任务判失败只会让「重试」
		// 反复回到同一条坏数据上。这里按完成处理，把失败条数与原因留在日志里。
			message := fmt.Sprintf("完成：成功 %d 条，失败 %d 条已跳过（可在日志中查看失败原因，或在「设置 → 采集黑白名单」加入黑名单）", success, failed)
		if skipSummary := skipStats.summary(); skipSummary != "" {
			message += "；" + skipSummary
		}
		log.Printf("crawler-worker-go partial failure taskId=%s success=%d failed=%d", taskID, success, failed)
		_ = r.reportProgress(ctx, cp, taskID, "completed", 100, message, &total, &success, &failed, "")
		if err := r.backend.Complete(ctx, taskID); err != nil {
			return err
		}
		return cp.Clear(ctx)
	}
	// 全部条目成功，但有章节因额度/478 被跳过：把跳过汇总写进任务日志，
	// 避免出现「任务成功 100%，但书里还缺几十章」却没有任何说明的情况。
	if skipSummary := skipStats.summary(); skipSummary != "" {
		log.Printf("crawler-worker-go chapter skips taskId=%s summary=%s quota=%d", taskID, skipSummary, skipStats.quotaExhausted())
		_ = r.backend.Logs(ctx, taskID, []map[string]string{
			{"level": "WARN", "phase": "skipped", "message": "部分章节未入库 — " + skipSummary},
		})
	}
	if err := r.backend.Complete(ctx, taskID); err != nil {
		return err
	}
	return cp.Clear(ctx)
}

// isComicRequest 判断任务是不是漫画：payload.contentType 或 options.contentType 为 comic。
func isComicRequest(request map[string]any) bool {
	if value, ok := request["contentType"].(string); ok && strings.EqualFold(strings.TrimSpace(value), "comic") {
		return true
	}
	options, _ := request["options"].(map[string]any)
	if options != nil {
		if value, ok := options["contentType"].(string); ok && strings.EqualFold(strings.TrimSpace(value), "comic") {
			return true
		}
		if value, ok := options["comicId"].(string); ok && strings.TrimSpace(value) != "" {
			return true
		}
	}
	scope, _ := request["scope"].(map[string]any)
	if scope != nil {
		if startURL, ok := scope["startUrl"].(string); ok && strings.Contains(startURL, "/comic/") {
			return true
		}
	}
	return false
}

// runComicTask 执行漫画详情采集：目录 → 逐话图片 → 后端落库（silo + object key）。
// 作品的话数不设上限：目录里有几话就抓几话，页数上限只作用于列表采集。
func (r *Runner) runComicTask(ctx context.Context, cp *checkpoint.TaskCheckpoint, taskID string, request map[string]any) error {
	saveChapter, _ := request["_save_chapter"].(func(model.Article, model.Chapter) error)
	cancelCheck, _ := request["_cancel_check"].(func(context.Context) error)
	if err := r.reportProgress(ctx, cp, taskID, "crawling", 8, "已连接 UAA App API，正在读取漫画目录", nil, nil, nil, ""); err != nil {
		return err
	}
	result, err := uaa.CrawlComic(ctx, request, uaa.ComicCrawlHooks{
		Attempt:        r.quotaAttempt(taskID),
		SaveChapter:    saveChapter,
		CancelCheck:    cancelCheck,
		OnlyChapterIDs: comicOnlyChapterIDs(request),
		LoadExisting:   r.comicExistingLookup(ctx, stringValue(request["site"])),
		Delay:          r.cfg.RequestDelay,
		Progress: func(done, total int, chapterTitle string) {
			percent := 10
			if total > 0 {
				percent = 10 + done*80/total
			}
			if err := r.reportProgress(ctx, cp, taskID, "crawling", percent,
				fmt.Sprintf("漫画进度 %d/%d：%s", done, total, chapterTitle), &total, &done, nil, ""); err != nil {
				log.Printf("crawler-worker-go comic progress failed taskId=%s: %v", taskID, err)
			}
		},
	})
	if err != nil {
		return err
	}
	if result.FailedChapters > 0 {
		message := fmt.Sprintf("漫画采集完成：成功 %d 话 / 失败 %d 话 / 无权限 %d 话",
			result.SavedChapters, result.FailedChapters, result.LockedChapters)
		if result.SavedChapters == 0 {
			return r.backend.Fail(ctx, taskID, message)
		}
		// 有成功话就按完成处理：线上偶发失败不该让整本反复重跑
		log.Printf("crawler-worker-go comic partial failure taskId=%s saved=%d failed=%d",
			taskID, result.SavedChapters, result.FailedChapters)
		_ = r.reportProgress(ctx, cp, taskID, "completed", 100, message, nil, nil, nil, "")
		if err := r.backend.Complete(ctx, taskID); err != nil {
			return err
		}
		return cp.Clear(ctx)
	}
	if err := r.backend.Complete(ctx, taskID); err != nil {
		return err
	}
	return cp.Clear(ctx)
}

// comicExistingLookup 返回「查该作品已有正文的话」的回调（sourceId 列表）。
// 只跳过有内容的章节：PENDING 空壳不在内，重跑时会把缺正文的话重新抓一遍补齐。
// 失败只记日志、按全量抓（不阻断采集）；查不到作品也按全量。
func (r *Runner) comicExistingLookup(ctx context.Context, siteCode string) func(string) ([]string, []string) {
	return func(comicID string) ([]string, []string) {
		if r.backend == nil || comicID == "" {
			return nil, nil
		}
		ids, err := r.backend.ChapterContentIDs(ctx, siteCode, comicID, "", "")
		if err != nil {
			log.Printf("crawler-worker-go comic skip lookup failed comic=%s err=%v", comicID, err)
			return nil, nil
		}
		if len(ids) == 0 {
			return nil, nil
		}
		return ids, nil
	}
}

// runComicListTask 执行漫画列表采集：翻 maxPages 页「最近更新」列表，逐本全量抓话。
// maxPages 与小说列表页上限完全同义（0 = 全部页）。
func (r *Runner) runComicListTask(ctx context.Context, cp *checkpoint.TaskCheckpoint, taskID string, request map[string]any) error {
	saveChapter, _ := request["_save_chapter"].(func(model.Article, model.Chapter) error)
	cancelCheck, _ := request["_cancel_check"].(func(context.Context) error)
	scope, _ := request["scope"].(map[string]any)
	maxPages := optionInt(scope, "maxPages", 1)
	if maxPages < 0 {
		maxPages = 0
	}
	if err := r.reportProgress(ctx, cp, taskID, "fetching_list", 5, "正在读取漫画列表", nil, nil, nil, ""); err != nil {
		return err
	}
	comicIDs, err := uaa.ListComicIDs(ctx, request, maxPages)
	if err != nil {
		return err
	}
	if len(comicIDs) == 0 {
		return r.backend.Fail(ctx, taskID, "漫画列表没有返回任何作品：请检查列表入口与账号登录态")
	}
	if limit := r.cfg.MaxDetailPerTask; limit > 0 && len(comicIDs) > limit {
		comicIDs = comicIDs[:limit]
	}
	total := len(comicIDs)
	siteCode := stringValue(request["site"])
	// 断点续跑：每本漫画完成后写 checkpoint（成功/失败都记），
	// 取消或重启后 retry 会跳过已完成的作品，不再从头遍历。
	if err := cp.Load(ctx); err != nil {
		log.Printf("crawler-worker-go comic list checkpoint load failed taskId=%s err=%v", taskID, err)
	}
	done := cp.SuccessIDs()
	processed := 0
	for _, comicID := range comicIDs {
		if done[siteCode+":"+comicID] {
			processed++
		}
	}
	if processed > 0 {
		log.Printf("crawler-worker-go comic list resume taskId=%s done=%d total=%d", taskID, processed, total)
	}
	saved, failed, locked := 0, 0, 0
	for index, comicID := range comicIDs {
		ref := model.DetailRef{SiteCode: siteCode, SourceID: comicID,
			SourceURL: uaa.BaseURL + "/comic/" + comicID}
		if done[siteCode+":"+comicID] {
			continue
		}
		if cancelCheck != nil {
			if err := cancelCheck(ctx); err != nil {
				return err
			}
		}
		percent := 8 + processed*85/max(1, total)
		if err := r.reportProgress(ctx, cp, taskID, "crawling", percent,
			fmt.Sprintf("漫画 %d/%d：%s", processed+1, total, comicID), &total, &processed, nil, ""); err != nil {
			return err
		}
		result, err := uaa.CrawlComic(ctx, comicRequestWithID(request, comicID), uaa.ComicCrawlHooks{
			Attempt:      r.quotaAttempt(taskID),
			SaveChapter:  saveChapter,
			CancelCheck:  cancelCheck,
			LoadExisting: r.comicExistingLookup(ctx, siteCode),
			Delay:        r.cfg.RequestDelay,
		})
		if err != nil {
			if uaa.IsDailyQuotaError(err) || uaa.IsDailyQuotaCheckError(err) || uaa.IsCaptchaRequired(err) {
				return err
			}
			if isNetworkError(err) {
				_ = r.backend.PauseTask(ctx, taskID, pauseReasonNetworkOffline,
					"网络中断，任务已暂停；网络恢复后自动继续："+err.Error())
				return errTaskPaused
			}
			failed++
			processed++
			if markErr := cp.MarkFailure(ctx, index, ref, err.Error()); markErr != nil {
				log.Printf("crawler-worker-go comic list mark failure failed taskId=%s comic=%s err=%v", taskID, comicID, markErr)
			}
			log.Printf("crawler-worker-go comic list item failed taskId=%s comic=%s err=%v", taskID, comicID, err)
			continue
		}
		saved += result.SavedChapters
		failed += result.FailedChapters
		locked += result.LockedChapters
		processed++
		if markErr := cp.MarkSuccess(ctx, index, ref, 1); markErr != nil {
			log.Printf("crawler-worker-go comic list mark success failed taskId=%s comic=%s err=%v", taskID, comicID, markErr)
		}
		sleep(ctx, r.cfg.RequestDelay)
	}
	if failed > 0 {
		message := fmt.Sprintf("漫画列表采集：作品 %d 本 / 成功 %d 话 / 失败 %d 话 / 无权限 %d 话",
			total, saved, failed, locked)
		if saved == 0 {
			return r.backend.Fail(ctx, taskID, message)
		}
		log.Printf("crawler-worker-go comic list partial failure taskId=%s saved=%d failed=%d", taskID, saved, failed)
		_ = r.reportProgress(ctx, cp, taskID, "completed", 100, message, nil, nil, nil, "")
		if err := r.backend.Complete(ctx, taskID); err != nil {
			return err
		}
		return cp.Clear(ctx)
	}
	if err := r.backend.Complete(ctx, taskID); err != nil {
		return err
	}
	return cp.Clear(ctx)
}

// comicOnlyChapterIDs 读取追更增量下发的「只抓这些话」白名单（options.comicChapterIds）。
func comicOnlyChapterIDs(request map[string]any) []string {
	options, _ := request["options"].(map[string]any)
	if options == nil {
		return nil
	}
	raw, ok := options["comicChapterIds"]
	if !ok {
		return nil
	}
	values, _ := raw.([]any)
	ids := make([]string, 0, len(values))
	for _, value := range values {
		if text := strings.TrimSpace(stringValue(value)); text != "" {
			ids = append(ids, text)
		}
	}
	return ids
}

// comicRequestWithID 为列表里的每本漫画克隆一份请求：只改 scope.startUrl 与 options.comicId，
// 其余（账号、代理、API 客户端缓存）全部复用同一份。
func comicRequestWithID(request map[string]any, comicID string) map[string]any {
	cloned := make(map[string]any, len(request)+2)
	for key, value := range request {
		cloned[key] = value
	}
	options := make(map[string]any)
	if current, ok := request["options"].(map[string]any); ok {
		for key, value := range current {
			options[key] = value
		}
	}
	options["comicId"] = comicID
	cloned["options"] = options
	scope := make(map[string]any)
	if current, ok := request["scope"].(map[string]any); ok {
		for key, value := range current {
			scope[key] = value
		}
	}
	scope["startUrl"] = uaa.BaseURL + "/comic/" + comicID
	cloned["scope"] = scope
	return cloned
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
		// 浏览器模式同样只使用后端下发的有效代理；直连时为空，EnsureProfile 会清空 Profile 代理。
		ProxyOverride: stringValue(request["_http_proxy"]),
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

func (r *Runner) processDetailsConcurrently(ctx context.Context, cp *checkpoint.TaskCheckpoint, taskID string, siteAdapter adapter.SiteAdapter, request map[string]any, remote *browser.RemoteBrowser, items []detailItem, total, concurrency int, chapters *chapterProgress) error {
	// UAA 必须单并发：切号会改共享 request（登录信息/当前账户），多 goroutine 会错位甚至 panic
	// Pixiv 的逐章回调同样共享 request 和本书进度，不能跨书并发复用。
	if (adapter.Code(siteAdapter) == uaa.SiteCode || adapter.Code(siteAdapter) == pixiv.SiteCode) && concurrency > 1 {
		log.Printf("crawler-worker-go %s tasks force detailConcurrency=1 (requested=%d)", adapter.Code(siteAdapter), concurrency)
		concurrency = 1
	}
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
			var page playwright.Page
			if remote != nil {
				created, err := remote.Context.NewPage()
				if err != nil {
					select {
					case errCh <- err:
					default:
					}
					cancel()
					return
				}
				page = created
				defer page.Close()
				page.SetDefaultTimeout(float64(maxDurationValue(time.Second, r.cfg.PageTimeout).Milliseconds()))
			}
			for item := range itemCh {
				if err := r.processDetailItem(workCtx, cp, &cpMu, taskID, siteAdapter, request, page, item, total, chapters); err != nil {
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

func (r *Runner) processDetailItem(ctx context.Context, cp *checkpoint.TaskCheckpoint, cpMu *sync.Mutex, taskID string, siteAdapter adapter.SiteAdapter, request map[string]any, page playwright.Page, item detailItem, total int, chapters *chapterProgress) error {
	index := item.index
	ref := item.ref
	if chapters == nil {
		chapters = newChapterProgress(1, 0)
	}
	chapters.startBook(ref)
	if err := ensureTaskActive(ctx, r.backend, taskID); err != nil {
		return err
	}
	// 每次调用适配器前重置逐章落库状态：适配器可能在本次解析里就按章调了 _save_chapter
	// （pixiv「抓一章、存一章」），下面据此判断哪些章已经入库、哪些还要补存。
	saveProgress := chapterSaveProgressOf(request)
	saveProgress.reset()
	if err := r.withCheckpointLock(cpMu, func() error {
		if err := cp.MarkRunning(ctx, index, ref); err != nil {
			return err
		}
		success := cp.State.SuccessCount
		failed := len(cp.FailedRefs())
		return r.reportProgressWithChapters(ctx, cp, taskID, "fetching_detail", chapters.percent(), fmt.Sprintf("抓取详情 %d/%d", index+1, total), &total, &success, &failed, ref.SourceURL, chapters)
	}); err != nil {
		return err
	}
	// 跨站重复：只为「当前这本」准备跳章键，处理完立即清空（§B3.10 ①）。
	skipState := skipStateOf(request)
	skipState.Clear()
	defer skipState.Clear()
	// 两站逐章写入由后端记录来源映射。不能在保存前只凭章名丢弃正文，
	// 否则无法记住第二站的章节 ID，下一轮还会再次下载。
	incremental := (adapter.Code(siteAdapter) == pixiv.SiteCode || adapter.Code(siteAdapter) == uaa.SiteCode) && !isComicRequest(request)
	if !incremental && r.skipCrossSiteDuplicate(request) {
		if duplicate, err := r.backend.CrossSiteDuplicate(ctx, ref.SiteCode, ref.Title, ref.Author); err == nil && duplicate.Exists {
			keys := crossSiteSkipKeys(duplicate)
			if len(keys) > 0 {
				skipState.Set(keys)
				log.Printf("crawler-worker-go cross-site duplicate site=%s sourceId=%s title=%q matches=%d keys=%d",
					ref.SiteCode, ref.SourceID, ref.Title, len(duplicate.Matches), len(keys))
			}
		}
	}
	// tried 记录本轮已经试过的账号：换号只在「同类账户池」里挑，不再盲目遍历合并列表。
	// 需求 3.1：免费章用免费账户取、会员章用会员账户取，两类号不能互相顶替
	// （免费号读会员章只会拿到占位正文，会员号读免费章则白白消耗额度）。
	tried := map[int64]bool{}
	var current model.AccountItem
	if account, ok := request["_uaa_account"].(model.AccountItem); ok {
		current = account
		tried[current.ID] = true
	}
	// 小说详情：告诉适配器「哪些章节已经有正文」，只跳过这些；
	// 目录里有、正文为空的 PENDING 壳会被重新抓一遍补齐（追更/整本重抓都走这里）。
	if adapter.Code(siteAdapter) == uaa.SiteCode && !isComicRequest(request) {
		// P3：额度用尽标记按「任务 + 本次详情」隔离。同一 request 会被多本书复用，
		// 上一本书里被判「今天用尽」的号，到下一本书必须重新按真实额度去试——
		// 否则账号次日恢复额度后，worker 只要没重启就会一直跳过它。
		uaa.ClearExhaustedAccounts(request)
	}
	if incremental {
		options, _ := request["options"].(map[string]any)
		manual := options["recrawlArticleId"] != nil && options["followIncrement"] != true
		// 目录解析后才有直链的真实书名、作者。每本书独立返回集合，查询失败不能沿用上一本。
		request["_ready_chapters"] = func(source, title, author string) map[string]bool {
			book := ref
			book.Title = title
			book.SourceID = source
			_, _, white := buildWorkFilter(request).shouldSkip(book)
			if white || (manual && adapter.Code(siteAdapter) == pixiv.SiteCode) {
				return nil
			}
			if !r.skipCrossSiteDuplicate(request) {
				title, author = "", ""
			}
			ids, err := r.backend.ChapterContentIDs(ctx, ref.SiteCode, source, title, author)
			if err != nil {
				log.Printf("crawler-worker-go content ids lookup failed site=%s sourceId=%s err=%v", ref.SiteCode, source, err)
				return nil
			}
			ready := make(map[string]bool, len(ids))
			for _, id := range ids {
				ready[id] = true
			}
			return ready
		}
	}
	var articles []model.Article
	var err error
	// quotaExhausted 记录「本次详情里出现过账号额度用尽」，用于在所有账号都试过之后
	// 区分「额度确实用尽」与「其它失败」，避免把额度问题误报成别的错误。
	quotaExhausted := false
	for {
		articles, err = siteAdapter.ParseDetail(ctx, page, ref, request)
		if err == nil || adapter.Code(siteAdapter) != uaa.SiteCode {
			break
		}
		if uaa.HasChapterPool(request) && (uaa.IsDailyQuotaError(err) || uaa.IsCaptchaRequired(err)) {
			break
		}
		var outcome string
		switch {
		case uaa.IsCaptchaRequired(err):
			// 478 无法自动恢复：先在账户池里把这个号标成「待提交图形验证码」再换号。
			outcome = "VERIFICATION_REQUIRED"
		case uaa.IsDailyQuotaError(err):
			outcome = "DAILY_QUOTA_EXHAUSTED"
			quotaExhausted = true
		case uaa.IsFatal(err):
			outcome = "LOGIN_FAILED"
		case uaa.IsQuotaError(err):
			outcome = "QUOTA_EXHAUSTED"
		}
		if outcome == "" {
			break
		}
		if used, ok := request["_uaa_account"].(model.AccountItem); ok {
			current = used
			tried[used.ID] = true
		}
		r.reportUAAUsage(ctx, taskID, request, current, outcome, err.Error())
		// 换号策略：把「本次还没试过的账号」全部看成候选，会员号优先、免费号兜底。
		//
		// 这里**不能**只看当前账号属于哪个池：之前就是这么写的，结果会员号额度用尽时
		// 只在会员池里换号，会员池一试完就 break，免费账户明明还有额度却从未被尝试，
		// 最后落到「所有 UAA 账号今日额度已用尽」把任务停掉（2026-12-02 事故）。
		next, ok, chooseErr := uaa.ChooseTaskAccount(ctx, request, tried)
		if chooseErr != nil {
			return chooseErr
		}
		if !ok {
			break
		}
		applyUAAAccount(request, next)
		tried[next.ID] = true
		log.Printf("crawler-worker-go switch uaa account site=%s pool=%s from=%s to=%s reason=%s",
			request["_site_code"], poolKindOf(next), current.Label, next.Label, outcome)
		current = next
	}
	if err != nil && uaa.IsCaptchaRequired(err) && !uaa.HasChapterPool(request) {
		// 478 只停用「撞到的这个账号」，**不重试整本**：
		//   - 上面已经把该号上报为 VERIFICATION_REQUIRED，后端会把它置为待人工处理并停止调度；
		//   - 这里再把它从本次任务的候选池里剔除，确保后续不会再选中它；
		//   - 单章级别的换号重试由适配器内逐章完成（撞 478 的**那一章**换号重取，然后继续往下采），
		//     所以这里只处理「连适配器都救不回来」的情形：直接停用该号并如实报错，
		//     不要整本重来——重来会白白重复前面已经采好的章节。
		disableAccountForTask(request, current)
	}
	if err != nil && uaa.IsCaptchaRequired(err) {
		// 所有账号都撞了 478 / 都不可用：这才暂停任务，等人处理完再恢复调度。
		message := "UAA 账号全部触发 478（需人工提交图形验证码），已停止调度这些账号；" +
			"请到「站点设置 → 站点账户」用页面显示的账号密码手动登录提交验证码，再点「恢复调度」"
		_ = r.backend.PauseTask(ctx, taskID, "VERIFICATION_REQUIRED", message)
		return errTaskPaused
	}
	if err != nil && uaa.IsDailyQuotaError(err) {
		message := dailyQuotaPauseMessage(request, tried)
		_ = r.backend.PauseTask(ctx, taskID, "DAILY_QUOTA_EXHAUSTED", message)
		return errTaskPaused
	}
	// 待采章节只能由会员账户读取时，直接暂停，保留当前书的断点。
	if err != nil && uaa.IsMemberQuotaExhausted(err) {
		message := "UAA 会员账户今日额度已用尽：" + err.Error() + "；任务已暂停，次日 00:05 自动恢复"
		_ = r.backend.PauseTask(ctx, taskID, "DAILY_QUOTA_EXHAUSTED", message)
		return errTaskPaused
	}
	if err != nil && uaa.IsDailyQuotaCheckError(err) {
		message := "UAA 每日额度校验失败，任务已暂停；请检查后端额度接口后手动恢复"
		_ = r.backend.PauseTask(ctx, taskID, "DAILY_QUOTA_CHECK_FAILED", message)
		return errTaskPaused
	}
	_ = quotaExhausted
	if err == nil && adapter.Code(siteAdapter) == uaa.SiteCode && current.ID > 0 && !uaa.HasChapterPool(request) {
		r.reportUAAUsage(ctx, taskID, request, current, "SUCCESS", "")
	}
	if err != nil {
		var skipErr *pixiv.SkipError
		if errors.As(err, &skipErr) {
			// 适配器主动跳过（例如 Pixiv 简介命中付费引流关键词）：不算失败，也不显示成「已有文章」。
			message := skipErr.Message
			if strings.TrimSpace(message) == "" {
				message = "已跳过 " + skipErr.Reason
			}
			return r.withCheckpointLock(cpMu, func() error {
				if markErr := cp.MarkSkipped(ctx, index, ref); markErr != nil {
					return markErr
				}
				chapters.completeBook(ref)
				success := cp.State.SuccessCount
				failed := len(cp.FailedRefs())
				return r.reportProgressWithChapters(ctx, cp, taskID, "skipped", chapters.percent(),
					fmt.Sprintf("%s %d/%d", message, index+1, total), &total, &success, &failed, ref.SourceURL, chapters)
			})
		}
		if reason, ok := pauseReason(err); ok {
			_ = r.backend.PauseTask(ctx, taskID, reason, err.Error())
			return errTaskPaused
		}
		if uaa.IsFatal(err) {
			// API 模式账号/登录不可用：立即停任务，不逐条标记失败，也不回退浏览器。
			return err
		}
		if verification.IsRequiredError(err) {
			return r.withCheckpointLock(cpMu, func() error {
				if markErr := r.markVerificationRequired(ctx, cp, taskID, index, ref, err, total, chapters); markErr != nil {
					return markErr
				}
				if adapter.Code(siteAdapter) == uaa.SiteCode {
					// 不要在验证页上继续把剩余详情全部跑成失败；停下来等待人工处理后再重试。
					return fmt.Errorf("需要人工完成 UAA 登录/Cloudflare 验证，任务已停止；处理后从失败点重试: %w", err)
				}
				return nil
			})
		}
		if verification.IsTargetClosedError(err) {
			return fmt.Errorf("浏览器页面已关闭，任务已停止；请恢复浏览器后重试: %w", err)
		}
		// 网络类错误不是「这本书坏了」：直接暂停任务，等网络恢复后从当前条目继续，
		// 不要 MarkFailure 然后接着抓下一本（那会把整批列表判成失败）。
		if isNetworkError(err) {
			message := "网络中断，任务已暂停；网络恢复后自动继续：" + err.Error()
			log.Printf("crawler-worker-go network error, pause task taskId=%s err=%v", taskID, err)
			_ = r.backend.PauseTask(ctx, taskID, pauseReasonNetworkOffline, message)
			return errTaskPaused
		}
		message := "详情失败: " + err.Error()
		return r.withCheckpointLock(cpMu, func() error {
			if markErr := cp.MarkFailure(ctx, index, ref, message); markErr != nil {
				return markErr
			}
			success := cp.State.SuccessCount
			failed := len(cp.FailedRefs())
			_ = r.reportProgressWithChapters(ctx, cp, taskID, "retrying", chapters.percent(), message, &total, &success, &failed, ref.SourceURL, chapters)
			return nil
		})
	}
	if keys := skipStateOf(request).Keys(); len(keys) > 0 {
		filtered := articles[:0]
		for _, article := range articles {
			if len(article.Chapters) == 0 || !chapterSkipAllowed(article) {
				// 增量保存型适配器（UAA）由 _save_chapter 回调逐章跳过；
				// 系列目录完整时整本保留，按章合并交给后端（§B3.10 ③）。
				filtered = append(filtered, article)
				continue
			}
			kept := article.Chapters[:0]
			skipped := 0
			for _, chapter := range article.Chapters {
				if skippedChapter(request, chapter.Title, chapter.ChapterNo, chapter.ContentHash) {
					skipped++
					continue
				}
				kept = append(kept, chapter)
			}
			article.Chapters = kept
			if skipped > 0 {
				if article.Metadata == nil {
					article.Metadata = map[string]any{}
				}
				article.Metadata["crossSiteSkippedChapters"] = skipped
				log.Printf("crawler-worker-go cross-site skippedChapters=%d site=%s sourceId=%s", skipped, ref.SiteCode, ref.SourceID)
			}
			if len(article.Chapters) > 0 {
				filtered = append(filtered, article)
			}
		}
		articles = filtered
	}
	if len(articles) == 0 {
		return r.withCheckpointLock(cpMu, func() error {
			if err := cp.MarkSkipped(ctx, index, ref); err != nil {
				return err
			}
			chapters.completeBook(ref)
			success := cp.State.SuccessCount
			failed := len(cp.FailedRefs())
			return r.reportProgressWithChapters(ctx, cp, taskID, "skipped", chapters.percent(), fmt.Sprintf("已跳过已有文章 %d/%d", index+1, total), &total, &success, &failed, ref.SourceURL, chapters)
		})
	}
	for _, article := range articles {
		if err := verification.RejectVerificationArticle(article); err != nil {
			return r.withCheckpointLock(cpMu, func() error {
				return r.markVerificationRequired(ctx, cp, taskID, index, ref, err, total, chapters)
			})
		}
	}
	savedCount := 0
	// 逐章落库：非 UAA 适配器的 ParseDetail 会一次返回整本，这里不再整本一次保存，而是
	// 和 UAA 的 `_save_chapter` 走同一条写入路径（SaveArticleChapter，一章一个事务）：
	//   - 中途失败不会把这一本已抓到的章节一起丢掉；
	//   - 每章写入后立刻发一条「抓取并入库第 N 章」日志，任务详情里能看到逐章推进；
	//   - 整本存完再调 finalize 跑一次保存后排重合并（dedupe.mergeAfterSave）与阅读器事件。
	for _, item := range articles {
		article := item
		r.applyCrossSiteOption(request, &article)
		// 先裁掉重复的文章级正文，再做章节收缩保护：guardSeriesChapterShrink 可能把
		// chapters 置空（只更新元信息），裁完再置空才不会把 20MB 的合并正文发出去。
		article = trimRedundantArticleContent(article)
		article = r.guardSeriesChapterShrink(ctx, article)

		// 统一的保存失败处理：网络类暂停任务，后端明确拒绝则只把当前条目记失败。
		handleSaveError := func(err error, scope string) error {
			if verification.IsTargetClosedError(err) {
				return fmt.Errorf("浏览器页面已关闭，任务已停止；请恢复浏览器后重试: %w", err)
			}
			if isNetworkError(err) {
				_ = r.backend.PauseTask(ctx, taskID, pauseReasonNetworkOffline,
					"保存入库时网络中断，任务已暂停；网络恢复后自动继续："+err.Error())
				return errTaskPaused
			}
			if !isPerArticleSaveError(err) {
				return err
			}
			// 后端已经明确拒绝这一条（例如请求体过大、字段超长）：
			// 只把当前条目记为失败，避免一条坏数据把整个任务拖死。
			message := scope + "保存失败: " + err.Error()
			log.Printf("crawler-worker-go save %s failed site=%s sourceId=%s title=%s: %v",
				scope, article.SiteCode, article.SourceID, article.Title, err)
			return r.withCheckpointLock(cpMu, func() error {
				if markErr := cp.MarkFailure(ctx, index, ref, message); markErr != nil {
					return markErr
				}
				success := cp.State.SuccessCount
				failed := len(cp.FailedRefs())
				_ = r.reportProgressWithChapters(ctx, cp, taskID, "retrying", chapters.percent(), message, &total, &success, &failed, ref.SourceURL, chapters)
				return nil
			})
		}

		// 没有逐章正文（UAA 已在适配器内逐章落库 / 只有整本正文）：仍走整本保存。
		// 章节缺 sourceId 时也退回整本保存：逐章 upsert 靠 (articleId, sourceId) 定位，
		// 没有 sourceId 会每章新插一行，重跑就重复。
		if min := minChapterWords(request); min > 0 && len(article.Chapters) > 0 {
			processed := saveProgress.sources()
			kept := make([]model.Chapter, 0, len(article.Chapters))
			for i, ch := range article.Chapters {
				if words := chapterBodyWords(ch); ch.ContentType != "comic" && words > 0 && words < min {
					if !processed[chapterKeyOf(ch)] {
						_ = r.backend.Logs(ctx, taskID, tooShortChapterLogEntry(ch.ChapterNo, chapterLogTitle(ch), words, min, i+1, len(article.Chapters)))
					}
					continue
				}
				kept = append(kept, ch)
			}
			if len(kept) == 0 {
				continue
			}
			article.Chapters = kept
		}
		if len(article.Chapters) == 0 && saveProgress.onlyShort() {
			continue
		}
		missingChapterID := false
		for _, chapter := range article.Chapters {
			if strings.TrimSpace(chapter.SourceID) == "" {
				missingChapterID = true
				break
			}
		}
		if len(article.Chapters) == 0 && saveProgress.count() > 0 {
			// 适配器已「抓一章、存一章」（pixiv），交回的只是不含章节的文章头：
			// 文章头随每章保存时已经入库，逐章日志也已在落库时写过。这里不再整本保存一遍
			// （会把首章时的快照覆盖回去），只跑 finalize 收尾。
			r.finalizeSavedArticle(ctx, taskID, article.SiteCode, article.SourceID, r.skipCrossSiteDuplicate(request))
			savedCount++
			continue
		}
		if len(article.Chapters) == 0 || missingChapterID {
			adapterSaved := saveProgress.count()
			// 本次没有任何章节入库（全部因额度/478/已存在被跳过）且这本书库里已经有了：
			// 不要发 SaveArticle。
			//
			// 原因：后端 `saveArticleFields` 无条件写 `last_crawled_at = now()`，小说库默认按
			// `last_crawled_at DESC` 排序。空跑一次保存会把这本书顶到列表最前面，看起来像
			// 「刚更新」，而实际一章都没新增（2026-12-02 实测：63 次刷新里 34 次章节没变，
			// 《斗罗之绝世牛牛》章节停在 10-25，last_crawled_at 却被刷到 12-02）。
			//
			// 只处理「已存在」的书：新书仍必须保存，否则目录/元信息根本不会入库。
			if r.shouldSkipEmptyArticleSave(ctx, article, len(article.Chapters), adapterSaved) {
				log.Printf("crawler-worker-go skip empty article save site=%s sourceId=%s title=%q (no new chapters, article exists)",
					article.SiteCode, article.SourceID, article.Title)
				if err := r.backend.Logs(ctx, taskID, []map[string]string{{
					"level":      "INFO",
					"phase":      "saving",
					"message":    fmt.Sprintf("《%s》没有新增章节，跳过保存", article.Title),
					"currentUrl": article.SourceURL,
				}}); err != nil && ctx.Err() == nil {
					log.Printf("crawler-worker-go log skipped empty save failed taskId=%s: %v", taskID, err)
				}
				savedCount++
				continue
			}
			if err := r.backend.SaveArticle(ctx, article); err != nil {
				if handled := handleSaveError(err, "文章"); handled != nil {
					return handled
				}
				return nil
			}
			if adapterSaved > 0 {
				// 适配器已按章落库，这里只是补文章头：
				// 不能跳过 finalize，否则系列合并与阅读器事件都不会发生。
				r.finalizeSavedArticle(ctx, taskID, article.SiteCode, article.SourceID, r.skipCrossSiteDuplicate(request))
			}
			savedCount++
			continue
		}

		header := article
		header.Chapters = nil
		// 逐章保存时每章都要带一次 article 头；文章级正文只是预览，压到 2KB 再发，
		// 避免几百章的书把同一段 16KB 预览重复上传几百次。
		header.ContentText = truncateUTF8Bytes(header.ContentText, 2048)
		header.ContentMarkdown = truncateUTF8Bytes(header.ContentMarkdown, 2048)
		header.ContentHTML = ""
		totalChapters := len(article.Chapters)
		// 适配器已在解析过程中按章落库：这些章不再重复保存，日志也已在落库时写过，
		// 这里只同步章节进度；没落库的章（适配器保存失败退出循环）由这里补存，不丢已抓到的正文。
		savedByAdapter := saveProgress.sources()
		for i, chapter := range article.Chapters {
			// 每 20 章对一次任务状态，取消/暂停能及时生效，又不至于每章一次请求
			if i%20 == 0 {
				if err := ensureTaskActive(ctx, r.backend, taskID); err != nil {
					return err
				}
			}
		title := chapterLogTitle(chapter)
			if savedByAdapter[chapterKeyOf(chapter)] {
				// 这一章在适配器里已经写入成功（日志已写）：只同步章节进度。
				r.advanceChapterProgress(ctx, taskID, ref, article.Title, chapters, chapter, title, i+1, totalChapters, total)
				continue
			}
			created, err := r.backend.SaveArticleChapter(ctx, header, chapter)
			if err != nil {
				if handled := handleSaveError(err, fmt.Sprintf("第 %d 章", chapter.ChapterNo)); handled != nil {
					return handled
				}
				// 本章被后端明确拒绝：这一本停在当前位置，已写入的章节保留
				return nil
			}
			if created {
				insertedCounterOf(request).inc()
			}
			r.reportSavedChapter(ctx, taskID, ref, article.Title, chapters, chapter, title, i+1, totalChapters, total)
		}
		// 整本落库完成：跑一次保存后排重合并（同 bookKey 的主记录择优合并）+ 阅读器事件
		r.finalizeSavedArticle(ctx, taskID, article.SiteCode, article.SourceID, r.skipCrossSiteDuplicate(request))
		savedCount++
	}
	// 已落库的章节保留，但缺章的书不能写入 SuccessIDs 或推进 NextIndex。
	// 恢复后重新读取目录，由 ReadyChapters 排除已有正文的章节。
	if message := uaa.TakeMemberQuotaPause(request); message != "" {
		pauseMessage := "UAA 会员额度已用尽：" + message + "；已保存现有章节，恢复后从本书补抓缺失正文，次日 00:05 自动恢复"
		if err := r.backend.PauseTask(ctx, taskID, "DAILY_QUOTA_EXHAUSTED", pauseMessage); err != nil {
			return err
		}
		return errTaskPaused
	}
	if err := r.withCheckpointLock(cpMu, func() error {
		if err := cp.MarkSuccess(ctx, index, ref, savedCount); err != nil {
			return err
		}
		chapters.completeBook(ref)
		success := cp.State.SuccessCount
		failed := len(cp.FailedRefs())
		return r.reportProgressWithChapters(ctx, cp, taskID, "saving", chapters.percent(), fmt.Sprintf("已保存 %d/%d", success, total), &total, &success, &failed, ref.SourceURL, chapters)
	}); err != nil {
		return err
	}
	if adapter.Code(siteAdapter) != uaa.SiteCode {
		sleep(ctx, r.cfg.RequestDelay)
	}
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

// finalizeSavedArticle 跑一次保存后排重合并 + 阅读器事件。收尾失败不影响已落库的章节，只记日志。
func (r *Runner) finalizeSavedArticle(ctx context.Context, taskID, siteCode, sourceID string, dedupe bool) {
	if err := r.backend.FinalizeArticle(ctx, siteCode, sourceID, dedupe); err != nil {
		log.Printf("crawler-worker-go finalize article failed taskId=%s site=%s sourceId=%s: %v",
			taskID, siteCode, sourceID, err)
	}
}

// chapterLogTitle 返回日志里显示的章节名；适配器落库的章节可能没有标题。
func chapterLogTitle(chapter model.Chapter) string {
	if title := strings.TrimSpace(chapter.Title); title != "" {
		return title
	}
	return "未命名章节"
}

// chapterTotal 读取适配器写入的本书总章数（_chapter_total），没有时返回 0。
func chapterTotal(request map[string]any) int {
	total, _ := request["_chapter_total"].(int)
	return max(0, total)
}

// reportSavedChapter 在 pipeline 自己写入一章成功后补一条「抓取并入库第 N 章」日志，并上报章节进度。
// 适配器边抓边存（_save_chapter）的日志在落库回调里写（RunCrawlTask），不走这里。
func (r *Runner) reportSavedChapter(ctx context.Context, taskID string, ref model.DetailRef, bookTitle string,
	chapters *chapterProgress, chapter model.Chapter, title string, done, totalChapters, totalRefs int) {
	_ = r.backend.Logs(ctx, taskID, chapterSaveLogEntry(chapter, title, done, totalChapters))
	r.advanceChapterProgress(ctx, taskID, ref, bookTitle, chapters, chapter, title, done, totalChapters, totalRefs)
}

// advanceChapterProgress 只推进章节进度（不写日志）：适配器已自行落库的章走这里。
func (r *Runner) advanceChapterProgress(ctx context.Context, taskID string, ref model.DetailRef, bookTitle string,
	chapters *chapterProgress, chapter model.Chapter, title string, done, totalChapters, totalRefs int) {
	if chapters == nil {
		return
	}
	if !chapters.update(ref, bookTitle, totalChapters, done, chapter.ChapterNo, title) {
		return
	}
	if done%10 != 0 && done != totalChapters {
		return
	}
	snapshot := chapters.snapshot()
	if err := r.reportChapterProgress(ctx, taskID, chapters.percent(), chapterMessage(snapshot), totalRefs, ref.SourceURL, snapshot); err != nil && ctx.Err() == nil {
		log.Printf("crawler-worker-go failed to report chapter progress taskId=%s: %v", taskID, err)
	}
}

// chapterSaveProgress 记录「适配器在本次 ParseDetail 里已经按章落库」的章节。
// 整本返回型适配器（pixiv）边抓边存，pipeline 拿到整本后只补存没落库的章，避免重复写入。
type chapterSaveProgress struct {
	short int
	mu    sync.Mutex
	keys  map[string]bool // true 已保存，false 仅因字数不足处理过
}

func (p *chapterSaveProgress) onlyShort() bool {
	p.mu.Lock()
	defer p.mu.Unlock()
	return p.short > 0 && p.short == len(p.keys)
}

func newChapterSaveProgress() *chapterSaveProgress {
	return &chapterSaveProgress{keys: map[string]bool{}}
}

// insertedCounter 统计本次任务「真正新插入」的章数（需求 #5）。
// 与 savedChapterCount（处理量，含 upsert 更新）区分：只有后端返回 created=true 才 +1。
type insertedCounter struct {
	mu sync.Mutex
	n  int
}

func (c *insertedCounter) inc() {
	if c == nil {
		return
	}
	c.mu.Lock()
	c.n++
	c.mu.Unlock()
}

func (c *insertedCounter) value() int {
	if c == nil {
		return 0
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.n
}

func insertedCounterOf(request map[string]any) *insertedCounter {
	if counter, ok := request["_inserted_count"].(*insertedCounter); ok && counter != nil {
		return counter
	}
	counter := &insertedCounter{}
	request["_inserted_count"] = counter
	return counter
}

func chapterSaveProgressOf(request map[string]any) *chapterSaveProgress {
	if progress, ok := request["_chapter_save_progress"].(*chapterSaveProgress); ok && progress != nil {
		return progress
	}
	progress := newChapterSaveProgress()
	request["_chapter_save_progress"] = progress
	return progress
}

func (p *chapterSaveProgress) reset() {
	if p == nil {
		return
	}
	p.mu.Lock()
	defer p.mu.Unlock()
	p.keys = map[string]bool{}
	p.short = 0
}

func (p *chapterSaveProgress) mark(chapter model.Chapter) {
	if p == nil {
		return
	}
	key := chapterKeyOf(chapter)
	if key == "" {
		return
	}
	p.mu.Lock()
	defer p.mu.Unlock()
	if saved, exists := p.keys[key]; exists && !saved {
		p.short--
	}
	p.keys[key] = true
}

func (p *chapterSaveProgress) markShort(chapter model.Chapter) {
	key := chapterKeyOf(chapter)
	p.mu.Lock()
	defer p.mu.Unlock()
	if _, exists := p.keys[key]; !exists {
		p.keys[key] = false
		p.short++
	}
}

// count 返回本次解析里适配器已落库的章节数。
func (p *chapterSaveProgress) count() int {
	if p == nil {
		return 0
	}
	p.mu.Lock()
	defer p.mu.Unlock()
	return len(p.keys) - p.short
}

// sources 返回已处理章节的 key 副本（章号/正文哈希组合，见 chapterKeyOf）。
func (p *chapterSaveProgress) sources() map[string]bool {
	if p == nil {
		return nil
	}
	p.mu.Lock()
	defer p.mu.Unlock()
	if len(p.keys) == 0 {
		return nil
	}
	result := make(map[string]bool, len(p.keys))
	for key := range p.keys {
		result[key] = true
	}
	return result
}

// chapterKeyOf 用「sourceId > 章号 + 正文哈希」标识一章：适配器保存时与 pipeline 补存时
// 构造的章节可能只有字段子集，但 sourceId / 章号 / 正文哈希三者必有其一。
func chapterKeyOf(chapter model.Chapter) string {
	if id := strings.TrimSpace(chapter.SourceID); id != "" {
		return "id:" + id
	}
	if chapter.ContentHash != "" {
		return "hash:" + chapter.ContentHash
	}
	if chapter.ChapterNo > 0 {
		return "no:" + strconv.Itoa(chapter.ChapterNo)
	}
	return ""
}

// chapterQuotaHooks 是逐章每日额度钩子：只有设置了额度（DailyChapterLimit>0）的账户才生效，
// 未设置额度的账户 reserve/release 都是空操作，完全走旧逻辑。
// 需求 3.2：额度只在「取正文」时校验——列表、目录、账户状态、改密都不经过这里。
type chapterQuotaHooks struct {
	reserve func(context.Context) error
	release func(context.Context)
}

// installUAAAccountPools 把后端返回的账号池装进 request：
//   - _uaa_free_accounts / _uaa_member_accounts：按会员状态分好的两个池（含额度与验证码标记）；
//   - _uaa_accounts：会员优先的合并顺序，供「某号失败就换下一个」的兜底轮换使用；
//   - _uaa_api_login/password/_uaa_account：首个默认账号（会员优先），适配器在拿到目标章节属性后按章节重新选号。
//
// 返回 false 表示两个池都空（无号可用），由调用方以明确错误终止任务。
func (r *Runner) installUAAAccountPools(request map[string]any, pool model.AccountPool) bool {
	freeAccounts := pickUsableAccounts(pool.FreeAccounts)
	memberAccounts := pickUsableAccounts(pool.MemberAccounts)
	if len(freeAccounts) == 0 && len(memberAccounts) == 0 {
		return false
	}
	// 会员优先：会员账户能读全部章节，作为默认与兜底轮换的首选。
	ordered := append(append([]model.AccountItem{}, memberAccounts...), freeAccounts...)
	request["_uaa_free_accounts"] = freeAccounts
	request["_uaa_member_accounts"] = memberAccounts
	request["_uaa_accounts"] = ordered
	request["_uaa_account"] = ordered[0]
	request["_uaa_account_id"] = ordered[0].ID
	request["_uaa_account_label"] = ordered[0].Label
	request["_uaa_api_login"] = ordered[0].LoginName
	request["_uaa_api_password"] = ordered[0].Password
	log.Printf("crawler-worker-go uaa account pools ready free=%d member=%d default=%s",
		len(freeAccounts), len(memberAccounts), ordered[0].Label)
	return true
}

// pickUsableAccounts 过滤掉「撞过 478 且未人工提交验证码」的账户：
// 需求 3.1 注明确这种状态无法自动恢复，必须由人在账户池里提交一次图形验证码。
func pickUsableAccounts(accounts []model.AccountItem) []model.AccountItem {
	usable := make([]model.AccountItem, 0, len(accounts))
	for _, account := range accounts {
		if account.CaptchaRequired {
			log.Printf("crawler-worker-go skip uaa account pending captcha account=%s", account.Label)
			continue
		}
		usable = append(usable, account)
	}
	return usable
}

// accountsOf 取出请求里两套账户池的合并视图。
func accountsOf(request map[string]any) []model.AccountItem {
	accounts, _ := request["_uaa_accounts"].([]model.AccountItem)
	return accounts
}

// freeAccountsOf / memberAccountsOf 取分池后的账户列表。
func freeAccountsOf(request map[string]any) []model.AccountItem {
	accounts, _ := request["_uaa_free_accounts"].([]model.AccountItem)
	return accounts
}

func memberAccountsOf(request map[string]any) []model.AccountItem {
	accounts, _ := request["_uaa_member_accounts"].([]model.AccountItem)
	return accounts
}

// hasMemberAccounts 判断任务是否还有会员账户（没有就只能采免费章节）。
func hasMemberAccounts(request map[string]any) bool {
	return len(memberAccountsOf(request)) > 0
}

func (r *Runner) installUAAChapterQuotaHooks(request map[string]any, taskID string) {
	hooks := r.chapterQuotaHooks(request, taskID)
	request["_reserve_chapter"] = hooks.reserve
	request["_release_chapter"] = hooks.release
}

func (r *Runner) quotaAttempt(taskID string) func(model.AccountItem) (func(context.Context) error, func(context.Context)) {
	return func(account model.AccountItem) (func(context.Context) error, func(context.Context)) {
		hooks := r.chapterQuotaHooks(map[string]any{"_uaa_account": account}, taskID)
		id := rand.Text()
		return func(ctx context.Context) error { return hooks.reserve(backend.WithAttempt(ctx, id)) },
			func(ctx context.Context) { hooks.release(backend.WithAttempt(ctx, id)) }
	}
}

func (r *Runner) chapterQuotaHooks(request map[string]any, taskID string) chapterQuotaHooks {
	current := func() *model.AccountItem {
		account, ok := request["_uaa_account"].(model.AccountItem)
		if !ok || account.ID <= 0 || account.DailyChapterLimit <= 0 {
			return nil
		}
		return &account
	}
	taskValue, _ := strconv.ParseInt(taskID, 10, 64)
	return chapterQuotaHooks{
		reserve: func(ctx context.Context) error {
			account := current()
			if account == nil {
				return nil
			}
			var lastErr error
			for attempt := 0; attempt < 3; attempt++ {
				if attempt > 0 {
					select {
					case <-ctx.Done():
						return ctx.Err()
					case <-time.After(time.Duration(attempt) * 300 * time.Millisecond):
					}
				}
				reservation, err := r.backend.ReserveChapterQuota(ctx, account.ID, taskValue)
				if err == nil {
					if !reservation.Allowed {
						return uaa.ErrDailyQuotaExhausted
					}
					return nil
				}
				lastErr = err
			}
			// 额度校验不可用时不放行：宁可暂停，也不静默超发
			return fmt.Errorf("%w: %v", uaa.ErrDailyQuotaCheckFailed, lastErr)
		},
		release: func(ctx context.Context) {
			account := current()
			if account == nil {
				return
			}
			if err := r.backend.ReleaseChapterQuota(ctx, account.ID); err != nil {
				log.Printf("crawler-worker-go release uaa quota failed account=%d err=%v", account.ID, err)
			}
		},
	}
}

// disableAccountForTask 把一个账号从本次任务的候选池里彻底移除（会员池 + 免费池 + 合并列表）。
//
// 用于 478：撞到验证码的账号在下一次人工处理前都不该再被调度，
// 但它只是「这一个账号」不可用，其他账号必须继续工作。
func disableAccountForTask(request map[string]any, account model.AccountItem) {
	if account.ID <= 0 {
		return
	}
	for _, key := range []string{"_uaa_member_accounts", "_uaa_free_accounts", "_uaa_accounts"} {
		accounts, ok := request[key].([]model.AccountItem)
		if !ok {
			continue
		}
		kept := make([]model.AccountItem, 0, len(accounts))
		for _, item := range accounts {
			if item.ID == account.ID {
				continue
			}
			kept = append(kept, item)
		}
		request[key] = kept
	}
	log.Printf("crawler-worker-go account disabled for task site=%s account=%s reason=478",
		request["_site_code"], account.Label)
}

func (r *Runner) pauseUAAQuota(ctx context.Context, taskID string) error {
	if err := r.backend.PauseTask(ctx, taskID, "DAILY_QUOTA_EXHAUSTED", "UAA 可用账户今日额度已用尽，等待额度恢复"); err != nil {
		return err
	}
	return errTaskPaused
}

// poolKindOf 只用于日志：标明换过去的账号属于哪个池。
func poolKindOf(account model.AccountItem) string {
	if account.Member {
		return "member"
	}
	return "free"
}

// dailyQuotaPauseMessage 只在「本次所有账号都真的试过并且都额度用尽」时才会给出准确文案。
// 之前无条件写「所有 UAA 账号今日章节额度已用尽」会误导：实际可能只试了会员池。
func dailyQuotaPauseMessage(request map[string]any, tried map[int64]bool) string {
	total := len(memberAccountsOf(request)) + len(freeAccountsOf(request))
	untriedFree := 0
	for _, account := range freeAccountsOf(request) {
		// 只有「没试过 + 不是待验证码 + 今天还有额度」的免费号才算「还能试」：
		// 额度已用尽的号列出来只会误导排查（2026-12-09）。
		if !tried[account.ID] && !account.CaptchaRequired && uaa.AccountHasQuota(account) {
			untriedFree++
		}
	}
	if untriedFree > 0 {
		// 理论上不该出现（ChooseTaskAccount 会挑到它），留作防御：不要谎报「全部用尽」。
		return "UAA 账号额度不足，任务已暂停：仍有 " + strconv.Itoa(untriedFree) +
			" 个免费账户可用但未能取到正文，请查看账户状态后手动恢复"
	}
	return "UAA 全部 " + strconv.Itoa(total) + " 个账户的今日章节额度已用尽，任务已暂停；次日 00:05 自动恢复"
}

// applyUAAAccount 把选中的账号写进 request（适配器下次请求就用它登录）。
// 注意：本次 ParseDetail 内部已构造好的 client 不会被这里改写；适配器在逐章选号时
// 会自己同步 client 凭据（见 uaa.switchAccount），这里是任务级的兜底轮换。
func applyUAAAccount(request map[string]any, account model.AccountItem) {
	request["_uaa_api_login"] = account.LoginName
	request["_uaa_api_password"] = account.Password
	request["_uaa_account_id"] = account.ID
	request["_uaa_account_label"] = account.Label
	request["_uaa_account"] = account
	// 账号变了必须丢掉已登录的 client（token/viewId 都跟账号绑定），下次解析会重新构造
	delete(request, "_uaa_api_client")
}

// allAccountsDailyExhausted 判断账户池为空是否是因为所有账号都达到今日额度上限。
func allAccountsDailyExhausted(pool model.AccountPool) bool {
	if len(pool.Accounts) > 0 || len(pool.Unavailable) == 0 {
		return false
	}
	for _, item := range pool.Unavailable {
		if item.Reason != "DAILY_QUOTA_EXHAUSTED" {
			return false
		}
	}
	return true
}

func (r *Runner) reportUAAUsage(ctx context.Context, taskID string, request map[string]any, account model.AccountItem, outcome, message string) {
	siteCode, _ := request["_site_code"].(string)
	domain, _ := request["_uaa_api_base"].(string)
	taskValue, _ := strconv.ParseInt(taskID, 10, 64)
	if outcome == "VERIFICATION_REQUIRED" {
		var cancel context.CancelFunc
		ctx, cancel = context.WithTimeout(context.WithoutCancel(ctx), 5*time.Second)
		defer cancel()
		message = "UAA 478 需要手动完成图形验证，已停止调度"
	}
	if err := r.backend.ReportUsage(ctx, backend.UsageReport{
		SiteCode:  siteCode,
		TaskID:    taskValue,
		AccountID: account.ID,
		DomainURL: domain,
		Outcome:   outcome,
		Message:   message,
	}); err != nil {
		log.Printf("uaa usage report failed account=%d outcome=%s err=%v", account.ID, outcome, err)
	}
}

func stringValue(value any) string {
	text, _ := value.(string)
	return strings.TrimSpace(text)
}

func firstNonEmptyString(values ...string) string {
	for _, value := range values {
		if strings.TrimSpace(value) != "" {
			return strings.TrimSpace(value)
		}
	}
	return ""
}

func pauseReason(err error) (string, bool) {
	switch {
	case errors.Is(err, pixiv.ErrLoginRequired):
		return "LOGIN_REQUIRED", true
	case errors.Is(err, pixiv.ErrR18Disabled):
		return "R18_DISABLED", true
	case errors.Is(err, pixiv.ErrChallenge):
		return "CHALLENGE", true
	default:
		return "", false
	}
}

// applyEffectiveProxy 把后端下发的有效代理写进 request。
// 这是唯一的代理注入入口：既不看站点 options.proxy，也不看 CloakBrowser Profile 或环境变量。
func applyEffectiveProxy(request map[string]any, cfg backend.RuntimeConfig) {
	if cfg.Proxy != nil && strings.TrimSpace(cfg.Proxy.Server) != "" {
		request["_http_proxy"] = cfg.Proxy.Server
		request["_uaa_proxy"] = cfg.Proxy.Server
		source := strings.TrimSpace(cfg.ProxySource)
		if source == "" {
			source = "UNKNOWN"
		}
		request["_effective_proxy_source"] = source
		delete(request, "_proxy_direct")
		return
	}
	// NONE，或 SITE_DEFAULT 下页面没有配置任何代理：一律直连。
	delete(request, "_http_proxy")
	delete(request, "_uaa_proxy")
	request["_proxy_direct"] = true
	request["_effective_proxy_source"] = "DIRECT"
}

// proxySummary 只返回 host:port 摘要，日志/进度里绝不出现代理密码。
func proxySummary(proxy *backend.ProxyConfig) string {
	if proxy == nil {
		return ""
	}
	if strings.TrimSpace(proxy.Summary) != "" {
		return strings.TrimSpace(proxy.Summary)
	}
	return httpx.ProxyLabel(map[string]any{"_http_proxy": proxy.Server})
}

// crossSiteSkipKeys 生成跨站跳章键：正文 hash + 有实际内容的章节标题。
// no:N 只用于日志统计，不能单独作为跳过条件（§B3.10 ②）。
func crossSiteSkipKeys(duplicate model.CrossSiteDuplicate) map[string]bool {
	keys := map[string]bool{}
	for _, match := range duplicate.Matches {
		for _, chapter := range match.Chapters {
			if key := chapterTitleKey(chapter.Title); key != "" {
				keys["title:"+key] = true
			}
			if chapter.ChapterNo > 0 {
				keys[chapterNoKey(chapter.ChapterNo)] = true
			}
			if chapter.ContentHash != "" {
				keys["hash:"+chapter.ContentHash] = true
			}
		}
	}
	return keys
}

// skippedChapter 只按「正文 hash 命中」或「有实际内容的归一化标题命中」跳过；
// 单纯章号相同不算重复 —— 否则 Pixiv 系列按 contentOrder 编号的前几章会被别的书的 no:1..5 丢掉（R8）。
func skippedChapter(request map[string]any, title string, chapterNo int, contentHash string) bool {
	if request["_skip_state"] == nil {
		// 没有注入跳章状态（单测/非常规调用）时不做跨站跳章判断，避免空指针。
		return false
	}
	keys := skipStateOf(request).Keys()
	if len(keys) == 0 {
		return false
	}
	if contentHash != "" && keys["hash:"+contentHash] {
		return true
	}
	key := chapterTitleKey(title)
	if key == "" {
		return false
	}
	return keys["title:"+key]
}

// chapterSkipAllowed 判断本次详情结果是否还做逐章过滤。
// 系列目录完整（tocComplete=true）时是整本覆盖，不再按章丢弃；排重交给书级判定与按章合并。
func chapterSkipAllowed(article model.Article) bool {
	if article.Metadata == nil {
		return true
	}
	if _, incomplete := article.Metadata["tocIncomplete"]; incomplete {
		return true
	}
	if _, completeSeries := article.Metadata["seriesChapterCount"]; completeSeries {
		return false
	}
	return true
}

func normalizeChapterTitle(title string) string {
	replacer := strings.NewReplacer(" ", "", "\t", "", "\u3000", "", "\n", "", "\r", "", "：", "", ":", "", "，", "", ",", "", "。", "", ".", "", "（", "", "）", "", "(", "", ")", "", "【", "", "】", "", "[", "", "]", "")
	return strings.ToLower(strings.TrimSpace(replacer.Replace(title)))
}

func cookieHeaderFromBundle(bundle browser.SessionBundle) string {
	parts := make([]string, 0, len(bundle.Payload.Cookies))
	for _, cookie := range bundle.Payload.Cookies {
		if cookie.Name == "" {
			continue
		}
		parts = append(parts, cookie.Name+"="+cookie.Value)
	}
	return strings.Join(parts, "; ")
}

func maxDurationValue(a, b time.Duration) time.Duration {
	if a > b {
		return a
	}
	return b
}

// browserPage 在 UAA API 模式下没有浏览器时返回 nil；API 解析路径不会用到 page。
func browserPage(remote *browser.RemoteBrowser) playwright.Page {
	if remote == nil {
		return nil
	}
	return remote.Page
}

func (r *Runner) markVerificationRequired(ctx context.Context, cp *checkpoint.TaskCheckpoint, taskID string, index int, ref model.DetailRef, err error, total int, chapters *chapterProgress) error {
	if markErr := cp.MarkFailure(ctx, index, ref, err.Error()); markErr != nil {
		return markErr
	}
	success := cp.State.SuccessCount
	failed := len(cp.FailedRefs())
	return r.reportProgressWithChapters(ctx, cp, taskID, "verification_required", chapters.percent(), err.Error(), &total, &success, &failed, ref.SourceURL, chapters)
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
	return task.Status == "SUCCESS" || task.Status == "FAILED" || task.Status == "CANCELLED" || task.Status == "PAUSED"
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
	return r.reportProgressWithChapters(ctx, cp, taskID, phase, percent, message, totalCount, successCount, failedCount, currentURL, nil)
}

func (r *Runner) reportProgressWithChapters(ctx context.Context, cp *checkpoint.TaskCheckpoint, taskID, phase string, percent int, message string, totalCount, successCount, failedCount *int, currentURL string, chapters *chapterProgress) error {
	if err := cp.SaveProgress(ctx, phase, percent, message, totalCount, successCount, failedCount, currentURL); err != nil {
		return err
	}
	payload := backend.Progress{
		Phase:           phase,
		ProgressPercent: percent,
		Message:         message,
		TotalCount:      totalCount,
		SuccessCount:    successCount,
		FailedCount:     failedCount,
		CurrentURL:      currentURL,
	}
	if chapters != nil {
		applyChapterProgress(&payload, chapters.snapshot())
	}
	return r.backend.Progress(ctx, taskID, payload)
}

func (r *Runner) reportChapterProgress(ctx context.Context, taskID string, percent int, message string, total int, currentURL string, snapshot chapterSnapshot) error {
	if ctx.Err() != nil {
		return nil
	}
	payload := backend.Progress{
		Phase:           "fetching_chapter",
		ProgressPercent: percent,
		Message:         message,
		TotalCount:      &total,
		CurrentURL:      currentURL,
	}
	applyChapterProgress(&payload, snapshot)
	return r.backend.Progress(ctx, taskID, payload)
}

func applyChapterProgress(payload *backend.Progress, snapshot chapterSnapshot) {
	if !snapshot.HasBook {
		return
	}
	chapterNo := snapshot.ChapterNo
	chapterTotal := snapshot.Total
	chapterSaved := snapshot.Done
	savedTotal := snapshot.SavedTotal
	payload.CurrentArticleTitle = snapshot.Title
	payload.CurrentArticleChapterNo = &chapterNo
	payload.CurrentArticleChapterTitle = snapshot.ChapterTitle
	payload.CurrentArticleChapterTotal = &chapterTotal
	payload.CurrentArticleChapterSaved = &chapterSaved
	payload.SavedChapterCount = &savedTotal
	insertedTotal := snapshot.InsertedTotal
	payload.InsertedChapterCount = &insertedTotal
	if snapshot.RatePerMinute > 0 {
		etaSeconds := snapshot.EtaSeconds
		ratePerMinute := snapshot.RatePerMinute
		payload.EstimatedRemainingSeconds = &etaSeconds
		payload.ChapterRatePerMinute = &ratePerMinute
	}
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

// maxArticleLevelContentBytes 限制「文章级正文」的字节数。
// 后端只把文章级正文截成 5000 字预览，真正的全文都在 chapters 里；
// 系列合并（几十上百章）时如果再把全文拼一遍，请求体会直接顶到 20MB+ 被后端拒收。
const maxArticleLevelContentBytes = 16 * 1024

// trimRedundantArticleContent 在保存前去掉章节文章里的重复正文：
// 文章级正文只保留一小段预览，HTML 直接清空（后端本来也会丢弃），
// 章节里与 text 完全相同的 markdown 也一并省掉（后端读取时会回退到 text）。
func trimRedundantArticleContent(article model.Article) model.Article {
	if len(article.Chapters) == 0 {
		return article
	}
	article.ContentText = truncateUTF8Bytes(article.ContentText, maxArticleLevelContentBytes)
	article.ContentMarkdown = truncateUTF8Bytes(article.ContentMarkdown, maxArticleLevelContentBytes)
	article.ContentHTML = ""
	for i := range article.Chapters {
		chapter := &article.Chapters[i]
		if chapter.ContentMarkdown != "" && chapter.ContentMarkdown == chapter.ContentText {
			chapter.ContentMarkdown = ""
		}
	}
	return article
}

func truncateUTF8Bytes(value string, limit int) string {
	if limit <= 0 || len(value) <= limit {
		return value
	}
	cut := limit
	for cut > 0 && !utf8.RuneStart(value[cut]) {
		cut--
	}
	return value[:cut]
}

// isPerArticleSaveError 判断保存失败是否只影响当前文章：
// 后端已返回明确响应（HTTP 200 + success:false 或 4xx），说明服务本身是活的，
// 这一条数据有问题；网络错误/5xx 仍然按致命错误处理，避免后端故障时刷出成千上万条失败。
func isPerArticleSaveError(err error) bool {
	var apiErr *backend.APIError
	if !errors.As(err, &apiErr) {
		return false
	}
	switch apiErr.StatusCode {
	case http.StatusOK, http.StatusBadRequest, http.StatusRequestEntityTooLarge, http.StatusUnprocessableEntity:
		return true
	default:
		return false
	}
}

// shouldSkipEmptyArticleSave 判断「本次 0 章入库、且文章已存在」时是否可以跳过 SaveArticle。
//
// savedChapters：本次解析里可入库的章节数（article.Chapters 的长度）；
// adapterSaved ：适配器已按章落库的章数（_save_chapter 回调计数）。
//
// 两者都为 0 才算「空跑」；任一个 > 0 说明确实有新内容，必须保存。
func (r *Runner) shouldSkipEmptyArticleSave(ctx context.Context, article model.Article, savedChapters, adapterSaved int) bool {
	if savedChapters > 0 || adapterSaved > 0 {
		return false
	}
	return r.articleAlreadyExists(ctx, article)
}

// articleAlreadyExists 判断这本书在库里是否已存在（按 siteCode + sourceId）。
//
// 用于「本次 0 章入库」时决定要不要发 SaveArticle：已存在就没必要再保存一次，
// 否则后端会无条件刷新 last_crawled_at，把没有新增章节的书顶到小说库列表最前。
//
// 查询失败一律返回 false（保守）：宁可多发一次保存，也不能把新书漏掉。
func (r *Runner) articleAlreadyExists(ctx context.Context, article model.Article) bool {
	if strings.TrimSpace(article.SourceID) == "" || strings.TrimSpace(article.SiteCode) == "" {
		return false
	}
	summary, err := r.backend.ArticleSummary(ctx, article.SiteCode, article.SourceID)
	if err != nil {
		log.Printf("crawler-worker-go article exists lookup failed site=%s sourceId=%s: %v",
			article.SiteCode, article.SourceID, err)
		return false
	}
	return summary.Exists
}

// guardSeriesChapterShrink 防止「系列帖只抓到几章就把整本覆盖掉」：
// 抓取侧按书名归并后，如果本次只拿到几章，而库里已有的同 sourceId 文章章数更多，
// 就只更新元信息、不动章节（metadata.chaptersSavedIncrementally=true）。
func (r *Runner) guardSeriesChapterShrink(ctx context.Context, article model.Article) model.Article {
	if len(article.Chapters) == 0 {
		return article
	}
	summary, err := r.backend.ArticleSummary(ctx, article.SiteCode, article.SourceID)
	if err != nil || len(summary.Chapters) <= len(article.Chapters) {
		return article
	}
	log.Printf("crawler-worker-go skip chapter overwrite site=%s sourceId=%s existing=%d incoming=%d",
		article.SiteCode, article.SourceID, len(summary.Chapters), len(article.Chapters))
	if article.Metadata == nil {
		article.Metadata = map[string]any{}
	}
	article.Metadata["chaptersSavedIncrementally"] = true
	article.Chapters = nil
	return article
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

// applyX11ClickOptions 配置 OS 级点击 helper 路径：点击节奏与写死坐标。
// helper 未启用时保持原有 10 次重试/点击后 10 秒的 CDP 行为。
func applyX11ClickOptions(options *verification.AutoOptions, cfg config.Config) {
	if options == nil || options.X11ClickURL == "" {
		return
	}
	if cfg.X11ClickMaxAttempts > 0 {
		options.MaxAttempts = cfg.X11ClickMaxAttempts
	}
	if cfg.X11ClickPostClickWait > 0 {
		options.PostClickWait = cfg.X11ClickPostClickWait
	}
	if x, y, ok := config.ParseClickPoint(cfg.X11ClickForceCSS); ok {
		options.X11ForceX = x
		options.X11ForceY = y
		options.X11ForceSet = true
		log.Printf("verification X11 forced click enabled css=(%.1f,%.1f)", x, y)
	}
}

func fetchAllListPages(request map[string]any) bool {
	options, _ := request["options"].(map[string]any)
	if optionBool(options, "fetchAllListPages", false) {
		return true
	}
	scope, _ := request["scope"].(map[string]any)
	return optionInt(scope, "maxPages", 1) <= 0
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

// pauseReasonNetworkOffline 与后端 CrawlerTaskService 的 pauseReason 约定一致：
// 后端 CrawlerNetworkResumeScheduler 只自动恢复这个原因的任务。
const pauseReasonNetworkOffline = "NETWORK_OFFLINE"

// ensureNetwork 在任务开始前问一次后端外网连通性。问不到后端时按「在线」处理，
// 不能因为监控接口自身故障就把所有任务停掉。
func (r *Runner) ensureNetwork(ctx context.Context, taskID string) error {
	online, err := r.backend.NetworkOnline(ctx)
	if err != nil {
		log.Printf("crawler-worker-go network status unavailable taskId=%s err=%v", taskID, err)
		return nil
	}
	if online {
		return nil
	}
	log.Printf("crawler-worker-go offline, pause task taskId=%s", taskID)
	_ = r.backend.PauseTask(ctx, taskID, pauseReasonNetworkOffline,
		"外网不可用，任务已暂停；网络恢复后自动继续")
	return errTaskPaused
}

// isNetworkError 判断「换个时间就能好」的网络类错误。
// 这类错误不能记成条目失败，否则任务会一路跳过所有剩余书目。
func isNetworkError(err error) bool {
	if err == nil {
		return false
	}
	if errors.Is(err, context.DeadlineExceeded) {
		return true
	}
	text := strings.ToLower(err.Error())
	for _, needle := range []string{
		"no such host",
		"server misbehaving",
		"temporary failure in name resolution",
		"connection refused",
		"connection reset by peer",
		"connection timed out",
		"network is unreachable",
		"network is down",
		"i/o timeout",
		"tls handshake timeout",
		"proxyconnect tcp",
		"dial tcp",
		"broken pipe",
		"unexpected eof",
		"client.timeout exceeded",
		"context deadline exceeded",
	} {
		if strings.Contains(text, needle) {
			return true
		}
	}
	return false
}

// skipSourceIDs 读取**存量任务**里遗留的 options.skipSourceIds。
//
// 2026-12-13 起采集作品的黑/白名单统一在「设置 → 采集黑白名单」全局维护
// （后端 file_filter_list，scope=CRAWL），任务弹窗不再提供该字段，新任务也不会再写入。
// 这里只做向后兼容：升级前创建的任务里可能还留着旧值，继续按黑名单生效，
// 直到用户把它们挪进全局名单为止。
func skipSourceIDs(request map[string]any) map[string]bool {
	if request == nil {
		return nil
	}
	var raw any
	if options, ok := request["options"].(map[string]any); ok && options != nil {
		raw = options["skipSourceIds"]
	}
	if raw == nil {
		raw = request["skipSourceIds"]
	}
	if raw == nil {
		return nil
	}
	ids := map[string]bool{}
	add := func(value string) {
		value = strings.TrimSpace(value)
		if value != "" {
			ids[value] = true
		}
	}
	switch typed := raw.(type) {
	case []any:
		for _, item := range typed {
			add(fmt.Sprint(item))
		}
	case []string:
		for _, item := range typed {
			add(item)
		}
	case string:
		for _, item := range strings.FieldsFunc(typed, func(r rune) bool {
			return r == ',' || r == ';' || r == '\n' || r == ' ' || r == '\u3000'
		}) {
			add(item)
		}
	}
	if len(ids) == 0 {
		return nil
	}
	return ids
}

// 采集名单匹配维度。
const (
	filterMatchID    = "ID"
	filterMatchTitle = "TITLE"
)

// workFilter 由「采集全局黑白名单」和「存量任务的 options.skipSourceIds」合并而成。
//
// 语义（2026-12-13 与用户确认）：
//   - 黑名单命中 → 不采集（存量任务的 skipSourceIds 视作黑名单，保持旧行为）；
//   - 白名单命中 → 强制采集，覆盖黑名单与其它跳过规则；
//   - 白名单只做「豁免」，不会把采集范围收窄成只采白名单。
type workFilter struct {
	blackIDs     map[string]bool
	blackTitles  []string
	whiteIDs     map[string]bool
	whiteTitles  []string
	hasBlacklist bool
}

// hasAny 表示是否需要过滤（只有白名单时也要跑：白名单条目要能被日志记录为豁免）。
func (f workFilter) hasAny() bool {
	return f.hasBlacklist || len(f.whiteIDs) > 0 || len(f.whiteTitles) > 0
}

// shouldSkip 判断 ref 是否要跳过；返回 (是否跳过, 命中的名单值, 是否被白名单豁免)。
func (f workFilter) shouldSkip(ref model.DetailRef) (bool, string, bool) {
	title := strings.TrimSpace(ref.Title)
	// 白名单优先：命中就强制采集，哪怕同时命中黑名单。
	if len(f.whiteIDs) > 0 {
		if f.whiteIDs[strings.TrimSpace(ref.SourceID)] || f.whiteIDs[strings.TrimSpace(ref.SourceURL)] {
			return false, "", true
		}
	}
	if f.matchTitle(f.whiteTitles, title) != "" {
		return false, "", true
	}
	if len(f.blackIDs) > 0 {
		if f.blackIDs[strings.TrimSpace(ref.SourceID)] || f.blackIDs[strings.TrimSpace(ref.SourceURL)] {
			return true, strings.TrimSpace(ref.SourceID), false
		}
	}
	if matched := f.matchTitle(f.blackTitles, title); matched != "" {
		return true, matched, false
	}
	return false, "", false
}

// matchTitle 书名匹配：归一化（去空白/转小写）后「相等或包含」都算命中。
func (f workFilter) matchTitle(titles []string, title string) string {
	if len(titles) == 0 {
		return ""
	}
	normalized := normalizeFilterText(title)
	if normalized == "" {
		return ""
	}
	for _, banned := range titles {
		key := normalizeFilterText(banned)
		if key == "" {
			continue
		}
		if normalized == key || strings.Contains(normalized, key) {
			return banned
		}
	}
	return ""
}

// normalizeFilterText 去掉空白与不可见字符并转小写，用于书名比对（与 pixiv skipTitles 一致）。
func normalizeFilterText(value string) string {
	var builder strings.Builder
	for _, r := range strings.ToLower(value) {
		switch r {
		case ' ', '\t', '\n', '\r', '\u3000', '\u00a0', '\u200b', '\ufeff':
			continue
		default:
			builder.WriteRune(r)
		}
	}
	return builder.String()
}

// buildWorkFilter 合并「任务级 skipSourceIds」与「后端下发的采集全局黑白名单」。
// 没有任何名单时返回零值，hasAny()=false，调用方直接跳过过滤。
func buildWorkFilter(request map[string]any) workFilter {
	filter := workFilter{
		blackIDs:    map[string]bool{},
		whiteIDs:    map[string]bool{},
		blackTitles: nil,
		whiteTitles: nil,
	}
	// 存量兼容：升级前任务的 options.skipSourceIds 仍按黑名单生效。
	// 新版任务弹窗已移除该字段，名单统一在「设置 → 采集黑白名单」维护。
	for id := range skipSourceIDs(request) {
		filter.blackIDs[id] = true
		filter.hasBlacklist = true
	}

	crawlerFilters, _ := request["_crawler_filters"].(backend.CrawlerFilterList)
	for _, entry := range crawlerFilters.Blacklist {
		value := strings.TrimSpace(entry.Value)
		if value == "" {
			continue
		}
		if strings.EqualFold(entry.MatchType, filterMatchTitle) {
			filter.blackTitles = append(filter.blackTitles, value)
		} else {
			filter.blackIDs[value] = true
		}
		filter.hasBlacklist = true
	}
	for _, entry := range crawlerFilters.Whitelist {
		value := strings.TrimSpace(entry.Value)
		if value == "" {
			continue
		}
		if strings.EqualFold(entry.MatchType, filterMatchTitle) {
			filter.whiteTitles = append(filter.whiteTitles, value)
		} else {
			filter.whiteIDs[value] = true
		}
	}
	if len(filter.blackIDs) == 0 {
		filter.blackIDs = nil
	}
	if len(filter.whiteIDs) == 0 {
		filter.whiteIDs = nil
	}
	return filter
}

// skipRefMatcher 返回「是否命中黑名单且未被白名单豁免」的判定函数；没有任何名单时返回 nil。
// 发现阶段（filterSkipRefs）与续跑阶段（checkpoint.FilterRefs）共用同一套匹配规则。
func skipRefMatcher(request map[string]any) func(model.DetailRef) bool {
	filter := buildWorkFilter(request)
	if !filter.hasAny() {
		return nil
	}
	return func(ref model.DetailRef) bool {
		skip, _, _ := filter.shouldSkip(ref)
		return skip
	}
}

func filterSkipRefs(refs []model.DetailRef, request map[string]any) ([]model.DetailRef, []model.DetailRef) {
	matches := skipRefMatcher(request)
	if matches == nil {
		return refs, nil
	}
	kept := make([]model.DetailRef, 0, len(refs))
	skipped := make([]model.DetailRef, 0)
	for _, ref := range refs {
		if matches(ref) {
			skipped = append(skipped, ref)
			continue
		}
		kept = append(kept, ref)
	}
	return kept, skipped
}

// 少于 N 字的章节默认不入库（需求 #6）：400 字，0 表示不过滤。
// 整本采集与追更都生效（产品决策 D3）；阈值可由任务 options.minChapterWords 覆盖。
const defaultMinChapterWords = 400

// minChapterWords 读取任务选项 minChapterWords。
func minChapterWords(request map[string]any) int {
	options, ok := request["options"].(map[string]any)
	if !ok {
		return defaultMinChapterWords
	}
	switch typed := options["minChapterWords"].(type) {
	case float64:
		return int(typed)
	case int:
		return typed
	case int64:
		return int(typed)
	case string:
		if value, err := strconv.Atoi(strings.TrimSpace(typed)); err == nil {
			return value
		}
	}
	return defaultMinChapterWords
}

// chapterBodyWords 与后端 wordCount 口径一致：正文去掉空白后的字符数。
func chapterBodyWords(chapter model.Chapter) int {
	text := chapter.ContentText
	if text == "" {
		text = chapter.ContentMarkdown
	}
	count := 0
	for _, field := range strings.Fields(text) {
		count += utf8.RuneCountInString(field)
	}
	return count
}

// tooShortChapterLogEntry 生成「跳过第 N 章：正文过短」一条 WARN 日志。
func tooShortChapterLogEntry(no int, title string, words, min, done, total int) []map[string]string {
	progress := ""
	if total > 0 {
		progress = fmt.Sprintf("（%d/%d）", done, total)
	}
	return []map[string]string{
		{
			"level":   "WARN",
			"phase":   "skipped",
			"message": fmt.Sprintf("跳过第 %d 章：%s — 正文 %d 字 < %d 字%s", no, title, words, min, progress),
		},
	}
}

// chapterSaveLogEntry 生成「抓取并入库第 N 章」一条日志。
// 逐章落库时每章写入后立刻发一次，任务详情里能实时看到推进；只发一行，
// 避免 500 条的日志环形缓冲被一本几百章的书瞬间占满。
func chapterSaveLogEntry(chapter model.Chapter, title string, done, total int) []map[string]string {
	words := len([]rune(chapter.ContentText))
	if words == 0 && chapter.ContentMarkdown != "" {
		words = len([]rune(chapter.ContentMarkdown))
	}
	progress := ""
	if total > 0 {
		progress = fmt.Sprintf("（%d/%d）", done, total)
	}
	return []map[string]string{
		{
			"level":      "INFO",
			"phase":      "saving",
			"message":    fmt.Sprintf("抓取并入库第 %d 章：%s（%d 字）%s", chapter.ChapterNo, title, words, progress),
			"currentUrl": chapter.SourceURL,
		},
	}
}

// skippedChapterLogEntry 生成「跳过第 N 章」一条 WARN 日志。
//
// 与 chapterSaveLogEntry 严格区分：跳过 = 没有入库。历史实现里跳过也走 ChapterProgress，
// 界面上显示成「已处理 第N章」，让人以为额度耗尽后还在抓会员章节（2026-12-02 误报）。
func skippedChapterLogEntry(chapterNo int, title, reason string, done, total int) []map[string]string {
	progress := ""
	if total > 0 {
		progress = fmt.Sprintf("（%d/%d）", done, total)
	}
	return []map[string]string{
		{
			"level":   "WARN",
			"phase":   "skipped",
			"message": fmt.Sprintf("跳过第 %d 章：%s — %s%s", chapterNo, title, chapterSkipReasonLabel(reason), progress),
		},
	}
}

// chapterSkipReasonLabel 把内部跳过原因翻译成界面上能读懂的一句话。
func chapterSkipReasonLabel(reason string) string {
	switch reason {
	case uaa.SkipReasonQuotaAccount:
		return "当前会员账号今日额度已用尽，正文未抓取"
	case uaa.SkipReasonQuotaAll:
		return "全部会员账号今日额度已用尽，正文未抓取"
	case uaa.SkipReasonNoMemberAccount:
		return "没有可用会员账号，会员章节不抓取"
	case uaa.SkipReasonExisting:
		return "该章已有正文，无需重抓"
	case uaa.SkipReasonCaptcha:
		return "撞到 478 待人工处理，该章暂时跳过"
	case uaa.SkipReasonGuestLocked:
		return "游客模式下该章需要登录，跳过"
	case uaa.SkipReasonEmptyContent:
		return "接口返回空正文/占位内容，不计入库"
	case "too_short":
		return "正文过短，按采集策略跳过"
	default:
		return "已跳过"
	}
}

// chapterSkipStats 统计本次任务因各种原因跳过的章节数，用于任务级汇总提示。
type chapterSkipStats struct {
	mu      sync.Mutex
	reasons map[string]int
	totalN  int
}

func newChapterSkipStats() *chapterSkipStats {
	return &chapterSkipStats{reasons: map[string]int{}}
}

func (s *chapterSkipStats) record(reason string) {
	if s == nil {
		return
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	s.reasons[reason]++
	s.totalN++
}

func (s *chapterSkipStats) total() int {
	if s == nil {
		return 0
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.totalN
}

// quotaExhausted 判定是否属于「额度用尽」类跳过，用于任务结束时给出暂停原因。
func (s *chapterSkipStats) quotaExhausted() int {
	if s == nil {
		return 0
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.reasons[uaa.SkipReasonQuotaAccount] + s.reasons[uaa.SkipReasonQuotaAll]
}

// summary 生成「跳过 N 章（原因×数量）」的汇总文案，没有跳过时返回空串。
func (s *chapterSkipStats) summary() string {
	if s == nil {
		return ""
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.totalN == 0 {
		return ""
	}
	parts := make([]string, 0, len(s.reasons))
	for _, reason := range []string{
		uaa.SkipReasonQuotaAll, uaa.SkipReasonQuotaAccount, uaa.SkipReasonNoMemberAccount,
		uaa.SkipReasonCaptcha, uaa.SkipReasonGuestLocked, uaa.SkipReasonEmptyContent,
	} {
		if count := s.reasons[reason]; count > 0 {
			parts = append(parts, fmt.Sprintf("%s×%d", chapterSkipReasonLabel(reason), count))
		}
	}
	return fmt.Sprintf("共跳过 %d 章：%s", s.totalN, strings.Join(parts, "，"))
}
