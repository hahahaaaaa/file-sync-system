package uaa

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"math"
	"math/rand"
	"net/http"
	"net/url"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"

	"file-sync-system/crawler-worker-go/internal/httpx"
	"file-sync-system/crawler-worker-go/internal/model"
	htmltext "file-sync-system/crawler-worker-go/internal/text"
	"file-sync-system/crawler-worker-go/internal/uaaschedule"
)

const (
	uaaAPIUserAgent    = "okhttp/4.12.0"
	uaaAPIBootstrap    = "https://api.t26jiu1603.com"
	uaaAPIFallbackBase = "https://api.25jan241318.online"
	uaaAPIChapterPath  = "/novel/app/novel/chapter"
	uaaAPICatalogPath  = "/novel/app/novel/catalog"
	uaaAPIIntroPath    = "/novel/app/novel/intro"
	uaaAPISearchPath   = "/novel/app/novel/search"
	uaaAPICommentsPath = "/novel/app/novel/line/comments"
	uaaAPILoginPath    = "/console/app/login"
	uaaAPIStartupPath  = "/console/app/startup?currentVersionCode=4&appType=android"
	// 会员信息（会员有效期）在 user/info 里，字段名是 authTime，不是 vipTime（report.md §14.8）。
	uaaAPIUserInfoPath   = "/console/app/user/info"
	uaaAPIRequestTimeout = 30 * time.Second

	// App 搜索接口 orderType=2 为按更新时间倒序；网页列表的 orderType 枚举不同。
	uaaAPIListOrderLatestUpdate = 2

	// 章节配额按 viewId 计（会员 id 约 10 章）；478/1/3 时换池中下一个会员 id。
	uaaAPIMaxViewIDRotations = 8
	// 评论区采集会员 id：每本书最多翻的页数，每页 50 条。
	uaaAPICommentHarvestMaxPages = 10
	uaaAPICommentPageSize        = 50

	// 游客模式：每抓取 10 章换一个随机 viewId（会员章节关闭时使用）。
	uaaAPIGuestViewIDChapterLimit = 10
)

// report.md 抓包确认的线路池；登录与业务请求 5xx/断连时按序切换。
var uaaAPIKnownBases = []string{
	uaaAPIBootstrap,
	"https://api.t269yue1604.com",
	"https://api.t26sep1601.com",
	"https://api.t26091602.com",
	"https://api.march24168.online",
	uaaAPIFallbackBase,
}

// 评论区活跃且含大量会员的书目，用于采集会员 viewId；可用 CRAWLER_UAA_API_VIEWID_NOVELS 覆盖。
var uaaDefaultViewIDNovels = []string{
	"1076966694439751680",
	"1277557393282174976",
	"11304099",
	"972921220083355648",
	"1029841678795673600",
}

var errUAACaptchaRequired = errors.New("UAA API 需要验证码（code=478）")

// IsQuotaError 表示会员 viewId 池已耗尽（478），可由上层切换到下一个账号。
func IsQuotaError(err error) bool {
	return errors.Is(err, errUAACaptchaRequired)
}

// FatalError 表示 API 模式已启用但账号/登录不可用（密码错误、账号被禁用、重登失败等）。
// 这类错误应立即终止任务：既不该回退到浏览器 HTML 解析，也不该逐条详情标记失败。
type FatalError struct {
	Err error
}

func (e *FatalError) Error() string {
	return "UAA API 不可用: " + e.Err.Error()
}

func (e *FatalError) Unwrap() error {
	return e.Err
}

// IsFatal 判断错误是否是 API 模式的致命错误（不要回退浏览器、直接停任务）。
func IsFatal(err error) bool {
	var target *FatalError
	return errors.As(err, &target)
}

type uaaCodeError struct {
	Code int
	Msg  string
	Path string
}

func (e *uaaCodeError) Error() string {
	return fmt.Sprintf("UAA API code=%d msg=%s path=%s", e.Code, e.Msg, e.Path)
}

// loginRequired 判断错误是否是 token 失效（“请先登录”）而不是 viewId 配额/权限问题。
func (e *uaaCodeError) loginRequired() bool {
	return e.Code == 1 && strings.Contains(e.Msg, "登录")
}

func isLoginRequiredError(err error) bool {
	var codeErr *uaaCodeError
	return errors.As(err, &codeErr) && codeErr.loginRequired()
}

type uaaAPIEnvelope struct {
	Result string          `json:"result"`
	Code   int             `json:"code"`
	Msg    *string         `json:"msg"`
	Model  json.RawMessage `json:"model"`
}

type uaaAPIClient struct {
	bootstrap string
	base      string
	// backup 是后端「站点账户」配置的备用域名，优先于自动发现/内置候选参与轮换。
	backup        string
	failovers     []string
	loginName     string
	password      string
	token         string
	userID        string
	viewID        string
	viewIDNovels  []string
	viewIDPool    []string
	viewIDPoolIdx int
	usedViewIDs   map[string]bool
	poolHarvested bool
	guestOnly     bool
	guestReads    int
	httpClient    *http.Client

	loginMu sync.Mutex
}

type uaaAPIMenu struct {
	ID         string       `json:"id"`
	ParentID   string       `json:"parentId"`
	Type       int          `json:"type"`
	Title      string       `json:"title"`
	Sort       int          `json:"sort"`
	Price      float64      `json:"price"`
	Member     int          `json:"member"`
	VIP        int          `json:"vip"`
	OnlineTime string       `json:"onlineTime"`
	Limit      string       `json:"limit"`
	PornRate   float64      `json:"pornRate"`
	Children   []uaaAPIMenu `json:"children"`
}

type uaaAPIChapter struct {
	ID         string   `json:"id"`
	NovelID    string   `json:"novelId"`
	NovelTitle string   `json:"novelTitle"`
	Title      string   `json:"title"`
	Author     string   `json:"author"`
	WordCount  int      `json:"wordCount"`
	OnlineTime string   `json:"onlineTime"`
	Lines      []string `json:"lines"`
	Sort       int      `json:"sort"`
	PornRate   float64  `json:"pornRate"`
}

type uaaAPIIntro struct {
	ID          string  `json:"id"`
	Title       string  `json:"title"`
	Authors     string  `json:"authors"`
	Brief       string  `json:"brief"`
	Description string  `json:"description"`
	Cover       string  `json:"cover"`
	CoverURL    string  `json:"coverUrl"`
	Status      any     `json:"status"`
	WordCount   int     `json:"wordCount"`
	Categories  any     `json:"categories"`
	Tags        any     `json:"tags"`
	PornRate    float64 `json:"pornRate"`
}

type uaaAPIListPage struct {
	CurrentPage int              `json:"currentPage"`
	TotalCount  int              `json:"totalCount"`
	TotalPage   int              `json:"totalPage"`
	PageSize    int              `json:"pageSize"`
	Data        []map[string]any `json:"data"`
}

type uaaAPIChapterRef struct {
	ID         string
	Title      string
	Sort       int
	OnlineTime string
	Limit      string
	Price      float64
	PornRate   float64
	// Free 表示目录节点是免费章（member/vip/price 均为 0 且 limit 不是会员类）：
	// 需求 3.1 起用它决定这章该用免费账户还是会员账户去取。
	Free bool
	// 分卷：目录里 type=2 的节点是卷（如「第四十四卷」），它的子章节 type=1。
	// 每卷内部的章号都从「第1章」重新开始，所以只有带上卷信息才能正确定位章节。
	VolumeSourceID string
	VolumeNo       int
	VolumeTitle    string
}

// chapterSequence 把目录顺序映射成全书唯一的章号 1..N。
//
// 不能直接用目录节点的 sort：UAA 分卷书每卷内部章号都从「第1章」重新开始，
// 而 sort 是卷首 sort 累加出来的绝对值，会跳过卷节点占的位置
// （实测《赘婿的荣耀》chapter_no 从 2 开始、中间留 69 个空号，标题里 65 个「第1章」）。
// 卷信息由 VolumeNo / VolumeTitle 承载，章号只保证唯一且连续。
func chapterSequence(refs []uaaAPIChapterRef) []int {
	seq := make([]int, len(refs))
	for i := range refs {
		seq[i] = i + 1
	}
	return seq
}

// backfillChapterVolumes 把目录里的分卷信息整批发给后端回填到已有章节。
//
// 增量采集对「已有正文」的章节直接跳过，所以存量书永远拿不到 V43 的卷字段。
// 这里只传元数据，后端做一次 UPDATE，不重抓正文、不消耗额度。
func backfillChapterVolumes(options ParseDetailOptions, siteCode, novelID string, refs []uaaAPIChapterRef, fullCatalog bool) {
	if options.BackfillVolumes == nil || len(refs) == 0 {
		return
	}
	seq := chapterSequence(refs)
	items := make([]ChapterVolumeInfo, 0, len(refs))
	for index, ref := range refs {
		if ref.ID == "" || (!fullCatalog && ref.VolumeSourceID == "") {
			continue
		}
		// 游客目录会过滤会员章，不能用局部位置重排整本书。
		sourceSeq := 0
		if fullCatalog {
			sourceSeq = seq[index]
		}
		items = append(items, ChapterVolumeInfo{
			SourceID:       ref.ID,
			SourceSeq:      sourceSeq,
			ChapterNo:      seq[index],
			VolumeSourceID: ref.VolumeSourceID,
			VolumeNo:       ref.VolumeNo,
			VolumeTitle:    ref.VolumeTitle,
		})
	}
	if len(items) == 0 {
		return
	}
	if err := options.BackfillVolumes(siteCode, novelID, items); err != nil {
		// 回填失败不影响采集：正文照常入库，下次运行再补
		log.Printf("uaa api volume backfill failed chapters=%d err=%v", len(items), err)
		return
	}
	log.Printf("uaa api volume backfill ok chapters=%d", len(items))
}

// uaaAPIVolume 是目录遍历时的「当前卷」上下文，由 type=2 节点产生。
type uaaAPIVolume struct {
	ID    string
	No    int
	Title string
}

// uaaAPIUserInfo 是 /console/app/user/info 里与会员相关的字段（report.md §14.8）。
// 字段值用 any 承接：服务端 isVip / vipLevel 的类型在不同版本里可能是 bool/number/string。
type uaaAPIUserInfo struct {
	ID                any    `json:"id"`
	NickName          string `json:"nickName"`
	IsVip             any    `json:"isVip"`
	AuthTime          string `json:"authTime"`
	AuthTimeFormat    string `json:"authTimeFormat"`
	RoleNames         string `json:"roleNames"`
	VipLevel          any    `json:"vipLevel"`
	NobleLevel        any    `json:"nobleLevel"`
	NobleTime         any    `json:"nobleTime"`
	ExtraCollectCount any    `json:"extraCollectCount"`
}

