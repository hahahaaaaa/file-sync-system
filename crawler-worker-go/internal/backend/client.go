package backend

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"net/http"
	"net/url"
	"strings"
	"sync"
	"time"

	"file-sync-system/crawler-worker-go/internal/adapter/uaa"
	"file-sync-system/crawler-worker-go/internal/browser"
	"file-sync-system/crawler-worker-go/internal/config"
	"file-sync-system/crawler-worker-go/internal/model"
)

type Client struct {
	baseURL    string
	workerID   string
	httpClient *http.Client

	// networkStatusPathValue 缓存「外网状态」接口实际可用的相对路径，
	// 避免每轮都先打一次注定 404/500 的路径（见 NetworkOnline）。
	networkStatusPathMu    sync.RWMutex
	networkStatusPathValue string
}

type APIResponse struct {
	Success bool            `json:"success"`
	Data    json.RawMessage `json:"data"`
	Message string          `json:"message"`
}

// APIError 表示后端明确返回的失败响应。
// 注意：后端业务异常习惯用 HTTP 200 + success:false 返回，所以 StatusCode 为 200
// 也可能是一个业务失败，调用方需要按 StatusCode 区分「这一条数据有问题」和「后端不可用」。
type APIError struct {
	Method     string
	Path       string
	StatusCode int
	Message    string
}

func (e *APIError) Error() string {
	if e.StatusCode >= http.StatusBadRequest {
		return fmt.Sprintf("%s %s returned %d: %s", e.Method, e.Path, e.StatusCode, e.Message)
	}
	return e.Message
}

type TaskState struct {
	ID                         any     `json:"id"`
	Status                     string  `json:"status"`
	Phase                      string  `json:"phase"`
	QueueToken                 string  `json:"queueToken"`
	ProgressPercent            int     `json:"progressPercent"`
	TotalCount                 int     `json:"totalCount"`
	SuccessCount               int     `json:"successCount"`
	FailedCount                int     `json:"failedCount"`
	CurrentURL                 string  `json:"currentUrl"`
	CurrentArticleTitle        string  `json:"currentArticleTitle"`
	CurrentArticleChapterNo    int     `json:"currentArticleChapterNo"`
	CurrentArticleChapterTitle string  `json:"currentArticleChapterTitle"`
	CurrentArticleChapterTotal int     `json:"currentArticleChapterTotal"`
	CurrentArticleChapterSaved int     `json:"currentArticleChapterSaved"`
	SavedChapterCount          int     `json:"savedChapterCount"`
	EstimatedRemainingSeconds  int     `json:"estimatedRemainingSeconds"`
	ChapterRatePerMinute       float64 `json:"chapterRatePerMinute"`
	RetryCount                 int     `json:"retryCount"`
}

type Progress struct {
	Phase                      string   `json:"phase"`
	ProgressPercent            int      `json:"progressPercent"`
	WorkerID                   string   `json:"workerId"`
	Message                    string   `json:"message"`
	TotalCount                 *int     `json:"totalCount,omitempty"`
	SuccessCount               *int     `json:"successCount,omitempty"`
	FailedCount                *int     `json:"failedCount,omitempty"`
	CurrentURL                 string   `json:"currentUrl,omitempty"`
	CurrentArticleTitle        string   `json:"currentArticleTitle,omitempty"`
	CurrentArticleChapterNo    *int     `json:"currentArticleChapterNo,omitempty"`
	CurrentArticleChapterTitle string   `json:"currentArticleChapterTitle,omitempty"`
	CurrentArticleChapterTotal *int     `json:"currentArticleChapterTotal,omitempty"`
	CurrentArticleChapterSaved *int     `json:"currentArticleChapterSaved,omitempty"`
	SavedChapterCount          *int     `json:"savedChapterCount,omitempty"`
	InsertedChapterCount       *int     `json:"insertedChapterCount,omitempty"`
	EstimatedRemainingSeconds  *int     `json:"estimatedRemainingSeconds,omitempty"`
	ChapterRatePerMinute       *float64 `json:"chapterRatePerMinute,omitempty"`
}

func New(cfg config.Config) *Client {
	return &Client{
		baseURL:  strings.TrimRight(cfg.BackendBaseURL, "/"),
		workerID: cfg.ConsumerName,
		httpClient: &http.Client{
			Timeout: 60 * time.Second,
		},
	}
}

type SiteConfig struct {
	SiteCode  string                        `json:"siteCode"`
	Adapter   string                        `json:"adapter"`
	Enabled   bool                          `json:"enabled"`
	ProfileID string                        `json:"profileId"`
	Options   map[string]any                `json:"options"`
	Domains   map[string][]model.DomainItem `json:"domains"`
}

type UsageReport struct {
	SiteCode        string `json:"siteCode"`
	TaskID          int64  `json:"taskId,omitempty"`
	AccountID       int64  `json:"accountId,omitempty"`
	DomainURL       string `json:"domainUrl,omitempty"`
	Outcome         string `json:"outcome"`
	ErrorCode       string `json:"errorCode,omitempty"`
	Message         string `json:"message,omitempty"`
	ViewIDRotations int    `json:"viewIdRotations,omitempty"`
}

type AdapterInfo struct {
	Adapter      string         `json:"adapter"`
	DisplayName  string         `json:"displayName"`
	Capabilities map[string]any `json:"capabilities,omitempty"`
}

// ProxyConfig 是后端解析出的有效代理。Server 可能包含认证信息，只通过内部接口下发，
// 不得写入日志或任务 JSON；日志/进度只使用 Summary（host:port）。
type ProxyConfig struct {
	ID      int64  `json:"id"`
	Name    string `json:"name"`
	Type    string `json:"type"`
	Server  string `json:"server"`
	Summary string `json:"summary"`
}

// RuntimeConfig 是任务运行时的唯一代理来源（见 §A6.4）。
// Proxy 为 nil 表示直连：NONE 模式，或 SITE_DEFAULT 下站点/兼容代理都为空。
type RuntimeConfig struct {
	TaskID          int64          `json:"taskId"`
	SiteCode        string         `json:"siteCode"`
	ProxyMode       string         `json:"proxyMode"`
	ProxySource     string         `json:"proxySource"`
	Proxy           *ProxyConfig   `json:"proxy"`
	ProxyError      string         `json:"proxyError"`
	SessionProfile  string         `json:"sessionProfileId"`
	BrowserInstance map[string]any `json:"browserInstance"`
	Options         map[string]any `json:"options"`
}

// RuntimeConfig 读取后端解析后的运行时配置。
// ok=false 表示后端没有返回数据（任务不存在等），调用方不得自行回退代理。
func (c *Client) RuntimeConfig(ctx context.Context, taskID string) (RuntimeConfig, bool, error) {
	var cfg RuntimeConfig
	ok, err := c.get(ctx, "/crawler/internal/tasks/"+url.PathEscape(taskID)+"/runtime-config", nil, &cfg)
	return cfg, ok, err
}

// ReportEffectiveProxy 上报实际生效代理（用于任务详情核对页面显示与实际执行）。
func (c *Client) ReportEffectiveProxy(ctx context.Context, taskID, source, summary string) error {
	return c.post(ctx, "/crawler/internal/tasks/"+url.PathEscape(taskID)+"/effective-proxy",
		map[string]any{"source": source, "summary": summary}, nil)
}

func (c *Client) SiteConfig(ctx context.Context, siteCode string) (SiteConfig, error) {
	var raw SiteConfig
	ok, err := c.get(ctx, "/crawler/internal/sites/"+url.PathEscape(siteCode), nil, &raw)
	if err != nil || !ok {
		return SiteConfig{}, err
	}
	return raw, nil
}

// FilterEntry 是采集全局黑白名单的一条。
// MatchType=ID 时 Value 是作品 ID 或完整链接；MatchType=TITLE 时是书名（归一化后精确或包含）。
type FilterEntry struct {
	MatchType string `json:"matchType"`
	Value     string `json:"value"`
	Label     string `json:"label"`
	SiteCode  string `json:"siteCode"`
	Reason    string `json:"reason"`
}

// CrawlerFilterList 是采集全局黑白名单快照：所有采集任务共用一份，
// 不再每个任务各自维护 options.skipSourceIds（2026-12-13 任务 26 事故后的整改）。
type CrawlerFilterList struct {
	SiteCode  string        `json:"siteCode"`
	Blacklist []FilterEntry `json:"blacklist"`
	Whitelist []FilterEntry `json:"whitelist"`
}