func newUAAClient(ctx context.Context, request map[string]any) (*uaaAPIClient, error) {
	if !boolValue(request, "_uaa_api_enabled") {
		return nil, nil
	}
	if cached, ok := request["_uaa_api_client"].(*uaaAPIClient); ok && cached != nil {
		return cached, nil
	}
	login := strings.TrimSpace(stringValue(request, "_uaa_api_login"))
	password := stringValue(request, "_uaa_api_password")
	guestOnly := request["_uaa_member_chapters"] != nil && !boolValue(request, "_uaa_member_chapters")
	if !guestOnly && (login == "" || password == "") {
		return nil, &FatalError{Err: errors.New("UAA API 已启用但缺少登录账号或密码")}
	}
	bootstrap := strings.TrimRight(firstNonEmpty(stringValue(request, "_uaa_api_bootstrap"), uaaAPIBootstrap), "/")
	base := strings.TrimRight(stringValue(request, "_uaa_api_base"), "/")
	transport := &http.Transport{
		// 只使用后端下发的有效代理；为空即直连，绝不回退环境变量。
		Proxy:                 httpx.ProxyFunc(request),
		TLSHandshakeTimeout:   15 * time.Second,
		ResponseHeaderTimeout: 20 * time.Second,
		IdleConnTimeout:       60 * time.Second,
	}
	client := &uaaAPIClient{
		bootstrap:    bootstrap,
		base:         base,
		backup:       strings.TrimRight(stringValue(request, "_uaa_api_backup"), "/"),
		loginName:    login,
		password:     password,
		usedViewIDs:  map[string]bool{},
		viewIDNovels: parseViewIDNovels(stringValue(request, "_uaa_api_viewid_novels")),
		guestOnly:    guestOnly,
		httpClient:   &http.Client{Transport: transport, Timeout: uaaAPIRequestTimeout},
	}
	// 熔断期内跳过线路发现：源站整片不可达时，探测只会再等 3s，页面白等
	if open, _ := lineCircuitOpen(); !open {
		client.initFailovers(ctx)
	}
	if guestOnly {
		// 游客模式：不登录、不采集会员 viewId，只抓 limit=游客 的章节。
		client.viewID = randomGuestViewID()
		request["_uaa_api_client"] = client
		log.Printf("uaa api ready guest mode base=%s failovers=%d", client.base, len(client.failovers))
		return client, nil
	}
	if err := client.loginShared(ctx); err != nil {
		return nil, &FatalError{Err: err}
	}
	// 登录前拿不到 startup 线路的情况（bootstrap 522 被切走）登录后重试一次。
	if open, _ := lineCircuitOpen(); !open {
		client.initFailovers(ctx)
	}
	request["_uaa_api_client"] = client
	log.Printf("uaa api ready user=%s base=%s failovers=%d", client.loginName, client.base, len(client.failovers))
	return client, nil
}

func parseViewIDNovels(raw string) []string {
	if strings.TrimSpace(raw) == "" {
		return uaaDefaultViewIDNovels
	}
	var novels []string
	for _, item := range strings.Split(raw, ",") {
		if item = strings.TrimSpace(item); item != "" {
			novels = append(novels, item)
		}
	}
	if len(novels) == 0 {
		return uaaDefaultViewIDNovels
	}
	return novels
}

// login 依次尝试当前线路、bootstrap 与备用线路；5xx/网络错误切换线路，业务错误直接返回。
//
// 每条线路单独限时（loginAttemptTimeout），不再共用 30s 请求超时：
// 源站整片挂掉时，7 条线路 × 30s 会让前端转圈几分钟，这里必须快速轮换、快速失败。
func (c *uaaAPIClient) login(ctx context.Context) error {
	if open, wait := lineCircuitOpen(); open {
		return fmt.Errorf("%w，请在 %s 后重试", ErrLinesUnavailable, wait.Round(time.Second))
	}
	ordered := make([]string, 0, 2+len(c.failovers))
	ordered = append(ordered, c.base, c.bootstrap)
	ordered = append(ordered, c.failovers...)

	seen := map[string]bool{}
	var lastErr error
	// 整轮预算：源站全挂时最多耗 12s 就返回，剩下的线路留给下一次（或熔断期后重试）
	deadline := time.Now().Add(loginRotationBudget)
	for _, endpoint := range ordered {
		endpoint = strings.TrimRight(endpoint, "/")
		if endpoint == "" || seen[endpoint] {
			continue
		}
		if remaining := time.Until(deadline); remaining <= 0 {
			log.Printf("uaa api rotate: 轮换预算用尽，剩余线路下次再试")
			lastErr = fmt.Errorf("uaa 线路轮换超时: %w", lastErr)
			break
		}
		seen[endpoint] = true
		attemptTimeout := loginAttemptTimeout
		if remaining := time.Until(deadline); remaining < attemptTimeout {
			attemptTimeout = remaining
		}
		attemptCtx, cancel := context.WithTimeout(ctx, attemptTimeout)
		err := c.loginOnce(attemptCtx, endpoint)
		cancel()
		if err == nil {
			markLinesUp()
			c.promoteBase(endpoint)
			return nil
		}
		if !isFailoverableError(err) {
			return err
		}
		lastErr = err
		log.Printf("uaa api rotate: %s 失败(%v)，切下一条线路", endpoint, err)
	}
	// 整池都失败：熔断一段时间，后续请求直接快速失败，不再让页面等满每一条线路
	markLinesDown()
	if lastErr == nil {
		lastErr = errors.New("uaa 线路全部不可达")
	}
	return fmt.Errorf("%w: %v", ErrLinesUnavailable, lastErr)
}

// ErrLinesUnavailable 表示「所有线路都连不上」：与账号无关，换账号也不会好，
// 上层（readapi）应据此立即失败，不要逐个账号重试。
var ErrLinesUnavailable = errors.New("uaa 线路全部不可达")

// 线路轮换的三条硬约束：单条最多等 6s、整轮最多 12s、整池失败后 45s 内直接拒绝。
const (
	loginAttemptTimeout = 6 * time.Second
	loginRotationBudget = 12 * time.Second
	startupProbeTimeout = 3 * time.Second
	linesDownCooldown   = 45 * time.Second
)

// lineCircuit 是进程级熔断：源站整体不可达时，避免每个请求都重新轮一遍 6 条线路。
var lineCircuit = struct {
	mu        sync.Mutex
	downUntil time.Time
}{}

func lineCircuitOpen() (bool, time.Duration) {
	lineCircuit.mu.Lock()
	defer lineCircuit.mu.Unlock()
	if time.Now().Before(lineCircuit.downUntil) {
		return true, time.Until(lineCircuit.downUntil)
	}
	return false, 0
}

func markLinesDown() {
	lineCircuit.mu.Lock()
	lineCircuit.downUntil = time.Now().Add(linesDownCooldown)
	lineCircuit.mu.Unlock()
	log.Printf("uaa api circuit open: 线路全部不可达，%s 内快速失败", linesDownCooldown)
}

func markLinesUp() {
	lineCircuit.mu.Lock()
	lineCircuit.downUntil = time.Time{}
	lineCircuit.mu.Unlock()
}

// promoteBase 把登录成功的线路提升为当前业务线路，并从备用池里去重。
func (c *uaaAPIClient) promoteBase(endpoint string) {
	if c.base != endpoint {
		log.Printf("uaa api base %s -> %s", c.base, endpoint)
		c.base = endpoint
	}
	if c.bootstrap != endpoint {
		log.Printf("uaa api login failover %s -> %s", c.bootstrap, endpoint)
		c.bootstrap = endpoint
	}
	kept := c.failovers[:0]
	for _, base := range c.failovers {
		if base != endpoint {
			kept = append(kept, base)
		}
	}
	c.failovers = kept
}

// uaaTokenStore 是进程级 token 缓存，按 loginName 分账号保存。
// 同一账号多任务共享 token、登录串行，避免互相顶号；不同账号互不影响。
type uaaTokenStore struct {
	mu      sync.Mutex
	entries map[string]tokenEntry
}

type tokenEntry struct {
	token  string
	userID string
}

var uaaSharedToken = &uaaTokenStore{entries: map[string]tokenEntry{}}

func (s *uaaTokenStore) entry(loginName string) (tokenEntry, bool) {
	if s.entries == nil {
		s.entries = map[string]tokenEntry{}
	}
	entry, ok := s.entries[loginName]
	return entry, ok
}

func (s *uaaTokenStore) put(loginName string, entry tokenEntry) {
	if s.entries == nil {
		s.entries = map[string]tokenEntry{}
	}
	s.entries[loginName] = entry
}

// loginShared 优先复用进程内同账号 token；没有才真正登录。
func (c *uaaAPIClient) loginShared(ctx context.Context) error {
	uaaSharedToken.mu.Lock()
	defer uaaSharedToken.mu.Unlock()
	if entry, ok := uaaSharedToken.entry(c.loginName); ok && entry.token != "" {
		c.token = entry.token
		c.userID = entry.userID
		if c.viewID == "" {
			c.viewID = c.userID
		}
		return nil
	}
	viewID := c.viewID
	if err := c.login(ctx); err != nil {
		return err
	}
	uaaSharedToken.put(c.loginName, tokenEntry{token: c.token, userID: c.userID})
	if viewID != "" {
		c.viewID = viewID
	}
	return nil
}

// ensureLogin 在业务接口返回“请先登录”时重新登录拿新 token。先看进程内同账号是否已有
// 别的任务/协程换好的 token；确实没有才登录，避免同账号并发顶号。
func (c *uaaAPIClient) ensureLogin(ctx context.Context, rejectedToken string) error {
	if c.loginName == "" || c.password == "" {
		return errors.New("缺少 UAA 登录账号或密码")
	}
	c.loginMu.Lock()
	defer c.loginMu.Unlock()
	if c.token != rejectedToken {
		return nil
	}
	uaaSharedToken.mu.Lock()
	if entry, ok := uaaSharedToken.entry(c.loginName); ok && entry.token != "" && entry.token != rejectedToken {
		c.token = entry.token
		c.userID = entry.userID
		if c.viewID == "" {
			c.viewID = c.userID
		}
		uaaSharedToken.mu.Unlock()
		log.Printf("uaa api adopt token from another task user=%s", c.loginName)
		return nil
	}
	viewID := c.viewID
	if err := c.login(ctx); err != nil {
		uaaSharedToken.mu.Unlock()
		return err
	}
	uaaSharedToken.put(c.loginName, tokenEntry{token: c.token, userID: c.userID})
	uaaSharedToken.mu.Unlock()
	if viewID != "" {
		c.viewID = viewID
	}
	log.Printf("uaa api relogin ok user=%s base=%s", c.loginName, c.base)
	return nil
}

func isFailoverableError(err error) bool {
	var statusErr uaaStatusError
	if errors.As(err, &statusErr) {
		return statusErr.StatusCode >= 500
	}
	var codeErr *uaaCodeError
	if errors.As(err, &codeErr) {
		return false
	}
	// 网络错误（断连、超时、DNS 等）都值得换线路重试。
	return true
}

type uaaStatusError struct {
	StatusCode int
	Body       string
}

func (e uaaStatusError) Error() string {
	return fmt.Sprintf("UAA API HTTP %d: %s", e.StatusCode, e.Body)
}

func (c *uaaAPIClient) loginOnce(ctx context.Context, endpoint string) error {
	form := url.Values{}
	form.Set("loginName", c.loginName)
	form.Set("password", c.password)
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, endpoint+uaaAPILoginPath, strings.NewReader(form.Encode()))
	if err != nil {
		return err
	}
	req.Header.Set("Content-Type", "application/x-www-form-urlencoded")
	req.Header.Set("User-Agent", uaaAPIUserAgent)
	resp, err := c.httpClient.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	body, _ := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return uaaStatusError{StatusCode: resp.StatusCode, Body: strings.TrimSpace(string(body))}
	}
	var envelope uaaAPIEnvelope
	if err := json.Unmarshal(body, &envelope); err != nil {
		return fmt.Errorf("UAA 登录响应解析失败: %w", err)
	}
	if envelope.Code != 0 || !strings.EqualFold(envelope.Result, "success") {
		return &uaaCodeError{Code: envelope.Code, Msg: envelope.message(), Path: uaaAPILoginPath}
	}
	var model struct {
		ID    string `json:"id"`
		Token string `json:"token"`
	}
	if err := json.Unmarshal(envelope.Model, &model); err != nil || model.Token == "" {
		return fmt.Errorf("UAA 登录响应缺少 token")
	}
	c.token = model.Token
	c.userID = strings.TrimSpace(model.ID)
	c.viewID = c.userID
	return nil
}

// initFailovers 组装备用线路：startup 下发的启用线路在前，已知线路兜底。
func (c *uaaAPIClient) initFailovers(ctx context.Context) {
	var ordered []string
	if c.base != "" {
		ordered = append(ordered, c.base)
	} else {
		ordered = append(ordered, c.bootstrap)
	}
	if c.backup != "" {
		ordered = append(ordered, c.backup)
	}
	ordered = append(ordered, c.startupEndpoints(ctx)...)
	ordered = append(ordered, uaaAPIKnownBases...)

	seen := map[string]bool{}
	c.failovers = nil
	for _, item := range ordered {
		item = strings.TrimRight(item, "/")
		if item == "" || seen[item] || item == c.base {
			continue
		}
		seen[item] = true
		c.failovers = append(c.failovers, item)
	}
	if c.base == "" && len(c.failovers) > 0 {
		c.base = c.failovers[0]
		c.failovers = c.failovers[1:]
	}
}

func (c *uaaAPIClient) startupEndpoints(ctx context.Context) []string {
	// 线路发现本身也要限时：bootstrap 卡住时不能把整个登录预算吃光（否则一条备用线路都试不到）
	probeCtx, cancel := context.WithTimeout(ctx, startupProbeTimeout)
	defer cancel()
	req, err := http.NewRequestWithContext(probeCtx, http.MethodGet, c.bootstrap+uaaAPIStartupPath, nil)
	if err != nil {
		return nil
	}
	req.Header.Set("User-Agent", uaaAPIUserAgent)
	resp, err := c.httpClient.Do(req)
	if err != nil {
		return nil
	}
	defer resp.Body.Close()
	body, _ := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	var envelope uaaAPIEnvelope
	if json.Unmarshal(body, &envelope) != nil || envelope.Code != 0 {
		return nil
	}
	var model struct {
		APIEndpointList []struct {
			URL       string `json:"url"`
			IsEnabled bool   `json:"isEnabled"`
		} `json:"apiEndpointList"`
	}
	if json.Unmarshal(envelope.Model, &model) != nil {
		return nil
	}
	var endpoints []string
	for _, endpoint := range model.APIEndpointList {
		if endpoint.IsEnabled && strings.HasPrefix(endpoint.URL, "http") {
			endpoints = append(endpoints, strings.TrimRight(endpoint.URL, "/"))
		}
	}
	return endpoints
}

// getModel 读取业务接口。backoffOnLoginRequired 为 true 时对 code=1 做 30–60s 退避重试
// （目录/列表等接口）；章节接口传 false，由调用方轮换 viewId 处理。
// getModel 读取业务接口。backoffOnLoginRequired 为 true 时对 code=1 做 30–60s 退避重试
// （目录/列表等接口）；章节接口传 false，由调用方轮换 viewId 处理。
//
// 478 只在「取正文」时才会被当作验证码闸门（见 getChapterModel）：按实测口径，
// 478 只会出现在大量获取正文的请求上，目录与简介不受影响，也不该因此把账号停掉。
func (c *uaaAPIClient) getModel(ctx context.Context, path string, out any, backoffOnLoginRequired bool) error {
	return c.doGetModel(ctx, path, out, backoffOnLoginRequired, false)
}

// getChapterModel 取正文专用：只有这条路径把 code=478 视为「需人工提交图形验证码」。
func (c *uaaAPIClient) getChapterModel(ctx context.Context, path string, out any, backoffOnLoginRequired bool) error {
	return c.doGetModel(ctx, path, out, backoffOnLoginRequired, true)
}

func (c *uaaAPIClient) doGetModel(ctx context.Context, path string, out any, backoffOnLoginRequired, captchaGate bool) error {
	const maxAttempts = 3
	reauthed := false
	for attempt := 1; attempt <= maxAttempts; attempt++ {
		usedToken := c.token
		envelope, status, raw, err := c.getEnvelope(ctx, path)
		if err != nil {
			return err
		}
		if status < 200 || status >= 300 {
			return uaaStatusError{StatusCode: status, Body: strings.TrimSpace(raw)}
		}
		// token 过期/被顶号的响应是 code=1 + “请先登录”。换 viewId 或退避都没用，
		// 必须重新登录后重放当前请求；每次调用最多重登一次，避免密码错误时死循环。
		if envelope.Code == 1 && strings.Contains(envelope.message(), "登录") && !reauthed && !c.guestOnly && c.loginName != "" {
			reauthed = true
			if loginErr := c.ensureLogin(ctx, usedToken); loginErr != nil {
				return &FatalError{Err: fmt.Errorf("登录已失效（%s），重新登录失败: %w", envelope.message(), loginErr)}
			}
			log.Printf("uaa api token rejected, relogin and retry path=%s", path)
			continue
		}
		if envelope.Code == 1 {
			if !backoffOnLoginRequired || attempt >= maxAttempts {
				return &uaaCodeError{Code: envelope.Code, Msg: envelope.message(), Path: path}
			}
			delay := time.Duration(30+rand.Intn(31)) * time.Second
			log.Printf("uaa api code=1, backoff=%s retry=%d/%d path=%s", delay, attempt, maxAttempts-1, path)
			if err := sleepAPIContext(ctx, delay); err != nil {
				return err
			}
			continue
		}
		if envelope.Code == 478 {
			if captchaGate {
				return errUAACaptchaRequired
			}
			// 目录/简介等非正文请求不应该撞到 478；真撞上了也按普通业务错误处理，
			// 绝不因此把账号标记为「待人工提交验证码」。
			log.Printf("uaa api unexpected 478 on non-chapter path=%s, treated as plain error", path)
			return &uaaCodeError{Code: envelope.Code, Msg: envelope.message(), Path: path}
		}
		if envelope.Code != 0 {
			return &uaaCodeError{Code: envelope.Code, Msg: envelope.message(), Path: path}
		}
		if out == nil {
			return nil
		}
		// 小说 ID 是 19 位整数，默认 float64 解码会丢失精度。
		decoder := json.NewDecoder(bytes.NewReader(envelope.Model))
		decoder.UseNumber()
		return decoder.Decode(out)
	}
	return &uaaCodeError{Code: 1, Path: path}
}

func (c *uaaAPIClient) getEnvelope(ctx context.Context, path string) (uaaAPIEnvelope, int, string, error) {
	bases := []string{c.base}
	bases = append(bases, c.failovers...)
	var lastStatus int
	var lastRaw string
	var lastErr error
	for i, base := range bases {
		envelope, status, raw, err := c.getEnvelopeOnce(ctx, base, path)
		if err == nil && status < 500 {
			if i > 0 && base != c.base {
				log.Printf("uaa api failover base %s -> %s path=%s", c.base, base, path)
				c.base = base
			}
			return envelope, status, raw, nil
		}
		if err != nil {
			lastErr = err
		} else {
			lastErr = uaaStatusError{StatusCode: status, Body: strings.TrimSpace(raw)}
		}
		lastStatus = status
		lastRaw = raw
		if ctx.Err() != nil {
			break
		}
	}
	return uaaAPIEnvelope{}, lastStatus, lastRaw, lastErr
}

func (c *uaaAPIClient) getEnvelopeOnce(ctx context.Context, base, path string) (uaaAPIEnvelope, int, string, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, base+path, nil)
	if err != nil {
		return uaaAPIEnvelope{}, 0, "", err
	}
	req.Header.Set("User-Agent", uaaAPIUserAgent)
	req.Header.Set("Accept", "application/json")
	if c.token != "" {
		req.Header.Set("token", c.token)
	}
	resp, err := c.httpClient.Do(req)
	if err != nil {
		return uaaAPIEnvelope{}, 0, "", err
	}
	defer resp.Body.Close()
	body, _ := io.ReadAll(io.LimitReader(resp.Body, 8<<20))
	var envelope uaaAPIEnvelope
	if err := json.Unmarshal(body, &envelope); err != nil {
		return uaaAPIEnvelope{}, resp.StatusCode, string(body), fmt.Errorf("UAA API 响应解析失败: %w", err)
	}
	return envelope, resp.StatusCode, string(body), nil
}

func sleepAPIContext(ctx context.Context, duration time.Duration) error {
	timer := time.NewTimer(duration)
	defer timer.Stop()
	select {
	case <-ctx.Done():
		return ctx.Err()
	case <-timer.C:
		return nil
	}
}
func (e uaaAPIEnvelope) message() string {
	if e.Msg == nil {
		return ""
	}
	return *e.Msg
}

func (c *uaaAPIClient) intro(ctx context.Context, novelID string) (uaaAPIIntro, error) {
	var intro uaaAPIIntro
	err := c.getModel(ctx, uaaAPIIntroPath+"?id="+url.QueryEscape(novelID), &intro, true)
	return intro, err
}

func (c *uaaAPIClient) searchNovels(ctx context.Context, query url.Values) (uaaAPIListPage, error) {
	var page uaaAPIListPage
	err := c.getModel(ctx, uaaAPISearchPath+"?"+query.Encode(), &page, true)
	return page, err
}

// userInfo 读取当前 token 对应账号的会员信息（会员到期时间 authTime）。
// 不走 code=1 退避：这是按钮触发的即时查询，失败要尽快把原因给到页面。
func (c *uaaAPIClient) userInfo(ctx context.Context) (uaaAPIUserInfo, error) {
	var info uaaAPIUserInfo
	err := c.getModel(ctx, uaaAPIUserInfoPath, &info, false)
	return info, err
}