// CrawlerFilters 读取采集全局黑白名单。后端不可用 / 未升级时返回空名单，
// 采集继续按任务级 skipSourceIds 走，不阻断任务。
func (c *Client) CrawlerFilters(ctx context.Context, siteCode string) CrawlerFilterList {
	query := url.Values{"siteCode": {siteCode}}
	var raw CrawlerFilterList
	ok, err := c.get(ctx, "/crawler/internal/filters", query, &raw)
	if err != nil || !ok {
		if err != nil && !isNoEndpointError(err) {
			log.Printf("crawler-worker-go load global filters failed site=%s: %v", siteCode, err)
		}
		return CrawlerFilterList{}
	}
	return raw
}

func (c *Client) AccountPool(ctx context.Context, siteCode string, memberChapters bool) (model.AccountPool, error) {
	return c.accountPool(ctx, siteCode, memberChapters, 0)
}

func (c *Client) ReadAccountPool(ctx context.Context, siteCode string, accountID int64) (model.AccountPool, error) {
	return c.accountPool(ctx, siteCode, true, accountID)
}

func (c *Client) accountPool(ctx context.Context, siteCode string, memberChapters bool, readAccountID int64) (model.AccountPool, error) {
	query := url.Values{"memberChapters": {fmt.Sprintf("%t", memberChapters)}}
	if readAccountID > 0 {
		query.Set("readAccountId", fmt.Sprint(readAccountID))
	}
	var raw struct {
		SiteCode  string `json:"siteCode"`
		Adapter   string `json:"adapter"`
		GuestMode bool   `json:"guestMode"`
		Accounts  []struct {
			ID                int64  `json:"id"`
			Label             string `json:"label"`
			LoginName         string `json:"loginName"`
			Password          string `json:"password"`
			Priority          int    `json:"priority"`
			Status            string `json:"status"`
			MemberChapters    bool   `json:"memberChapters"`
			Member            bool   `json:"member"`
			DailyChapterLimit int    `json:"dailyChapterLimit"`
			TodayUsed         int    `json:"todayUsed"`
			TodayRemaining    int    `json:"todayRemaining"`
			CaptchaRequired   bool   `json:"captchaRequired"`
		} `json:"accounts"`
		FreeAccounts   []accountItemPayload `json:"freeAccounts"`
		MemberAccounts []accountItemPayload `json:"memberAccounts"`
		Unavailable    []struct {
			ID            int64  `json:"id"`
			Label         string `json:"label"`
			Status        string `json:"status"`
			CooldownUntil string `json:"cooldownUntil"`
			Reason        string `json:"reason"`
			Member        bool   `json:"member"`
		} `json:"unavailable"`
		Domains map[string][]model.DomainItem `json:"domains"`
		Config  struct {
			FailureThreshold     int `json:"failureThreshold"`
			CooldownMinutes      int `json:"cooldownMinutes"`
			QuotaCooldownMinutes int `json:"quotaCooldownMinutes"`
		} `json:"config"`
	}
	ok, err := c.get(ctx, "/crawler/internal/site-accounts/"+url.PathEscape(siteCode), query, &raw)
	if err != nil || !ok {
		return model.AccountPool{}, err
	}
	pool := model.AccountPool{
		SiteCode:       raw.SiteCode,
		Adapter:        raw.Adapter,
		GuestMode:      raw.GuestMode,
		FreeAccounts:   toAccountItems(raw.FreeAccounts),
		MemberAccounts: toAccountItems(raw.MemberAccounts),
		Domains:        raw.Domains,
		Config: model.SiteTypeConfig{
			FailureThreshold:     raw.Config.FailureThreshold,
			CooldownMinutes:      raw.Config.CooldownMinutes,
			QuotaCooldownMinutes: raw.Config.QuotaCooldownMinutes,
		},
	}
	for _, item := range raw.Accounts {
		pool.Accounts = append(pool.Accounts, model.AccountItem{
			ID: item.ID, Label: item.Label, LoginName: item.LoginName, Password: item.Password,
			Priority: item.Priority, Status: item.Status, MemberChapters: item.MemberChapters,
			Member:            item.Member,
			DailyChapterLimit: item.DailyChapterLimit,
			TodayUsed:         item.TodayUsed,
			TodayRemaining:    item.TodayRemaining,
			CaptchaRequired:   item.CaptchaRequired,
		})
	}
	// 老后端只给 accounts 时按 member 字段就地分池，保证单一任务仍能双池调度。
	if len(raw.FreeAccounts) == 0 && len(raw.MemberAccounts) == 0 {
		for _, item := range pool.Accounts {
			if item.Member {
				pool.MemberAccounts = append(pool.MemberAccounts, item)
			} else {
				pool.FreeAccounts = append(pool.FreeAccounts, item)
			}
		}
	}
	for _, item := range raw.Unavailable {
		pool.Unavailable = append(pool.Unavailable, model.AccountUnavailable{
			ID: item.ID, Label: item.Label, Status: item.Status,
			CooldownUntil: item.CooldownUntil, Reason: item.Reason,
		})
	}
	return pool, nil
}

// accountItemPayload 是账号池里单个账号的网络结构（freeAccounts / memberAccounts 共用）。
type accountItemPayload struct {
	ID                int64  `json:"id"`
	Label             string `json:"label"`
	LoginName         string `json:"loginName"`
	Password          string `json:"password"`
	Priority          int    `json:"priority"`
	Status            string `json:"status"`
	MemberChapters    bool   `json:"memberChapters"`
	Member            bool   `json:"member"`
	DailyChapterLimit int    `json:"dailyChapterLimit"`
	TodayUsed         int    `json:"todayUsed"`
	TodayRemaining    int    `json:"todayRemaining"`
	CaptchaRequired   bool   `json:"captchaRequired"`
}

func toAccountItems(payloads []accountItemPayload) []model.AccountItem {
	items := make([]model.AccountItem, 0, len(payloads))
	for _, item := range payloads {
		items = append(items, model.AccountItem{
			ID: item.ID, Label: item.Label, LoginName: item.LoginName, Password: item.Password,
			Priority: item.Priority, Status: item.Status, MemberChapters: item.MemberChapters,
			Member:            item.Member,
			DailyChapterLimit: item.DailyChapterLimit,
			TodayUsed:         item.TodayUsed,
			TodayRemaining:    item.TodayRemaining,
			CaptchaRequired:   item.CaptchaRequired,
		})
	}
	return items
}

func (c *Client) ReportUsage(ctx context.Context, report UsageReport) error {
	return c.post(ctx, "/crawler/internal/site-usage/report", report, nil)
}

// QuotaReservation 是单章每日额度的预留结果。
type QuotaReservation struct {
	Allowed   bool   `json:"allowed"`
	AccountID int64  `json:"accountId"`
	UsageDate string `json:"usageDate"`
	Used      int    `json:"used"`
	Limit     int    `json:"limit"`
	Remaining int    `json:"remaining"`
}

// ReserveChapterQuota 预留 1 章额度；Allowed=false 表示当天已用尽。
type attemptKey struct{}

func WithAttempt(ctx context.Context, id string) context.Context {
	return context.WithValue(ctx, attemptKey{}, id)
}

func quotaPayload(ctx context.Context, accountID int64) map[string]any {
	payload := map[string]any{"accountId": accountID}
	if id, ok := ctx.Value(attemptKey{}).(string); ok && id != "" {
		payload["attemptId"] = id
	}
	return payload
}

func (c *Client) ReserveChapterQuota(ctx context.Context, accountID, taskID int64) (QuotaReservation, error) {
	payload := quotaPayload(ctx, accountID)
	if taskID > 0 {
		payload["taskId"] = taskID
	}
	var reservation QuotaReservation
	if err := c.post(ctx, "/crawler/internal/site-usage/reserve", payload, &reservation); err != nil {
		return QuotaReservation{}, err
	}
	return reservation, nil
}

// ReleaseChapterQuota 退回 1 章额度（没拿到有效正文时调用）。
func (c *Client) ReleaseChapterQuota(ctx context.Context, accountID int64) error {
	return c.post(ctx, "/crawler/internal/site-usage/release", quotaPayload(ctx, accountID), nil)
}

func (c *Client) PauseTask(ctx context.Context, taskID, reason, message string) error {
	payload := map[string]any{"reason": reason, "message": message}
	return c.post(ctx, "/crawler/internal/tasks/"+url.PathEscape(taskID)+"/pause", payload, nil)
}

func (c *Client) ReportAdapters(ctx context.Context, workerInstance string, adapters []AdapterInfo) error {
	payload := map[string]any{"workerInstance": workerInstance, "adapters": adapters}
	return c.post(ctx, "/crawler/internal/adapters", payload, nil)
}

func (c *Client) GetTask(ctx context.Context, taskID string) (TaskState, bool, error) {
	var state TaskState
	ok, err := c.get(ctx, "/crawler/tasks/"+url.PathEscape(taskID), nil, &state)
	return state, ok, err
}