func (c *uaaAPIClient) chapter(ctx context.Context, chapterID string) (uaaAPIChapter, error) {
	// 游客模式没有 token，也不轮换会员 viewId；每读 10 章换一个随机 viewId。
	if c.guestOnly {
		var chapter uaaAPIChapter
		path := fmt.Sprintf("%s?id=%s&viewId=%s", uaaAPIChapterPath, url.QueryEscape(chapterID), url.QueryEscape(c.currentViewID(ctx)))
		if err := c.getChapterModel(ctx, path, &chapter, false); err != nil {
			return chapter, err
		}
		c.noteChapterRead()
		return chapter, nil
	}
	// 章节配额按 viewId 计：会员 viewId 约 10 章后返回 478，code=1/3 表示当前 viewId
	// 无会员权限（新章节只认会员 id）。两者都换成池中下一个会员 id；token 始终保留。
	for attempt := 0; attempt <= uaaAPIMaxViewIDRotations; attempt++ {
		viewID := c.currentViewID(ctx)
		if viewID == "" {
			break
		}
		var chapter uaaAPIChapter
		path := fmt.Sprintf("%s?id=%s&viewId=%s", uaaAPIChapterPath, url.QueryEscape(chapterID), url.QueryEscape(viewID))
		err := c.getChapterModel(ctx, path, &chapter, false)
		if err == nil {
			return chapter, nil
		}
		if attempt == uaaAPIMaxViewIDRotations || !rotatableViewIDError(err) {
			return chapter, err
		}
		c.usedViewIDs[viewID] = true
		c.viewID = ""
		log.Printf("uaa api rotate viewId chapter=%s viewId=%s attempt=%d err=%v", chapterID, viewID, attempt+1, err)
	}
	return uaaAPIChapter{}, errUAACaptchaRequired
}

func rotatableViewIDError(err error) bool {
	if errors.Is(err, errUAACaptchaRequired) {
		return true
	}
	var codeErr *uaaCodeError
	if errors.As(err, &codeErr) {
		// “请先登录”是 token 问题，换 viewId 只会把池里的会员 id 白白烧掉。
		if codeErr.loginRequired() {
			return false
		}
		return codeErr.Code == 1 || codeErr.Code == 3
	}
	return false
}

// randomGuestViewID 生成 16 位随机 viewId，模拟游客；游客不消耗会员配额。
func randomGuestViewID() string {
	return strconv.FormatInt(1_000_000_000_000_000+rand.Int63n(9_000_000_000_000_000), 10)
}

// noteChapterRead 在游客模式每读满 10 章换一个随机 viewId，与会员 viewId 池无关。
func (c *uaaAPIClient) noteChapterRead() {
	if !c.guestOnly {
		return
	}
	c.guestReads++
	if c.guestReads < uaaAPIGuestViewIDChapterLimit {
		return
	}
	c.guestReads = 0
	previous := c.viewID
	c.viewID = randomGuestViewID()
	log.Printf("uaa api guest viewId rotated after %d chapters %s -> %s", uaaAPIGuestViewIDChapterLimit, previous, c.viewID)
}

// guestChapterMenu 判断章节是否对游客开放（catalog 里 limit=游客 且非会员/付费）。
func guestChapterMenu(item uaaAPIMenu) bool {
	if item.Member != 0 || item.VIP != 0 || item.Price > 0 {
		return false
	}
	switch strings.TrimSpace(item.Limit) {
	case "", "游客":
		return true
	default:
		return false
	}
}

func (c *uaaAPIClient) currentViewID(ctx context.Context) string {
	if c.guestOnly {
		if c.viewID == "" {
			c.viewID = randomGuestViewID()
		}
		return c.viewID
	}
	if c.viewID != "" {
		return c.viewID
	}
	if c.userID != "" && !c.usedViewIDs[c.userID] {
		c.viewID = c.userID
		return c.viewID
	}
	for {
		next := c.nextPoolViewID(ctx)
		if next == "" {
			return ""
		}
		if !c.usedViewIDs[next] {
			c.viewID = next
			return next
		}
	}
}

// nextPoolViewID 返回池中下一个未用过的会员 id；首次取用时从评论区采集。
func (c *uaaAPIClient) nextPoolViewID(ctx context.Context) string {
	for i := c.viewIDPoolIdx; i < len(c.viewIDPool); i++ {
		id := c.viewIDPool[i]
		if !c.usedViewIDs[id] {
			c.viewIDPoolIdx = i + 1
			return id
		}
	}
	c.viewIDPoolIdx = len(c.viewIDPool)
	if c.poolHarvested {
		return ""
	}
	if err := c.harvestViewIDs(ctx); err != nil {
		log.Printf("uaa api viewId harvest failed: %v", err)
		return ""
	}
	for i := c.viewIDPoolIdx; i < len(c.viewIDPool); i++ {
		id := c.viewIDPool[i]
		if !c.usedViewIDs[id] {
			c.viewIDPoolIdx = i + 1
			return id
		}
	}
	return ""
}

// harvestViewIDs 从配置书目的行评论里采集会员 id（评论数据含 memberId）。
func (c *uaaAPIClient) harvestViewIDs(ctx context.Context) error {
	c.poolHarvested = true
	known := map[string]bool{c.userID: true}
	for _, id := range c.viewIDPool {
		known[id] = true
	}
	harvested := 0
	for _, novelID := range c.viewIDNovels {
		for page := 1; page <= uaaAPICommentHarvestMaxPages; page++ {
			var model struct {
				TotalPage int `json:"totalPage"`
				Data      []struct {
					MemberID string `json:"memberId"`
				} `json:"data"`
			}
			path := fmt.Sprintf("%s?novelId=%s&page=%d&size=%d", uaaAPICommentsPath, url.QueryEscape(novelID), page, uaaAPICommentPageSize)
			if err := c.getModel(ctx, path, &model, true); err != nil {
				return err
			}
			for _, item := range model.Data {
				if item.MemberID != "" && !known[item.MemberID] {
					known[item.MemberID] = true
					c.viewIDPool = append(c.viewIDPool, item.MemberID)
					harvested++
				}
			}
			if len(model.Data) == 0 || (model.TotalPage > 0 && page >= model.TotalPage) {
				break
			}
		}
	}
	log.Printf("uaa api viewId pool harvested=%d total=%d", harvested, len(c.viewIDPool))
	return nil
}

func (c *uaaAPIClient) chapters(ctx context.Context, novelID string) ([]uaaAPIChapterRef, error) {
	var model struct {
		ChapterCount int          `json:"chapterCount"`
		Menus        []uaaAPIMenu `json:"menus"`
	}
	if err := c.getModel(ctx, uaaAPICatalogPath+"?id="+url.QueryEscape(novelID), &model, true); err != nil {
		return nil, err
	}
	refs := flattenChapterMenus(model.Menus, c.guestOnly)
	sort.SliceStable(refs, func(i, j int) bool { return refs[i].Sort < refs[j].Sort })
	return refs, nil
}

// flattenChapterMenus 把「卷(type=2) → 章节(type=1)」两层目录压平成章节列表，
// 同时把所在卷的信息挂到每个章节上。
//
// 2026-12-14 实测《赘婿的荣耀》：65 个卷节点 + 1995 个章节节点，每卷内部章号都从
// 「第1章」重新开始。旧实现只收 type==1，卷名和卷边界全丢，目录里出现 65 个「第1章」
// 且无法分卷展示。
func flattenChapterMenus(menus []uaaAPIMenu, guestOnly bool) []uaaAPIChapterRef {
	refs := make([]uaaAPIChapterRef, 0, len(menus))
	volumeNo := 0
	var walk func(items []uaaAPIMenu, volume uaaAPIVolume)
	walk = func(items []uaaAPIMenu, volume uaaAPIVolume) {
		for _, item := range items {
			current := volume
			// type=2：卷节点，作为上下文传给子章节（自身不进 refs）。
			if item.Type == 2 && item.ID != "" {
				volumeNo++
				current = uaaAPIVolume{ID: item.ID, No: volumeNo, Title: item.Title}
			}
			if item.Type == 1 && item.ID != "" {
				if !guestOnly || guestChapterMenu(item) {
					ref := uaaAPIChapterRef{
						ID: item.ID, Title: item.Title, Sort: item.Sort,
						OnlineTime: item.OnlineTime, Limit: item.Limit, Price: item.Price,
						PornRate: item.PornRate,
						Free:     chapterIsFree(item),
					}
					if current.ID != "" {
						ref.VolumeSourceID = current.ID
						ref.VolumeNo = current.No
						ref.VolumeTitle = current.Title
					}
					refs = append(refs, ref)
				}
			}
			if len(item.Children) > 0 {
				walk(item.Children, current)
			}
		}
	}
	walk(menus, uaaAPIVolume{})
	return refs
}

func uaaAPITarget(sourceURL, sourceID string) (novelID, chapterID string) {
	parsed, err := url.Parse(absoluteURL(BaseURL, sourceURL))
	if err == nil {
		id := parsed.Query().Get("id")
		switch parsed.Path {
		case "/novel/chapter":
			chapterID = id
		case "/novel/intro":
			novelID = id
		}
	}
	if novelID == "" && chapterID == "" && sourceID != "" {
		novelID = sourceID
	}
	return novelID, chapterID
}

// chapterChapterIsFree 判断目录节点是否为「免费章节」：非会员、非 VIP 且不需要付费。
// 与 guestChapterMenu 同口径（limit=游客/空），但这里不看任务级开关：
// 需求 3.1 起，单一任务里免费章用免费账户取、会员章用会员账户取。
func chapterIsFree(item uaaAPIMenu) bool {
	if item.Member != 0 || item.VIP != 0 || item.Price > 0 {
		return false
	}
	switch strings.TrimSpace(item.Limit) {
	case "", "游客":
		return true
	default:
		return false
	}
}

// AccountHasQuota 判断账户今天是否还有章节正文额度，用于**正式抓取前的选号预筛**。
//
//   - 未设置上限（DailyChapterLimit<=0）→ 不限额度，始终算有额度（后端不计数）；
//   - TodayRemaining > 0 → 还有剩余；
//   - TodayRemaining == 0 → 今日已用尽，不该再拿它去发 reserve/正文请求；
//   - TodayRemaining < 0 → 后端明确「不限」，同样算有额度。
//
// 预筛只是「少撞一次后端」，真正是否超发仍以 reserve 结果为准：预筛快照可能被
// 其它任务并发改动，所以 reserve 失败时还要换号重试（见 fetchChapterWithPool）。
func AccountHasQuota(account model.AccountItem) bool {
	if account.ID <= 0 {
		return false
	}
	if account.DailyChapterLimit <= 0 {
		return true
	}
	return account.TodayRemaining != 0
}

// consumeChapterQuota 在本地账户池快照里扣掉 1 章剩余额度。
//
// 后端 reserve 已经真实 +1，但 request 里的池是任务开始时的快照；不同步扣减的话，
// 同一本书后面的章节仍会认为这个号「还有额度」，预筛形同失效，最后只能靠 reserve
// 失败来兜底（正是这次要修掉的「用完了还在逐章撞」）。
func consumeChapterQuota(request map[string]any, accountID int64) {
	if accountID <= 0 {
		return
	}
	adjust := func(account model.AccountItem) model.AccountItem {
		if account.DailyChapterLimit > 0 && account.TodayRemaining > 0 {
			account.TodayRemaining--
			account.TodayUsed++
		}
		return account
	}
	for _, key := range []string{"_uaa_member_accounts", "_uaa_free_accounts", "_uaa_accounts"} {
		accounts, ok := request[key].([]model.AccountItem)
		if !ok {
			continue
		}
		for index := range accounts {
			if accounts[index].ID == accountID {
				accounts[index] = adjust(accounts[index])
			}
		}
		request[key] = accounts
	}
	// 当前账号也同步：reserve/release 钩子和日志都读 request 里的 _uaa_account 副本。
	if current, ok := request["_uaa_account"].(model.AccountItem); ok && current.ID == accountID {
		request["_uaa_account"] = adjust(current)
	}
}

// markAccountQuotaExhausted 把当前会员号标记为「今日额度已用尽」，从后续选号中剔除。
// 只影响本次任务内的内存视图，不写库——库里的用量由后端 reserve 计数负责。
func markAccountQuotaExhausted(request map[string]any, client *uaaAPIClient) {
	accountID := int64Value(request["_uaa_account_id"])
	if accountID <= 0 {
		return
	}
	addExhaustedAccount(request, accountID)
	pruneMemberAccounts(request, accountID)
	log.Printf("uaa api member account daily quota exhausted account=%v token=%t",
		request["_uaa_account_label"], client != nil && client.token != "")
}

// 额度用尽标记按「任务」隔离存放，不再用进程级全局 map。
//
// 旧实现是 `var dailyExhausted = map[int64]bool{}`，问题有三：
//  1. 跨任务串味：任务 A 判定某号用尽后，任务 B 也会跳过它（同一进程内长期不恢复）；
//  2. 不清理：账号次日恢复额度后，只要 worker 没重启就永远认为它用尽；
//  3. 并发不安全：多任务并发时对同一个 map 读写会 panic。
//
// 现在标记存在 request 的 `_uaa_exhausted_accounts` 里（map[int64]bool），
// 生命周期跟任务请求一致，任务结束即随 request 释放。
const exhaustedAccountsKey = "_uaa_exhausted_accounts"

func exhaustedAccounts(request map[string]any) map[int64]bool {
	if existing, ok := request[exhaustedAccountsKey].(map[int64]bool); ok && existing != nil {
		return existing
	}
	created := map[int64]bool{}
	request[exhaustedAccountsKey] = created
	return created
}

func addExhaustedAccount(request map[string]any, accountID int64) {
	if accountID <= 0 {
		return
	}
	exhaustedAccounts(request)[accountID] = true
}

func isAccountExhausted(request map[string]any, accountID int64) bool {
	if accountID <= 0 {
		return false
	}
	return exhaustedAccounts(request)[accountID]
}

// ClearExhaustedAccounts 清除本次 request 上的「额度已用尽」标记。
//
// 供 pipeline 在开始处理一本书（或一次详情）前调用：同一 request 会被多本书复用，
// 上一本书里判死的账号到下一本书必须重新按真实额度去试，否则账号次日恢复额度后，
// worker 只要没重启就会一直跳过它。
func ClearExhaustedAccounts(request map[string]any) {
	if request == nil {
		return
	}
	delete(request, exhaustedAccountsKey)
}

// disableAccountForTask 把撞到 478 的账号从本次任务的候选池里彻底剔除。
//
// 478 只是「这一个账号」需要人工验证，其他账号必须继续采集：剔除后 selectAccount /
// memberAccountsUsable 都选不到它，会员章会用别的会员号，免费章继续用免费号。
func disableAccountForTask(request map[string]any, accountID int64) {
	if accountID <= 0 {
		return
	}
	for _, key := range []string{"_uaa_member_accounts", "_uaa_free_accounts", "_uaa_accounts"} {
		accounts, ok := request[key].([]model.AccountItem)
		if !ok {
			continue
		}
		kept := make([]model.AccountItem, 0, len(accounts))
		for _, item := range accounts {
			if item.ID == accountID {
				continue
			}
			kept = append(kept, item)
		}
		request[key] = kept
	}
	log.Printf("uaa api account disabled after 478 account=%v site=%v",
		request["_uaa_account_label"], request["_site_code"])
}

// currentAccountID 取当前账号 id。
func currentAccountID(request map[string]any) int64 {
	return int64Value(request["_uaa_account_id"])
}

// dailyExhausted 已移除：额度标记改为 request 级（见 exhaustedAccountsKey），
// 避免跨任务串味、账号次日恢复后不生效、以及并发读写 panic。

// pruneMemberAccounts 从会员池里去掉已用尽的号，让 selectAccount / memberAccountsUsable 立刻生效。
func pruneMemberAccounts(request map[string]any, accountID int64) {
	accounts, ok := request["_uaa_member_accounts"].([]model.AccountItem)
	if !ok {
		return
	}
	kept := make([]model.AccountItem, 0, len(accounts))
	for _, account := range accounts {
		if account.ID == accountID {
			continue
		}
		kept = append(kept, account)
	}
	request["_uaa_member_accounts"] = kept
}

func int64Value(value any) int64 {
	switch typed := value.(type) {
	case int64:
		return typed
	case int:
		return int64(typed)
	case float64:
		return int64(typed)
	default:
		return 0
	}
}

// accountsForKind 返回同类账号池的**全部**账号（不过滤 478/额度），供 478 换号重试逐个尝试：
// free=true 取免费池，否则取会员池。是否可用由调用方逐个检查。
func accountsForKind(request map[string]any, free bool) []model.AccountItem {
	key := "_uaa_member_accounts"
	if free {
		key = "_uaa_free_accounts"
	}
	accounts, _ := request[key].([]model.AccountItem)
	return accounts
}

// selectAccount 按章节属性在账户池里选号：
//   - 免费章 → 免费账户池（有免费号就用免费号，省会员额度）；
//   - 会员章 → 会员账户池（会员号才有权限，免费号只会拿到占位正文）；
//   - 跳过「撞过 478 还没人工提交验证码」、本次任务内已判定用尽、以及今日剩余额度为 0 的号。
//
// 选不到返回 false，调用方据此跳过该章或给出明确错误。
func selectAccount(request map[string]any, free bool, exclude map[int64]bool) (model.AccountItem, bool) {
	key := "_uaa_member_accounts"
	if free {
		key = "_uaa_free_accounts"
	}
	accounts, _ := request[key].([]model.AccountItem)
	for _, account := range accounts {
		if account.ID <= 0 || account.CaptchaRequired {
			continue
		}
		if exclude != nil && exclude[account.ID] {
			continue
		}
		if isAccountExhausted(request, account.ID) || !AccountHasQuota(account) {
			continue
		}
		return account, true
	}
	return model.AccountItem{}, false
}

// memberAccountsUsable 返回「可自动使用」的会员账户：没撞 478、本次任务里还没确认额度用尽、
// 且账户池里的今日剩余额度不为 0。
//
// 额度判断有两条来源：
//  1. 后端账户池下发的 todayRemaining（正式抓取前预筛，见 AccountHasQuota）——
//     额度已用尽的号直接不进候选，不再逐章发 reserve 白撞一次后端；
//  2. 本次任务内 reserve 返回「用尽」后立刻记入 request（exhaustedAccounts + pruneMemberAccounts）。
func memberAccountsUsable(request map[string]any) []model.AccountItem {
	accounts, _ := request["_uaa_member_accounts"].([]model.AccountItem)
	usable := make([]model.AccountItem, 0, len(accounts))
	for _, account := range accounts {
		if account.ID <= 0 || account.CaptchaRequired || isAccountExhausted(request, account.ID) {
			continue
		}
		if !AccountHasQuota(account) {
			continue
		}
		usable = append(usable, account)
	}
	return usable
}

// hasMemberAccounts 判断任务是否持有会员账户（没有就只能采免费章节）。
func hasMemberAccounts(request map[string]any) bool {
	accounts, _ := request["_uaa_member_accounts"].([]model.AccountItem)
	return len(accounts) > 0
}

// switchAccount 把 request 里的当前账号换成 target，并让后续章节请求用新账号登录。
// 同一账号重复调用是空操作，不会无谓地重建连接。
//
// 注意：client 是调用方在进入 ParseDetailAPI 前构造好的（此时 _uaa_api_client 已存在于 request 里），
// 所以这里必须就地改写 client 的登录凭据并清空 token，光删 request 里的缓存对本次解析无效。
func switchAccount(ctx context.Context, request map[string]any, client *uaaAPIClient, target model.AccountItem) error {
	if target.ID <= 0 {
		return nil
	}
	if current, ok := request["_uaa_account"].(model.AccountItem); ok && current.ID == target.ID {
		return nil
	}
	request["_uaa_account"] = target
	request["_uaa_account_id"] = target.ID
	request["_uaa_account_label"] = target.Label
	request["_uaa_api_login"] = target.LoginName
	request["_uaa_api_password"] = target.Password
	delete(request, "_uaa_api_client")
	if client != nil {
		client.loginName = target.LoginName
		client.password = target.Password
		client.token = ""
		client.userID = ""
		// viewId 池跟账号绑定：换号必须重置，否则会拿上一个号的 viewId 去请求。
		client.viewID = ""
		client.usedViewIDs = map[string]bool{}
		client.viewIDPool = nil
		client.viewIDPoolIdx = 0
		client.poolHarvested = false
	}
	log.Printf("uaa api switch account site=%s to=%s member=%t",
		stringValue(request, "_site_code"), target.Label, target.Member)
	return nil
}

// chapterAccountPolicy 决定「取这一章」时按什么顺序挑账户。
//
// 需求（2026-12-09）：正式抓取前先判「这一章是不是会员章」+「对应账户还有没有额度」，
// 再决定用哪个号，而不是先按账户顺序抓、额度用完就跳过这一章换下一个号抓下一章。
type chapterAccountPolicy int

const (
	// chapterPolicyMemberOnly 会员章：只用会员号（免费号读会员章只会拿到占位正文）。
	chapterPolicyMemberOnly chapterAccountPolicy = iota
	// chapterPolicyFreeFirst 免费章：免费号优先（省会员额度），免费号全都没额度时用会员号兜底。
	chapterPolicyFreeFirst
	// chapterPolicyAnyFirst 章节属性未知（只有 chapterId、拿不到目录）：会员号优先，免费号兜底。
	chapterPolicyAnyFirst
)

// errNoChapterAccount 表示按章节属性 + 额度预筛后没有任何可用账户。
//
// 与「所有候选号都试过但失败」区分开：前者一个请求都没发，可以直接整批跳过；
// 后者带具体错误（额度/478）交给调用方决定是跳章还是暂停任务。
var errNoChapterAccount = errors.New("no usable uaa account for chapter")

// ChooseTaskAccount 在任务启动和整本重试时使用相同的权限和调度规则。
func ChooseTaskAccount(ctx context.Context, request map[string]any, tried map[int64]bool) (model.AccountItem, bool, error) {
	return nextChapterAccount(ctx, request, chapterPolicyAnyFirst, tried)
}

func readWithAccount(ctx context.Context, request map[string]any, fn uaaschedule.ReadFunc) error {
	if session, _ := request["_uaa_schedule"].(*uaaschedule.Task); session != nil {
		return session.Read(ctx, currentAccountID(request), fn)
	}
	if err := waitBeforeChapterRead(ctx, request); err != nil {
		return err
	}
	return fn(ctx)
}