func (c *Client) Progress(ctx context.Context, taskID string, progress Progress) error {
	progress.ProgressPercent = clamp(progress.ProgressPercent, 0, 100)
	progress.WorkerID = c.workerID
	return c.post(ctx, "/crawler/internal/tasks/"+url.PathEscape(taskID)+"/progress", progress, nil)
}

type ReaderPlan struct {
	Total   int     `json:"total"`
	Pending []int64 `json:"pending"`
}

type ReaderBatch struct {
	ArticleID  int64  `json:"articleId"`
	QueueToken string `json:"queueToken"`
}

func (c *Client) ReaderPlan(ctx context.Context, taskID string, batch ReaderBatch) (ReaderPlan, error) {
	var plan ReaderPlan
	err := c.post(ctx, "/crawler/internal/tasks/"+url.PathEscape(taskID)+"/reader-cache", batch, &plan)
	return plan, err
}

func (c *Client) CacheReaderChapter(ctx context.Context, taskID string, batch ReaderBatch, chapterID int64) error {
	// Reader 引擎允许 120 秒，普通后台请求的 60 秒超时不适合浏览器渲染。
	httpClient := *c.httpClient
	httpClient.Timeout = 135 * time.Second
	reader := Client{baseURL: c.baseURL, httpClient: &httpClient}
	path := fmt.Sprintf("/crawler/internal/tasks/%s/reader-cache/%d", url.PathEscape(taskID), chapterID)
	return reader.post(ctx, path, batch, nil)
}

func (c *Client) Complete(ctx context.Context, taskID string) error {
	return c.post(ctx, "/crawler/internal/tasks/"+url.PathEscape(taskID)+"/complete", nil, nil)
}

// Logs 批量写任务日志（抓一章 / 存一章逐条展示，不额外改任务行）。
func (c *Client) Logs(ctx context.Context, taskID string, entries []map[string]string) error {
	if len(entries) == 0 {
		return nil
	}
	return c.post(ctx, "/crawler/internal/tasks/"+url.PathEscape(taskID)+"/logs", entries, nil)
}

// isNoEndpointError 判断错误是不是「后端没有这个端点」。
//
// 注意后端 GlobalExceptionHandler 会把 NoHandlerFoundException 兜底成
// **HTTP 200/500 + success:false + message="系统繁忙，请稍后重试"**，
// 所以不能只看 404：凡是 5xx 且消息像「系统繁忙 / 没有端点 / No endpoint」的，
// 都当作「路径不存在」处理，交给调用方换下一个候选路径。
func isNoEndpointError(err error) bool {
	var apiErr *APIError
	if !errors.As(err, &apiErr) {
		return false
	}
	if apiErr.StatusCode == http.StatusNotFound {
		return true
	}
	if apiErr.StatusCode < http.StatusInternalServerError {
		return false
	}
	message := strings.ToLower(apiErr.Message)
	return strings.Contains(message, "系统繁忙") ||
		strings.Contains(message, "no endpoint") ||
		strings.Contains(message, "no mapping") ||
		strings.Contains(message, "系统内部")
}

// networkStatusPaths 是「外网状态」接口的候选路径（相对 baseURL=…/api）。
//
// 背景：后端 OfflineController 的类级映射写成了 @RequestMapping("/api/offline")，
// 而应用本身已有 server.servlet.context-path=/api，真实路径因此是
// **/api/api/offline/network/status**；按文档约定访问 /api/offline/network/status 会
// NoHandlerFound，再被 GlobalExceptionHandler 兜底成「系统繁忙，请稍后重试」500。
//
// 后端修正前缀后，首选路径直接命中，第二个候选永不触发，worker 无需再改。
var networkStatusPaths = []string{
	"/offline/network/status",     // 正常约定（后端修好后生效）
	"/api/offline/network/status", // 兼容当前的双前缀后端
}

// NetworkOnline 读取后端的外网连通性检测结果（NetworkStatusService，30s 缓存）。
// 返回 error 只表示「问不到后端」，调用方不应据此暂停任务。
//
// 路径探测结果会缓存到 c.networkStatusPath：一旦某个候选可用，后续请求直接用它，
// 避免每轮都先打一次注定失败的路径（2026-12-02 前的现象就是每轮刷一条 500）。
func (c *Client) NetworkOnline(ctx context.Context) (bool, error) {
	var status struct {
		Online bool `json:"online"`
	}
	path, err := c.resolveNetworkStatusPath(ctx, &status)
	if err != nil {
		return true, err
	}
	if path == "" {
		return true, nil
	}
	return status.Online, nil
}