// nextChapterAccount 按策略返回下一个可用账户：跳过已试过、已用尽、待验证码、无额度的号。
func nextChapterAccount(ctx context.Context, request map[string]any, policy chapterAccountPolicy, tried map[int64]bool) (model.AccountItem, bool, error) {
	order := []bool{false}
	switch policy {
	case chapterPolicyFreeFirst:
		order = []bool{true, false}
	case chapterPolicyAnyFirst:
		order = []bool{false, true}
	}
	for _, free := range order {
		var eligible []model.AccountItem
		for _, account := range accountsForKind(request, free) {
			if account.ID <= 0 || account.CaptchaRequired || tried[account.ID] {
				continue
			}
			if isAccountExhausted(request, account.ID) || !AccountHasQuota(account) {
				continue
			}
			eligible = append(eligible, account)
		}
		if len(eligible) == 0 {
			continue
		}
		if session, _ := request["_uaa_schedule"].(*uaaschedule.Task); session != nil {
			chosen, err := session.Choose(ctx, eligible)
			return chosen, err == nil, err
		}
		return eligible[0], true, nil
	}
	return model.AccountItem{}, false, nil
}

// fetchChapterWithPool 取单章正文：换号只换账户、**不换章节**。
//
// 旧实现（问题 2 的根因）：账户按顺序试，某个号额度用完就跳过**这一章**，
// 再用下一个号抓**下一章**——结果额度刚好够的章节被整批漏采，且跳章原因和真实额度状态对不上。
//
// 新实现：
//  1. 每次尝试前按策略重选一个「符合章节属性且还有额度」的号（预筛）；
//  2. reserve 返回额度用尽 / 正文返回额度或占位错误 / 撞 478 → 标记该号不可用，
//     换下一个候选号**重试同一章**；
//  3. 候选号全部耗尽才返回错误，由调用方决定「跳过本章」还是「暂停任务」。
func (a *Adapter) fetchChapterWithPool(ctx context.Context, request map[string]any, client *uaaAPIClient,
	chapterRef uaaAPIChapterRef, policy chapterAccountPolicy, options ParseDetailOptions) (uaaAPIChapter, error) {
	tried := map[int64]bool{}
	triedAny := false
	var lastErr error
	for {
		var account model.AccountItem
		switched := false
		if !client.guestOnly {
			next, ok, err := nextChapterAccount(ctx, request, policy, tried)
			if err != nil {
				return uaaAPIChapter{}, err
			}
			if !ok {
				if triedAny && lastErr != nil {
					return uaaAPIChapter{}, lastErr
				}
				return uaaAPIChapter{}, errNoChapterAccount
			}
			account = next
			tried[account.ID] = true
			if current, ok := request["_uaa_account"].(model.AccountItem); !ok || current.ID != account.ID {
				switched = true
			}
			if err := switchAccount(ctx, request, client, account); err != nil {
				log.Printf("uaa api switch account for chapter failed account=%s err=%v", account.Label, err)
				lastErr = err
				triedAny = true
				continue
			}
		}
		var chapter uaaAPIChapter
		var attempted, loginFailed bool
		err := readWithAccount(ctx, request, func(readCtx context.Context) error {
			if options.ReserveChapter != nil {
				if err := options.ReserveChapter(readCtx); err != nil {
					return err
				}
			}
			if switched {
				if err := client.loginShared(readCtx); err != nil {
					loginFailed = true
					return err
				}
			}
			attempted = true
			var readErr error
			chapter, readErr = client.chapter(readCtx, chapterRef.ID)
			return readErr
		})
		if !attempted && !loginFailed {
			if IsDailyQuotaError(err) && !client.guestOnly {
				markAccountQuotaExhausted(request, client)
				lastErr = err
				triedAny = true
				continue
			}
			return uaaAPIChapter{}, err
		}
		triedAny = true
		if err == nil {
			if !client.guestOnly {
				consumeChapterQuota(request, account.ID)
			}
			return chapter, nil
		}
		// 每日额度（478）表示 UAA 已真实消耗，按口径保留；其余失败退回预留。
		if options.ReleaseChapter != nil && (loginFailed || !IsQuotaError(err)) {
			refundCtx, cancel := context.WithTimeout(context.WithoutCancel(ctx), 5*time.Second)
			options.ReleaseChapter(refundCtx)
			cancel()
		}
		lastErr = err
		if loginFailed {
			continue
		}
		if client.guestOnly {
			return uaaAPIChapter{}, err
		}
		if IsCaptchaRequired(err) {
			// 只停用撞到的这个号，换下一个号重试本章。
			if report, ok := request["_uaa_usage"].(func(model.AccountItem, string)); ok {
				report(account, "VERIFICATION_REQUIRED")
			}
			disableAccountForTask(request, account.ID)
			continue
		}
		if IsQuotaError(err) || IsDailyQuotaError(err) {
			// 正文拿不到（额度/占位）：这个号今天不能再用了，换号重试本章。
			markAccountQuotaExhausted(request, client)
			continue
		}
		return uaaAPIChapter{}, err
	}
}

// resolveChapterPolicy 为「单章 / 重试单章」任务判定章节属性与选号策略。
//
// 重试任务的 startUrl 往往只有 chapterId（/novel/chapter?id=xxx），默认拿不到目录；
// 这时用任务 options 里的 recrawlArticleSourceId 回查一次目录（目录不占额度），
// 按目录里的 member/vip/price/limit 判定是不是会员章。拿不到目录时按「会员号优先」处理，
// 避免用免费号去取付费章、只拿到占位正文还白白消耗一次请求。
func (a *Adapter) resolveChapterPolicy(ctx context.Context, client *uaaAPIClient, request map[string]any,
	novelID, chapterID string) (uaaAPIChapterRef, chapterAccountPolicy) {
	ref := uaaAPIChapterRef{ID: chapterID}
	lookup := firstNonEmpty(novelID, recrawlNovelID(request))
	if lookup == "" {
		return ref, chapterPolicyAnyFirst
	}
	refs, err := client.chapters(ctx, lookup)
	if err != nil {
		log.Printf("uaa api chapter menu lookup failed novel=%s chapter=%s err=%v", lookup, chapterID, err)
		return ref, chapterPolicyAnyFirst
	}
	for _, item := range refs {
		if item.ID != chapterID {
			continue
		}
		if item.Free {
			return item, chapterPolicyFreeFirst
		}
		return item, chapterPolicyMemberOnly
	}
	return ref, chapterPolicyAnyFirst
}

// recrawlNovelID 从任务 options 里取所属 novelId（重试单章时 startUrl 只有 chapterId）。
func recrawlNovelID(request map[string]any) string {
	options := mapValue(request, "options")
	return firstNonEmpty(stringValue(options, "recrawlArticleSourceId"), stringValue(options, "novelId"))
}

// allAccountsQuotaExhausted 判断账户池里所有可用账户是否都已无今日额度。
//
// 用于整本详情开始前的任务级预判：号全部用尽时直接以 DAILY_QUOTA_EXHAUSTED 暂停任务
// （次日 00:05 自动恢复），而不是逐章跳过、最后「任务成功但一章没入库」。
func allAccountsQuotaExhausted(request map[string]any) bool {
	total := 0
	for _, free := range []bool{true, false} {
		for _, account := range accountsForKind(request, free) {
			if account.ID <= 0 || account.CaptchaRequired {
				continue
			}
			total++
			if AccountHasQuota(account) {
				return false
			}
		}
	}
	return total > 0
}

// 额度不足时立即停止遍历，交给 pipeline 保存已采章节后暂停，不推进本书断点。
const quotaPauseKey = "_uaa_member_quota_pause"

// TakeMemberQuotaPause 取出并清除当前书的待补采位置。
// 返回非空字符串表示需要暂停，内容是给用户看的简短原因。
func TakeMemberQuotaPause(request map[string]any) string {
	if request == nil {
		return ""
	}
	message, _ := request[quotaPauseKey].(string)
	delete(request, quotaPauseKey)
	return message
}

func markMemberQuotaPause(request map[string]any, chapter uaaAPIChapterRef, index, total int) {
	request[quotaPauseKey] = fmt.Sprintf("本书已处理 %d/%d，待补采目录第 %d 章《%s》", index, total, index+1, chapter.Title)
}