// resolveNetworkStatusPath 依次尝试候选路径，命中后记住并复用。
// 返回空 path 表示后端明确返回了 success=false（非「无端点」），按「在线」保守处理。
func (c *Client) resolveNetworkStatusPath(ctx context.Context, status *struct {
	Online bool `json:"online"`
}) (string, error) {
	// 1) 已探测过：直接用记住的路径，不再试其它候选。
	if cached := c.networkStatusPath(); cached != "" {
		ok, err := c.get(ctx, cached, nil, status)
		if err == nil {
			if !ok {
				return "", nil
			}
			return cached, nil
		}
		// 缓存的路径失效了（后端改了前缀）：清掉缓存重新探测。
		if !isNoEndpointError(err) {
			return "", err
		}
		c.setNetworkStatusPath("")
	}

	// 2) 首次探测：按候选顺序找到第一个能用的。
	var lastErr error
	for _, candidate := range networkStatusPaths {
		ok, err := c.get(ctx, candidate, nil, status)
		if err == nil {
			c.setNetworkStatusPath(candidate)
			if !ok {
				return "", nil
			}
			return candidate, nil
		}
		lastErr = err
		if !isNoEndpointError(err) {
			// 真正的网络/服务错误：不再继续试下一个路径。
			return "", err
		}
	}
	return "", lastErr
}

func (c *Client) networkStatusPath() string {
	c.networkStatusPathMu.RLock()
	defer c.networkStatusPathMu.RUnlock()
	return c.networkStatusPathValue
}

func (c *Client) setNetworkStatusPath(path string) {
	c.networkStatusPathMu.Lock()
	defer c.networkStatusPathMu.Unlock()
	c.networkStatusPathValue = path
}

func (c *Client) Fail(ctx context.Context, taskID, message string) error {
	return c.post(ctx, "/crawler/internal/tasks/"+url.PathEscape(taskID)+"/fail", map[string]string{"message": message}, nil)
}

func (c *Client) SaveArticle(ctx context.Context, article model.Article) error {
	return c.post(ctx, "/crawler/internal/articles", article, nil)
}

// SaveArticleChapter 逐章落库。返回 created=true 表示这一章是新插入的行（而非 upsert 更新），
// 任务卡片的「新增章节」只统计它（需求 #5）。
func (c *Client) SaveArticleChapter(ctx context.Context, article model.Article, chapter model.Chapter) (bool, error) {
	payload := map[string]any{
		"article": articleWithoutChapters(article),
		"chapter": chapter,
	}
	var out struct {
		Created bool `json:"created"`
	}
	if err := c.post(ctx, "/crawler/internal/articles/chapters", payload, &out); err != nil {
		return false, err
	}
	return out.Created, nil
}

// FinalizeArticle 逐章落库后的收尾：后端跑保存后排重合并 + 推阅读器事件。
func (c *Client) FinalizeArticle(ctx context.Context, siteCode, sourceID string, dedupe bool) error {
	return c.post(ctx, "/crawler/internal/articles/finalize",
		map[string]string{"siteCode": siteCode, "sourceId": sourceID, "skipCrossSiteDuplicate": fmt.Sprint(dedupe)}, nil)
}

// BackfillChapterVolumes 把分卷元数据回填到已有章节（只改元数据、不重抓正文）。
// 增量采集会跳过已有正文的章节，存量书因此拿不到 V43 的卷字段。
func (c *Client) BackfillChapterVolumes(ctx context.Context, siteCode, sourceID string, chapters []uaa.ChapterVolumeInfo) error {
	if len(chapters) == 0 {
		return nil
	}
	payload := map[string]any{
		"siteCode": siteCode,
		"sourceId": sourceID,
		"chapters": chapters,
	}
	return c.post(ctx, "/crawler/internal/articles/chapter-volumes", payload, nil)
}

// ChapterContentIDs 返回该作品**已有正文/图片**的章节 sourceId（PENDING 空壳不在内），
// 供漫画增量采集跳过已抓过的话；空壳会重新抓一遍补齐。
func (c *Client) ChapterContentIDs(ctx context.Context, siteCode, sourceID, title, author string) ([]string, error) {
	query := url.Values{"siteCode": {siteCode}, "sourceId": {sourceID}}
	if title != "" && author != "" {
		query.Set("title", title)
		query.Set("author", author)
	}
	var raw struct {
		SourceIDs []string `json:"sourceIds"`
	}
	if _, err := c.get(ctx, "/crawler/internal/articles/chapter-source-ids", query, &raw); err != nil {
		return nil, err
	}
	return raw.SourceIDs, nil
}