// ParseDetailAPI 处理详情：
//
//   - 需求 3.2：额度（ReserveChapter）只在「取正文」这一步校验。目录、简介、封面下载、
//     账户状态、改密等都不占额度——所以封面必须在预留之前拉取。
//   - 需求 3.1：单章路径按目录里的会员属性选号（会员章用会员号，免费章优先免费号）。
//   - 2026-12-09：重试/单章任务先判「这章是不是会员章」，再选「还有今日额度的号」；
//     取正文失败只换号重试**本章**，不再「号用完就跳过这一章、换号抓下一章」。
func (a *Adapter) ParseDetailAPI(ctx context.Context, ref model.DetailRef, client *uaaAPIClient, request map[string]any, options ParseDetailOptions) ([]model.Article, error) {
	// 每本书开始前清掉上一次留下的「额度用尽待暂停」标记，避免串到下一本。
	delete(request, quotaPauseKey)
	novelID, chapterID := uaaAPITarget(ref.SourceURL, ref.SourceID)
	if chapterID != "" {
		// 封面先拉：它不消耗额度，也不该在额度预留之后占用时间。
		coverURL, coverData := a.fetchChapterCover(ctx, client, options, novelID)
		chapterRef, policy := a.resolveChapterPolicy(ctx, client, request, novelID, chapterID)
		if HasChapterPool(request) && !client.guestOnly {
			var result []model.Article
			book := bookPool{task: request["_uaa_schedule"].(*uaaschedule.Task), request: request,
				refs: []uaaAPIChapterRef{chapterRef}, singlePolicy: policy}
			book.commit = func(_ int, chapter uaaAPIChapter) (bool, error) {
				if coverURL == "" {
					coverURL, coverData = a.fetchChapterCover(ctx, client, options, firstNonEmpty(novelID, chapter.NovelID))
				}
				var err error
				result, err = a.buildAPIChapterArticle(ref, chapter, options, coverURL, coverData)
				return err == nil, err
			}
			runErr := book.run(ctx)
			return result, runErr
		}
		chapter, err := a.fetchChapterWithPool(ctx, request, client, chapterRef, policy, options)
		if err != nil {
			// 游客模式下目标章节是会员章：跳过，不算任务失败。
			if client.guestOnly && isLoginRequiredError(err) {
				log.Printf("uaa api guest chapter skipped (login required) chapter=%s", chapterID)
				return []model.Article{}, nil
			}
			if errors.Is(err, errNoChapterAccount) {
				if policy == chapterPolicyMemberOnly {
					return nil, fmt.Errorf("%w: 没有可用（有额度）的会员账户", ErrMemberQuotaExhausted)
				}
				return nil, fmt.Errorf("%w: 没有符合章节属性且今日仍有额度的 UAA 账户", ErrDailyQuotaExhausted)
			}
			return nil, markCaptchaRequired(err)
		}
		// 占位/空内容不算"拿到正文"：退回额度（buildAPIChapterArticle 对空正文返回空切片）
		if !hasAPIChapterContent(chapter) {
			if options.ReleaseChapter != nil {
				options.ReleaseChapter(ctx)
			}
			return []model.Article{}, nil
		}
		// 单章路径的封面在上面的 intro 里已拉过；这里只在 novelId 来自响应时补拉一次。
		if coverURL == "" {
			coverURL, coverData = a.fetchChapterCover(ctx, client, options, firstNonEmpty(novelID, chapter.NovelID))
		}
		return a.buildAPIChapterArticle(ref, chapter, options, coverURL, coverData)
	}
	if novelID == "" {
		return nil, fmt.Errorf("UAA API 无法从链接解析 novelId: %s", ref.SourceURL)
	}
	introStart := time.Now()
	intro, err := client.intro(ctx, novelID)
	if err != nil {
		return nil, err
	}
	catalogStart := time.Now()
	chapterRefs, err := client.chapters(ctx, novelID)
	log.Printf("uaa novel=%s intro=%v catalog=%v", novelID, catalogStart.Sub(introStart), time.Since(catalogStart))
	if err != nil {
		return nil, err
	}
	if len(chapterRefs) == 0 {
		// 游客模式下整本都是会员章（目录里没有 limit=游客 的章节）时跳过，不算失败。
		if client.guestOnly {
			log.Printf("uaa api guest novel skipped (no guest chapters) novelId=%s", novelID)
			return []model.Article{}, nil
		}
		return nil, fmt.Errorf("UAA API 目录为空: novelId=%s", novelID)
	}

	ref.SourceID = novelID
	if ref.SourceURL == "" {
		ref.SourceURL = BaseURL + "/novel/intro?id=" + novelID
	}
	novelTitle := firstNonEmpty(intro.Title, ref.Title)
	author := firstNonEmpty(intro.Authors, ref.Author)
	introText := firstNonEmpty(intro.Brief, intro.Description, ref.Intro)
	category := firstNonEmpty(anyFirstString(intro.Categories), ref.Category)
	tags := anyStringList(intro.Tags)
	if len(tags) == 0 {
		tags = ref.Tags
	}
	coverURL := uaaAPICoverURL(intro, "")
	var coverData CoverData
	if coverURL != "" && options.DownloadCover != nil {
		data, dlErr := options.DownloadCover(coverURL)
		if dlErr != nil {
			// 封面失败只记日志，不阻断正文入库；后续重爬会再试。
			log.Printf("uaa api cover download failed url=%s err=%v", coverURL, dlErr)
		} else {
			coverData = data
		}
	}

	saveIncrementally := options.SaveChapter != nil
	var summary ArticleSummary
	if saveIncrementally && options.ArticleSummary != nil {
		summary, _ = options.ArticleSummary(SiteCode, novelID)
	}
	// 后端下发的「已有正文的章节」白名单：只有这些可以跳过。
	// 手动同步目录 / 按需阅读留下的 PENDING 空壳不在白名单里，会重新抓正文补齐。
	// 没有该字段时退回旧的 summary 全量章节（保持兼容）。
	existingIDs := existingChapterSourceIDs(summary)
	if saveIncrementally && options.ReadyChapters != nil {
		existingIDs = options.ReadyChapters(novelID, novelTitle, author)
	} else if ids, ok := request["_uaa_existing_content_ids"].([]string); ok {
		existingIDs = make(map[string]bool, len(ids))
		for _, id := range ids {
			if id != "" {
				existingIDs[id] = true
			}
		}
	}
	existingWordCount := summary.WordCount
	existingContentHash := summary.ContentHash

	if options.ChapterProgress != nil {
		options.ChapterProgress(ref, novelTitle, len(chapterRefs), 0, 0, "")
	}

	// 目录序号：UAA 有分卷时每卷内部的章号都从「第1章」重新开始，直接拿目录 sort
	// 当 chapterNo 会出现大量重号（实测《赘婿的荣耀》：65 卷 → 65 个「第1章」，
	// 且 chapter_no 从 2 开始、中间留 69 个空号）。这里统一改成「按目录顺序 1..N」，
	// 卷信息单独通过 VolumeNo/VolumeTitle 下发，章号因此全书唯一、连续。
	seqOf := chapterSequence(chapterRefs)
	// 已有正文的章节会被增量逻辑跳过（不重抓），卷字段就永远写不进去；
	// 这里先把整批卷信息回填给后端，保证存量书也能按卷展示。
	backfillChapterVolumes(options, ref.SiteCode, novelID, chapterRefs, !client.guestOnly)

	chapters := make([]model.Chapter, 0)
	chapterHashes := make([]string, 0)
	totalWordCount := 0
	// 已经确认「没有会员账户」：会员章直接跳过，只采免费章节（需求 3.1 的「只采集免费章节」）。
	memberSkipped := 0
	// rootRef 用于跳过回调：整本路径在下面会改写 ref.SourceID/SourceURL，回调要传改写后的值。
	rootRef := ref
	skip := func(chapterRef uaaAPIChapterRef, done int, reason string) {
		if !chapterRef.Free {
			memberSkipped++
		}
		log.Printf("uaa api chapter skipped reason=%s site=%s novel=%s chapter=%s title=%q done=%d/%d account=%v",
			reason, SiteCode, novelID, chapterRef.ID, chapterRef.Title, done, len(chapterRefs),
			request["_uaa_account_label"])
		// 进度条语义不变（done 含跳过），但额外发一条「跳过」事件，界面不再把它当已入库。
		if options.ChapterProgress != nil {
			options.ChapterProgress(rootRef, novelTitle, len(chapterRefs), done, done, chapterRef.Title)
		}
		if options.ChapterSkipped != nil {
			options.ChapterSkipped(rootRef, novelTitle, len(chapterRefs), done, done, chapterRef.Title, reason)
		}
	}
	pending := 0
	pendingMember := 0
	for _, item := range chapterRefs {
		if saveIncrementally && existingIDs[item.ID] {
			continue
		}
		pending++
		if !item.Free {
			pendingMember++
		}
	}
	// 任务级预判：本次还有章节要抓、但所有账户今日额度都已用尽时直接暂停任务
	// （次日 00:05 自动恢复）。
	//
	// 必须**暂停**而不是逐章跳过：跳过会让任务把剩下的书全部「成功跳过」跑完，
	// 看起来任务正常结束，实际每本都缺章，还得等到第二天人工发现（2026-12-09）。
	if !client.guestOnly && pending > 0 && allAccountsQuotaExhausted(request) {
		return nil, fmt.Errorf("%w: 所有 UAA 账户今日章节额度已用尽", ErrDailyQuotaExhausted)
	}
	// 只剩会员章且会员额度已耗尽时，直接暂停，避免重新遍历整本目录。
	memberQuotaDead := !client.guestOnly && hasMemberAccounts(request) && len(memberAccountsUsable(request)) == 0
	if memberQuotaDead && pendingMember > 0 && pendingMember == pending {
		return nil, fmt.Errorf("%w: 本书待抓的 %d 章全部是会员章，会员账户今日额度已用尽",
			ErrMemberQuotaExhausted, pendingMember)
	}
	if HasChapterPool(request) && !client.guestOnly && saveIncrementally {
		book := bookPool{task: request["_uaa_schedule"].(*uaaschedule.Task), request: request,
			refs: chapterRefs, ready: existingIDs}
		if options.ReadyChapters != nil {
			book.recheck = func() map[string]bool { return options.ReadyChapters(novelID, novelTitle, author) }
		}
		book.skip = func(i int, reason string) {
			if !chapterRefs[i].Free {
				memberSkipped++
			}
			if options.ChapterSkipped != nil {
				options.ChapterSkipped(rootRef, novelTitle, len(chapterRefs), i+1, i+1, chapterRefs[i].Title, reason)
			}
		}
		book.progress = func(done int) {
			if options.ChapterProgress != nil {
				options.ChapterProgress(rootRef, novelTitle, len(chapterRefs), done, done, chapterRefs[done-1].Title)
			}
		}
		hashes := make([]string, len(chapterRefs))
		book.commit = func(i int, data uaaAPIChapter) (bool, error) {
			chapter := buildAPIChapterWithImages(chapterRefs[i], data, seqOf[i], author, options.DownloadCover)
			chapter.SourceSeq = seqOf[i]
			short, _ := request["_uaa_filtered"].(func(model.Chapter) bool)
			filtered := short != nil && short(chapter)
			if !filtered {
				totalWordCount += htmltext.WordCount(chapter.ContentText)
				hashes[i] = chapter.ContentHash
				chapterHashes = chapterHashes[:0]
				for _, hash := range hashes {
					if hash != "" {
						chapterHashes = append(chapterHashes, hash)
					}
				}
			}
			header := a.BuildParentArticle(ref, novelTitle, author, category, introText, coverURL, coverData, tags, len(chapterRefs), true)
			header.WordCount = existingWordCount + totalWordCount
			header.PornRate = pornRatePercent(intro.PornRate)
			header.ContentHash = a.IncrementalContentHash(novelTitle, author, existingContentHash, chapterHashes)
			err := options.SaveChapter(header, chapter)
			return !filtered && err == nil, err
		}
		if err := book.run(ctx); err != nil {
			return nil, err
		}
	} else {
		for index, chapterRef := range chapterRefs {
			if saveIncrementally && existingIDs[chapterRef.ID] {
				if options.ChapterProgress != nil {
					options.ChapterProgress(rootRef, novelTitle, len(chapterRefs), index+1, index+1, chapterRef.Title)
				}
				continue
			}
			// 正式抓取前的判断（2026-12-09 问题 2）：
			//   1. 这一章是不是会员章（目录里的 member/vip/price/limit）；
			//   2. 对应账户池里还有没有**今日额度**（后端下发的 todayRemaining）。
			// 会员额度不足时停在第一章未取得的正文，不上报该章或后续章节的进度。
			// 单章的换号重试由 fetchChapterWithPool 负责，只换号、不换章。
			policy := chapterPolicyMemberOnly
			if chapterRef.Free {
				policy = chapterPolicyFreeFirst
			}
			if !client.guestOnly && policy == chapterPolicyMemberOnly && len(memberAccountsUsable(request)) == 0 {
				if hasMemberAccounts(request) {
					markMemberQuotaPause(request, chapterRef, index, len(chapterRefs))
					break
				}
				skip(chapterRef, index+1, SkipReasonNoMemberAccount)
				continue
			}
			chapterData, err := a.fetchChapterWithPool(ctx, request, client, chapterRef, policy, options)
			if err != nil {
				// fetchChapterWithPool 已经在内部换号重试过**本章**，这里只决定「跳章」还是「暂停任务」：
				//   - 额度耗尽时暂停，未配置会员账户时仍按免费范围采集。
				//   - 478 → 会员章跳章，免费章交上层暂停（人工处理验证码）；
				//   - 其它（网络/协议）→ 直接失败，避免掩盖真实问题。
				if client.guestOnly && isLoginRequiredError(err) {
					log.Printf("uaa api guest chapter skipped (login required) chapter=%s", chapterRef.ID)
					skip(chapterRef, index+1, SkipReasonGuestLocked)
					continue
				}
				if errors.Is(err, errNoChapterAccount) {
					if chapterRef.Free {
						return nil, fmt.Errorf("%w: 免费章也没有可用（有额度）的账户", ErrDailyQuotaExhausted)
					}
					if len(exhaustedAccounts(request)) > 0 {
						markMemberQuotaPause(request, chapterRef, index, len(chapterRefs))
						break
					}
					skip(chapterRef, index+1, SkipReasonNoMemberAccount)
					continue
				}
				if IsCaptchaRequired(err) {
					if chapterRef.Free {
						return nil, markCaptchaRequired(err)
					}
					log.Printf("uaa api member chapter skipped after 478 chapter=%s", chapterRef.ID)
					skip(chapterRef, index+1, SkipReasonCaptcha)
					continue
				}
				if IsQuotaError(err) || IsDailyQuotaError(err) {
					if chapterRef.Free {
						return nil, err
					}
					markMemberQuotaPause(request, chapterRef, index, len(chapterRefs))
					break
				}
				return nil, err
			}
			chapterNo := seqOf[index]
			chapter := buildAPIChapterWithImages(chapterRef, chapterData, chapterNo, author, options.DownloadCover)
			if !client.guestOnly {
				chapter.SourceSeq = seqOf[index]
			}
			if chapter.ContentText == "" {
				// 占位/空内容不算"拿到正文"：退回额度
				if options.ReleaseChapter != nil {
					options.ReleaseChapter(ctx)
				}
				if options.ChapterProgress != nil {
					options.ChapterProgress(rootRef, novelTitle, len(chapterRefs), index+1, index+1, chapterRef.Title)
				}
				if options.ChapterSkipped != nil {
					options.ChapterSkipped(rootRef, novelTitle, len(chapterRefs), index+1, index+1, chapterRef.Title, SkipReasonEmptyContent)
				}
				continue
			}
			chapters = append(chapters, chapter)
			totalWordCount += htmltext.WordCount(chapter.ContentText)
			chapterHashes = append(chapterHashes, chapter.ContentHash)

			if saveIncrementally {
				parent := a.BuildParentArticle(ref, novelTitle, author, category, introText, coverURL, coverData, tags, len(chapterRefs), true)
				parent.WordCount = existingWordCount + totalWordCount
				parent.PornRate = pornRatePercent(intro.PornRate)
				parent.ContentHash = a.IncrementalContentHash(novelTitle, author, existingContentHash, chapterHashes)
				if err := options.SaveChapter(parent, chapter); err != nil {
					return nil, err
				}
			}
			if options.ChapterProgress != nil {
				options.ChapterProgress(rootRef, novelTitle, len(chapterRefs), index+1, index+1, chapter.Title)
			}
		}
	}

	parent := a.BuildParentArticle(ref, novelTitle, author, category, introText, coverURL, coverData, tags, len(chapterRefs), saveIncrementally)
	parent.WordCount = existingWordCount + totalWordCount
	parent.PornRate = pornRatePercent(intro.PornRate)
	parent.ContentHash = a.IncrementalContentHash(novelTitle, author, existingContentHash, chapterHashes)
	parent.Status = firstNonEmpty(anyString(intro.Status), ref.Status)
	parent.Metadata["sourceParser"] = "UaaAppApi"
	// 只采到免费章节时把原因写进 metadata，任务详情能看出「为什么章数比目录少」。
	if memberSkipped > 0 {
		parent.Metadata["uaaMemberChaptersSkipped"] = memberSkipped
	}
	if !saveIncrementally {
		parent.Chapters = chapters
	}
	return []model.Article{parent}, nil
}