func (c *Client) ArticleSummary(ctx context.Context, siteCode, sourceID string) (uaa.ArticleSummary, error) {
	query := url.Values{"siteCode": {siteCode}}
	if sourceID != "" {
		query.Set("sourceId", sourceID)
	}
	var raw struct {
		Exists         bool              `json:"exists"`
		SourceID       string            `json:"sourceId"`
		WordCount      int               `json:"wordCount"`
		ContentHash    string            `json:"contentHash"`
		HasCoverBase64 bool              `json:"hasCoverBase64"`
		Chapters       []ExistingChapter `json:"chapters"`
		Metadata       map[string]any    `json:"metadata"`
	}
	if _, err := c.get(ctx, "/crawler/internal/articles/summary", query, &raw); err != nil {
		return uaa.ArticleSummary{}, err
	}
	summary := uaa.ArticleSummary{
		Exists:         raw.Exists,
		SourceID:       raw.SourceID,
		WordCount:      raw.WordCount,
		ContentHash:    raw.ContentHash,
		HasCoverBase64: raw.HasCoverBase64,
		Metadata:       raw.Metadata,
	}
	for _, chapter := range raw.Chapters {
		summary.Chapters = append(summary.Chapters, uaa.ExistingChapter{SourceID: chapter.SourceID, Title: chapter.Title})
	}
	return summary, nil
}

// CrossSiteDuplicate 查询同书名同作者是否已在别的站点存在。
func (c *Client) CrossSiteDuplicate(ctx context.Context, siteCode, title, author string) (model.CrossSiteDuplicate, error) {
	query := url.Values{"siteCode": {siteCode}, "title": {title}, "author": {author}}
	var raw struct {
		Exists   bool   `json:"exists"`
		ID       int64  `json:"id"`
		SiteCode string `json:"siteCode"`
		SourceID string `json:"sourceId"`
		Title    string `json:"title"`
		Author   string `json:"author"`
		Matches  []struct {
			ID       int64  `json:"id"`
			SiteCode string `json:"siteCode"`
			SourceID string `json:"sourceId"`
			Title    string `json:"title"`
			Author   string `json:"author"`
			Chapters []struct {
				ChapterNo   int    `json:"chapterNo"`
				Title       string `json:"title"`
				ContentHash string `json:"contentHash"`
			} `json:"chapters"`
		} `json:"matches"`
	}
	if _, err := c.get(ctx, "/crawler/internal/articles/cross-site-duplicate", query, &raw); err != nil {
		return model.CrossSiteDuplicate{}, err
	}
	result := model.CrossSiteDuplicate{
		Exists: raw.Exists, ID: raw.ID, SiteCode: raw.SiteCode,
		SourceID: raw.SourceID, Title: raw.Title, Author: raw.Author,
	}
	for _, item := range raw.Matches {
		match := model.CrossSiteMatch{
			ID: item.ID, SiteCode: item.SiteCode, SourceID: item.SourceID,
			Title: item.Title, Author: item.Author,
		}
		for _, chapter := range item.Chapters {
			match.Chapters = append(match.Chapters, model.CrossSiteChapter{
				ChapterNo: chapter.ChapterNo, Title: chapter.Title, ContentHash: chapter.ContentHash,
			})
		}
		result.Matches = append(result.Matches, match)
	}
	return result, nil
}

// SiteAccount 读取后端配置的站点账户（登录名/密码/备用域名/是否抓会员章节）。
func (c *Client) SiteAccount(ctx context.Context, siteCode string) (model.SiteAccount, error) {
	var raw struct {
		Exists         bool   `json:"exists"`
		SiteCode       string `json:"siteCode"`
		BaseURL        string `json:"baseUrl"`
		BackupURL      string `json:"backupUrl"`
		LoginName      string `json:"loginName"`
		Password       string `json:"password"`
		MemberChapters bool   `json:"memberChapters"`
		Enabled        bool   `json:"enabled"`
	}
	if _, err := c.get(ctx, "/crawler/internal/site-accounts/"+siteCode, nil, &raw); err != nil {
		return model.SiteAccount{}, err
	}
	return model.SiteAccount{
		Exists: raw.Exists, SiteCode: raw.SiteCode, BaseURL: raw.BaseURL, BackupURL: raw.BackupURL,
		LoginName: raw.LoginName, Password: raw.Password, MemberChapters: raw.MemberChapters, Enabled: raw.Enabled,
	}, nil
}
func (c *Client) SessionBundle(ctx context.Context, siteCode, profileID string) (browser.SessionBundle, error) {
	query := url.Values{"siteCode": {siteCode}}
	if profileID != "" {
		query.Set("profileId", profileID)
	}
	var raw struct {
		SiteCode       string `json:"siteCode"`
		ProfileID      string `json:"profileId"`
		UserAgent      string `json:"userAgent"`
		AcceptLanguage string `json:"acceptLanguage"`
		Timezone       string `json:"timezone"`
		Payload        struct {
			Cookies []browser.SessionCookie `json:"cookies"`
			Headers map[string]string       `json:"headers"`
		} `json:"payload"`
	}
	ok, err := c.get(ctx, "/crawler/internal/session-bundles/active", query, &raw)
	if err != nil || !ok {
		return browser.SessionBundle{}, err
	}
	return browser.SessionBundle{
		SiteCode:       raw.SiteCode,
		ProfileID:      raw.ProfileID,
		UserAgent:      raw.UserAgent,
		AcceptLanguage: raw.AcceptLanguage,
		Timezone:       raw.Timezone,
		Payload: browser.SessionPayload{
			Cookies: raw.Payload.Cookies,
			Headers: raw.Payload.Headers,
		},
	}, nil
}

func (c *Client) UpdateBrowserInstance(ctx context.Context, taskID, managerProfileID, status, lastCDPURL, lastError string) error {
	payload := map[string]any{
		"managerProfileId": managerProfileID,
		"status":           status,
		"lastCdpUrl":       lastCDPURL,
		"lastError":        lastError,
	}
	return c.post(ctx, "/crawler/internal/tasks/"+url.PathEscape(taskID)+"/browser-instance", payload, nil)
}

func (c *Client) Rules(ctx context.Context, ruleType string) ([]map[string]any, error) {
	var rules []map[string]any
	var query url.Values
	if ruleType == "replace" {
		query = url.Values{"version": {"STAGED_V1"}, "siteCode": {"sis001"}}
	}
	ok, err := c.get(ctx, "/crawler/internal/rules/"+url.PathEscape(ruleType), query, &rules)
	if err != nil || !ok {
		return nil, err
	}
	return rules, nil
}

func (c *Client) get(ctx context.Context, path string, query url.Values, out any) (bool, error) {
	target := c.baseURL + path
	if len(query) > 0 {
		target += "?" + query.Encode()
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, target, nil)
	if err != nil {
		return false, err
	}
	return c.do(req, out)
}

func (c *Client) post(ctx context.Context, path string, payload any, out any) error {
	var body io.Reader
	if payload != nil {
		encoded, err := json.Marshal(payload)
		if err != nil {
			return err
		}
		body = bytes.NewReader(encoded)
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, c.baseURL+path, body)
	if err != nil {
		return err
	}
	req.Header.Set("Content-Type", "application/json")
	_, err = c.do(req, out)
	return err
}

func (c *Client) do(req *http.Request, out any) (bool, error) {
	resp, err := c.httpClient.Do(req)
	if err != nil {
		return false, err
	}
	defer resp.Body.Close()
	if resp.StatusCode >= 400 {
		body, _ := io.ReadAll(io.LimitReader(resp.Body, 2048))
		return false, &APIError{
			Method:     req.Method,
			Path:       req.URL.Path,
			StatusCode: resp.StatusCode,
			Message:    strings.TrimSpace(string(body)),
		}
	}
	var api APIResponse
	if err := json.NewDecoder(resp.Body).Decode(&api); err != nil {
		return false, err
	}
	if !api.Success {
		if api.Message == "" {
			api.Message = "backend request failed"
		}
		return false, &APIError{
			Method:     req.Method,
			Path:       req.URL.Path,
			StatusCode: resp.StatusCode,
			Message:    api.Message,
		}
	}
	if out != nil && len(api.Data) > 0 && string(api.Data) != "null" {
		if err := json.Unmarshal(api.Data, out); err != nil {
			return true, err
		}
	}
	return true, nil
}

type ExistingChapter struct {
	SourceID string `json:"sourceId"`
	Title    string `json:"title"`
}

func articleWithoutChapters(article model.Article) model.Article {
	article.Chapters = nil
	return article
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