func (a *Adapter) buildAPIChapterArticle(ref model.DetailRef, chapterData uaaAPIChapter, options ParseDetailOptions, coverURL string, coverData CoverData) ([]model.Article, error) {
	chapter := buildAPIChapterWithImages(
		uaaAPIChapterRef{ID: chapterData.ID, Title: chapterData.Title, Sort: chapterData.Sort},
		chapterData, 1, chapterData.Author, options.DownloadCover)
	if chapter.ContentText == "" {
		return []model.Article{}, nil
	}
	novelID := firstNonEmpty(chapterData.NovelID, ref.SourceID)
	title := firstNonEmpty(chapterData.NovelTitle, ref.Title)
	parentRef := ref
	parentRef.SourceID = novelID
	if parentRef.SourceURL == "" {
		parentRef.SourceURL = BaseURL + "/novel/intro?id=" + novelID
	}
	parent := a.BuildParentArticle(parentRef, title, chapterData.Author, "", "", coverURL, coverData, nil, 1, options.SaveChapter != nil)
	parent.WordCount = htmltext.WordCount(chapter.ContentText)
	parent.ContentHash = a.IncrementalContentHash(title, chapterData.Author, "", []string{chapter.ContentHash})
	parent.Metadata["sourceParser"] = "UaaAppApi"
	if options.SaveChapter != nil {
		if err := options.SaveChapter(parent, chapter); err != nil {
			return nil, err
		}
		return []model.Article{parent}, nil
	}
	parent.Chapters = []model.Chapter{chapter}
	return []model.Article{parent}, nil
}

// hasAPIChapterContent 判断章节响应里是否有真正的正文行（全空/占位视为没拿到）。
func hasAPIChapterContent(data uaaAPIChapter) bool {
	for _, line := range data.Lines {
		if strings.TrimSpace(line) != "" {
			return true
		}
	}
	return false
}

func buildAPIChapter(ref uaaAPIChapterRef, data uaaAPIChapter, chapterNo int, fallbackAuthor string) model.Chapter {
	return buildAPIChapterWithImages(ref, data, chapterNo, fallbackAuthor, nil)
}

// buildAPIChapterWithImages 以 Images 单独传输图片，纯文本保留对应位置。
// fetch 为 nil 时只还原标签（供单测与降级场景使用），不发起网络请求。
func buildAPIChapterWithImages(ref uaaAPIChapterRef, data uaaAPIChapter, chapterNo int, fallbackAuthor string, fetch func(string) (CoverData, error)) model.Chapter {
	lines, htmlParts, images := inlineChapterImages(data.Lines, fetch)
	text := strings.Join(lines, "\n\n")
	title := firstNonEmpty(data.Title, ref.Title)
	author := firstNonEmpty(data.Author, fallbackAuthor)
	rate := data.PornRate
	if rate <= 0 {
		rate = ref.PornRate
	}
	return model.Chapter{
		SourceID:        firstNonEmpty(data.ID, ref.ID),
		ChapterNo:       chapterNo,
		Title:           title,
		ContentText:     text,
		ContentHTML:     strings.Join(htmlParts, "\n"),
		Images:          images,
		ContentMarkdown: text,
		ContentHash:     htmltext.ContentHash(title, author, text),
		SourceURL:       BaseURL + "/novel/chapter?id=" + firstNonEmpty(data.ID, ref.ID),
		PornRate:        pornRatePercent(rate),
		// 分卷随章节一起下发，后端的 novel_chapter 才有卷可存。
		VolumeSourceID: ref.VolumeSourceID,
		VolumeNo:       ref.VolumeNo,
		VolumeTitle:    ref.VolumeTitle,
	}
}

// fetchChapterCover 为单章入库补齐小说封面，失败时返回空值由调用方降级。
func (a *Adapter) fetchChapterCover(ctx context.Context, client *uaaAPIClient, options ParseDetailOptions, novelID string) (string, CoverData) {
	if novelID == "" {
		return "", CoverData{}
	}
	intro, err := client.intro(ctx, novelID)
	if err != nil {
		log.Printf("uaa api chapter cover intro failed novel=%s err=%v", novelID, err)
		return "", CoverData{}
	}
	coverURL := uaaAPICoverURL(intro, "")
	if coverURL == "" || options.DownloadCover == nil {
		return coverURL, CoverData{}
	}
	data, err := options.DownloadCover(coverURL)
	if err != nil {
		log.Printf("uaa api chapter cover download failed url=%s err=%v", coverURL, err)
		return coverURL, CoverData{}
	}
	return coverURL, data
}

// pornRatePercent 把 UAA 的 0-1 肉量比例转成 0-100 的百分比，保留两位小数。
func pornRatePercent(rate float64) float64 {
	if rate <= 0 {
		return 0
	}
	return math.Round(rate*10000) / 100
}

func anyString(value any) string {
	switch typed := value.(type) {
	case nil:
		return ""
	case string:
		return strings.TrimSpace(typed)
	case json.Number:
		return typed.String()
	case float64:
		return strconv.FormatFloat(typed, 'f', -1, 64)
	default:
		return strings.TrimSpace(fmt.Sprint(typed))
	}
}

// anyBool 兼容服务端把布尔值下发成 bool / number / string 的三种情况。
func anyBool(value any) bool {
	switch typed := value.(type) {
	case nil:
		return false
	case bool:
		return typed
	case json.Number:
		parsed, err := typed.Int64()
		return err == nil && parsed != 0
	case float64:
		return typed != 0
	case int:
		return typed != 0
	case int64:
		return typed != 0
	case string:
		normalized := strings.ToLower(strings.TrimSpace(typed))
		return normalized == "true" || normalized == "1" || normalized == "yes"
	default:
		return false
	}
}

// anyInt 兼容 number / string / bool 三种下发形式，解析失败按 0 处理。
func anyInt(value any) int {
	switch typed := value.(type) {
	case nil:
		return 0
	case int:
		return typed
	case int64:
		return int(typed)
	case float64:
		return int(typed)
	case bool:
		if typed {
			return 1
		}
		return 0
	case json.Number:
		parsed, err := typed.Int64()
		if err != nil {
			return 0
		}
		return int(parsed)
	case string:
		parsed, err := strconv.Atoi(strings.TrimSpace(typed))
		if err != nil {
			return 0
		}
		return parsed
	default:
		return 0
	}
}

func anyFirstString(value any) string {
	switch typed := value.(type) {
	case []any:
		for _, item := range typed {
			if text := anyString(item); text != "" {
				return text
			}
		}
	case []string:
		if len(typed) > 0 {
			return typed[0]
		}
	}
	return anyString(value)
}

func anyStringList(value any) []string {
	switch typed := value.(type) {
	case []any:
		result := make([]string, 0, len(typed))
		for _, item := range typed {
			if text := anyString(item); text != "" {
				result = append(result, text)
			}
		}
		return result
	case []string:
		return typed
	case string:
		if typed == "" {
			return nil
		}
		parts := strings.FieldsFunc(typed, func(r rune) bool { return r == ',' || r == '，' })
		result := make([]string, 0, len(parts))
		for _, part := range parts {
			if text := strings.TrimSpace(part); text != "" {
				result = append(result, text)
			}
		}
		return result
	}
	return nil
}

func uaaAPICoverURL(intro uaaAPIIntro, fallback string) string {
	if intro.CoverURL != "" {
		return intro.CoverURL
	}
	if intro.Cover != "" {
		return "https://cdn.uameta.ai/file/bucket-media/" + strings.TrimLeft(intro.Cover, "/")
	}
	return fallback
}
