package readapi

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"log"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"sync"
	"time"

	"file-sync-system/crawler-worker-go/internal/adapter/pixiv"
	"file-sync-system/crawler-worker-go/internal/adapter/uaa"
	"file-sync-system/crawler-worker-go/internal/backend"
	"file-sync-system/crawler-worker-go/internal/browser"
	"file-sync-system/crawler-worker-go/internal/config"
	"file-sync-system/crawler-worker-go/internal/httpx"
	"file-sync-system/crawler-worker-go/internal/uaaschedule"
)

const (
	// SiteCode 是 UAA 站点 code。
	SiteCode = "uaa"
	// handlerTimeout 是单次阅读请求的总预算（见方案 §4.6，后端 25s > worker 20s）。
	handlerTimeout = 20 * time.Second
	maxBodyBytes   = 64 << 10
	maxConcurrent  = 4
)

// Server 与采集共用正文队列，但在线阅读不占用采集任务槽位。
type Server struct {
	cfg      config.Config
	backend  *backend.Client
	Schedule *uaaschedule.Scheduler

	mu           sync.Mutex
	clients      map[string]*uaa.ReadClient
	imageClients map[string]*http.Client // 按有效代理缓存图片下载 client，复用连接池
	accountLocks map[int64]*sync.Mutex

	sem      chan struct{}
	imageSem chan struct{} // 图片下载独立名额，不挤占在线阅读的 maxConcurrent
}

// New 构造阅读接口服务。
func New(cfg config.Config, client *backend.Client) *Server {
	return &Server{
		cfg:          cfg,
		backend:      client,
		clients:      map[string]*uaa.ReadClient{},
		imageClients: map[string]*http.Client{},
		accountLocks: map[int64]*sync.Mutex{},
		sem:          make(chan struct{}, maxConcurrent),
		imageSem:     make(chan struct{}, imageMaxConcurrent),
	}
}

// Handler 返回阅读接口的 mux。
func (s *Server) Handler() http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("/healthz", s.health)
	mux.HandleFunc("/internal/uaa/search", s.handleSearch)
	mux.HandleFunc("/internal/uaa/intro", s.handleIntro)
	mux.HandleFunc("/internal/uaa/catalog", s.handleCatalog)
	mux.HandleFunc("/internal/uaa/chapter", s.handleChapter)
	// 账号会员信息（会员有效期），供站点账户页「刷新会员」使用。
	mux.HandleFunc("/internal/uaa/user-info", s.handleUserInfo)
	// 需求 3.3：修改登录密码。
	// 注意：478 图形验证码**不再由 worker 自动取图/提交**——验证码必须由人手动登录 UAA 提交，
	// 触发 478 后后端会把该账户置为「待人工处理」并停止调度（见 readapi 的 fail 分支）。
	mux.HandleFunc("/internal/uaa/account/password", s.handleAccountPassword)
	// 漫画只读接口（独立路径 /comic/app/comic/*，协议层与小说同构）
	mux.HandleFunc("/internal/uaa/comic/search", s.handleComicSearch)
	mux.HandleFunc("/internal/uaa/comic/catalog", s.handleComicCatalog)
	mux.HandleFunc("/internal/uaa/comic/chapter", s.handleComicChapter)
	mux.HandleFunc("/internal/browser/fetch", s.handleBrowserFetch)
	// 后端封面回填 / 懒回填：按站点下发代理，由 worker 复用采集侧同一套图片下载逻辑。
	mux.HandleFunc("/internal/image/download", s.handleImageDownload)
	mux.HandleFunc("/internal/pixiv/illustrations", s.handlePixivIllustrations)
	return mux
}

func (s *Server) health(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "service": "uaa-read"})
}

func (s *Server) handleSearch(w http.ResponseWriter, r *http.Request) {
	var body readRequest
	if !s.prepare(w, r, &body) {
		return
	}
	s.withAccount(r.Context(), body.AccountID, body, w, func(ctx context.Context, client *uaa.ReadClient, account uaa.ReadAccount, defaults uaa.ReadDefaults) {
		page, err := client.Search(ctx, body.Keyword, body.Page, body.Size)
		if err != nil {
			s.fail(ctx, w, account, err, "search")
			return
		}
		items := make([]map[string]any, 0, len(page.Items))
		for _, item := range page.Items {
			items = append(items, map[string]any{
				"novelId":       item.NovelID,
				"title":         item.Title,
				"author":        item.Author,
				"category":      item.Category,
				"coverUrl":      item.CoverURL,
				"intro":         item.Intro,
				"latestChapter": item.LatestChapter,
				"pornRate":      item.PornRate,
				"finished":      item.Finished,
			})
		}
		writeJSON(w, http.StatusOK, map[string]any{
			"ok":          true,
			"currentPage": page.CurrentPage,
			"pageSize":    page.PageSize,
			"totalCount":  page.TotalCount,
			"totalPage":   page.TotalPage,
			"items":       items,
		})
	})
}

func (s *Server) handleIntro(w http.ResponseWriter, r *http.Request) {
	var body readRequest
	if !s.prepare(w, r, &body) {
		return
	}
	if strings.TrimSpace(body.NovelID) == "" {
		writeError(w, http.StatusBadRequest, "novelId 不能为空")
		return
	}
	s.withAccount(r.Context(), body.AccountID, body, w, func(ctx context.Context, client *uaa.ReadClient, account uaa.ReadAccount, defaults uaa.ReadDefaults) {
		intro, err := client.Intro(ctx, body.NovelID)
		if err != nil {
			s.fail(ctx, w, account, err, "intro")
			return
		}
		// 书架的批量富化调这个接口（一次一页最多 20 本），成功不写 usage，避免刷 last_used_at。
		writeJSON(w, http.StatusOK, map[string]any{
			"ok":                true,
			"novelId":           intro.NovelID,
			"title":             intro.Title,
			"author":            intro.Author,
			"coverUrl":          intro.CoverURL,
			"category":          intro.Category,
			"status":            intro.Status,
			"pornRate":          intro.PornRate,
			"declaredWordCount": intro.DeclaredWordCount,
		})
	})
}

func (s *Server) handleCatalog(w http.ResponseWriter, r *http.Request) {
	var body readRequest
	if !s.prepare(w, r, &body) {
		return
	}
	if strings.TrimSpace(body.NovelID) == "" {
		writeError(w, http.StatusBadRequest, "novelId 不能为空")
		return
	}
	s.withAccount(r.Context(), body.AccountID, body, w, func(ctx context.Context, client *uaa.ReadClient, account uaa.ReadAccount, defaults uaa.ReadDefaults) {
		catalog, err := client.Catalog(ctx, body.NovelID)
		if err != nil {
			s.fail(ctx, w, account, err, "catalog")
			return
		}
		chapters := make([]map[string]any, 0, len(catalog.Chapters))
		for _, chapter := range catalog.Chapters {
			chapters = append(chapters, map[string]any{
				"chapterId": chapter.ChapterID,
				"title":     chapter.Title,
				"chapterNo": chapter.ChapterNo,
			})
		}
		writeJSON(w, http.StatusOK, map[string]any{
			"ok":                true,
			"novelId":           catalog.NovelID,
			"title":             catalog.Title,
			"author":            catalog.Author,
			"intro":             catalog.Intro,
			"coverUrl":          catalog.CoverURL,
			"category":          catalog.Category,
			"status":            catalog.Status,
			"pornRate":          catalog.PornRate,
			"declaredWordCount": catalog.DeclaredWordCount,
			"chapters":          chapters,
		})
	})
}

func (s *Server) handleChapter(w http.ResponseWriter, r *http.Request) {
	var body readRequest
	if !s.prepare(w, r, &body) {
		return
	}
	if strings.TrimSpace(body.ChapterID) == "" {
		writeError(w, http.StatusBadRequest, "chapterId 不能为空")
		return
	}
	s.withAccounts(r.Context(), body.AccountID, body, w, true, func(ctx context.Context, client *uaa.ReadClient,
		account uaa.ReadAccount, defaults uaa.ReadDefaults) error {
		reserved, err := s.reserveReadChapter(ctx, account)
		if err != nil {
			return err
		}
		chapter, err := client.Chapter(ctx, body.ChapterID)
		if err != nil {
			// 478 视为 UAA 已真实消耗，不退回；其余失败退回额度
			if reserved && !uaa.IsCaptchaRequired(err) {
				s.releaseQuota(ctx, account)
			}
			// 额度/占位/登录失效：换下一个候选账号重试同一章。
			if uaa.IsCaptchaRequired(err) {
				s.reportCaptcha(ctx, account, err)
				return errors.Join(errRetryNextAccount, err)
			}
			if uaa.IsLoginRequiredError(err) {
				s.evict(account.ID)
				s.report(ctx, account, "LOGIN_FAILED", "LOGIN_REQUIRED", err.Error())
				return errors.Join(errRetryNextAccount, err)
			}
			s.fail(ctx, w, account, err, "chapter")
			return nil
		}
		// 占位判定必须在 worker 侧就地做：后端只信任 ok:true（方案 §4.5）
		if uaa.LooksLikePlaceholder(chapter.Lines) {
			// 占位不算"拿到正文"：退回额度，同时保留原有 QUOTA_EXHAUSTED 冷却语义
			if reserved {
				s.releaseQuota(ctx, account)
			}
			s.report(ctx, account, "QUOTA_EXHAUSTED", "PLACEHOLDER", "UAA 返回占位正文（会员章额度不足）")
			// 占位多半是「免费号读会员章」或「会员号额度耗尽」：换下一个候选号（会员且有额度的优先）。
			return errors.Join(errRetryNextAccount, uaa.ErrDailyQuotaAccountUnavailable)
		}
		lines, images := client.ChapterImages(ctx, chapter.Lines)
		wordCount := 0
		for _, line := range lines {
			wordCount += len([]rune(line))
		}
		s.report(ctx, account, "SUCCESS", "", "")
		writeJSON(w, http.StatusOK, map[string]any{
			"ok":        true,
			"novelId":   chapter.NovelID,
			"chapterId": chapter.ChapterID,
			"title":     chapter.Title,
			"chapterNo": chapter.ChapterNo,
			"pornRate":  chapter.PornRate,
			"wordCount": wordCount,
			"lines":     lines,
			"images":    images,
		})
		return nil
	})
}

// handleUserInfo 返回账号的会员信息（会员有效期 authTime）。
// 只读接口：不写 usage、不占每日额度，游客模式（无账号）直接拒绝。
func (s *Server) handleUserInfo(w http.ResponseWriter, r *http.Request) {
	var body readRequest
	if !s.prepare(w, r, &body) {
		return
	}
	s.withAccount(r.Context(), body.AccountID, body, w, func(ctx context.Context, client *uaa.ReadClient, account uaa.ReadAccount, defaults uaa.ReadDefaults) {
		if account.ID <= 0 {
			writeError(w, http.StatusBadRequest, "游客模式没有可查询的会员信息，请先配置并启用会员账户")
			return
		}
		info, err := client.UserInfo(ctx)
		if err != nil {
			s.fail(ctx, w, account, err, "user-info")
			return
		}
		log.Printf("readapi user-info account=%s vip=%t authTime=%s", account.Label, info.IsVip, info.AuthTime)
		writeJSON(w, http.StatusOK, map[string]any{
			"ok":                true,
			"accountId":         account.ID,
			"userId":            info.UserID,
			"nickName":          info.NickName,
			"isVip":             info.IsVip,
			"authTime":          info.AuthTime,
			"authTimeFormat":    info.AuthTimeFormat,
			"roleNames":         info.RoleNames,
			"vipLevel":          info.VipLevel,
			"nobleLevel":        info.NobleLevel,
			"nobleTime":         info.NobleTime,
			"extraCollectCount": info.ExtraCollectCount,
		})
	})
}

func (s *Server) handlePixivIllustrations(w http.ResponseWriter, r *http.Request) {
	var body readRequest
	if !s.prepare(w, r, &body) {
		return
	}
	if strings.TrimSpace(body.ProfileID) == "" {
		writeError(w, http.StatusBadRequest, "请先配置 Pixiv 站点会话")
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 90*time.Second)
	defer cancel()
	select {
	case s.imageSem <- struct{}{}:
		defer func() { <-s.imageSem }()
	case <-ctx.Done():
		writeError(w, http.StatusServiceUnavailable, "等待补图超时")
		return
	}
	provider := httpx.NewCookieProvider(browser.CDPCookieSource{
		Cfg: s.cfg, SiteCode: pixiv.SiteCode, ProfileRef: body.ProfileID, Domain: "pixiv.net",
	}, 10*time.Minute)
	raw, chapter, err := pixiv.RestoreImages(ctx, body.NovelID, map[string]any{
		"_http_cookie_provider": provider, "_http_proxy": body.Proxy,
	})
	if err != nil || ctx.Err() != nil || len(chapter.Images) == 0 {
		writeError(w, http.StatusBadGateway, "Pixiv 插图解析失败，请检查站点会话、代理和作品权限")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"sourceId": chapter.SourceID, "original": raw, "contentText": chapter.ContentText,
		"contentHash": chapter.ContentHash, "images": chapter.Images,
	})
}

type readRequest struct {
	ProfileID string `json:"profileId"`
	NovelID   string `json:"novelId"`
	ComicID   string `json:"comicId"`
	ChapterID string `json:"chapterId"`
	Keyword   string `json:"keyword"`
	Page      int    `json:"page"`
	Size      int    `json:"size"`
	AccountID int64  `json:"accountId"`
	// Proxy 是后端随请求下发的有效代理（站点代理 > 兼容站点范围 > 直连），可能含认证信息，
	// 只用于本次请求的 Transport，不得写日志。空字符串表示直连（§A7.5）。
	Proxy string `json:"proxy"`
	// ProxySource 只用于日志/排查：SITE / LEGACY_SITE / DIRECT。
	ProxySource string `json:"proxySource"`
}

func (s *Server) prepare(w http.ResponseWriter, r *http.Request, body *readRequest) bool {
	if r.Method != http.MethodPost {
		writeError(w, http.StatusMethodNotAllowed, "只支持 POST")
		return false
	}
	decoder := json.NewDecoder(http.MaxBytesReader(w, r.Body, maxBodyBytes))
	if err := decoder.Decode(body); err != nil && !errors.Is(err, io.EOF) {
		writeError(w, http.StatusBadRequest, "请求体不是合法 JSON: "+err.Error())
		return false
	}
	return true
}

// withAccount 处理「一个请求只用一个账号」的接口（搜索/目录/简介/账号信息）：
// 默认账号按「会员且有额度 → 免费且有余量」的顺序取第一个。
func (s *Server) withAccount(ctx context.Context, accountID int64, body readRequest, w http.ResponseWriter,
	fn func(ctx context.Context, client *uaa.ReadClient, account uaa.ReadAccount, defaults uaa.ReadDefaults)) {
	s.withAccounts(ctx, accountID, body, w, false, func(ctx context.Context, client *uaa.ReadClient,
		account uaa.ReadAccount, defaults uaa.ReadDefaults) error {
		fn(ctx, client, account, defaults)
		return nil
	})
}

// errRetryNextAccount 是「这个账号不行，换下一个候选账号重试本次请求」的信号。
// 用 errors.Join 带上原始错误，全部候选都失败时据此给出准确提示（478 / 登录失效 / 额度用尽）。
var errRetryNextAccount = errors.New("retry next read account")

// withAccounts 是阅读接口的统一入口：解析候选账户 → 逐个建 client 调用。
//
// fn 返回 nil 表示响应已写出（成功或不可恢复的错误）；
// 返回 errRetryNextAccount 表示换下一个候选账号重试**同一次请求**——这正是需求
// 「上一个额度用完了递归使用下一个」，不再把「第一个账号没额度」直接抛给页面。
func (s *Server) withAccounts(ctx context.Context, accountID int64, body readRequest, w http.ResponseWriter,
	fallback bool,
	fn func(ctx context.Context, client *uaa.ReadClient, account uaa.ReadAccount, defaults uaa.ReadDefaults) error) {
	// 在线阅读没有任务，代理由后端按「站点代理 > 兼容站点范围 > 直连」解析后随请求下发。
	proxy := strings.TrimSpace(body.Proxy)
	proxySource := firstNonEmptyString(strings.TrimSpace(body.ProxySource), directSource(proxy))
	select {
	case s.sem <- struct{}{}:
		defer func() { <-s.sem }()
	default:
		writeError(w, http.StatusServiceUnavailable, "阅读接口繁忙，请稍后重试")
		return
	}
	timeout := handlerTimeout
	if body.ChapterID != "" {
		timeout = 90 * time.Second
	}
	runCtx, cancel := context.WithTimeout(ctx, timeout)
	defer cancel()

	defaults, candidates, err := s.resolve(runCtx, accountID, proxy, fallback)
	if err != nil {
		if uaa.IsDailyQuotaAccountError(err) {
			writeError(w, http.StatusTooManyRequests, err.Error())
			return
		}
		if errors.Is(err, errAccountUnavailable) {
			writeError(w, http.StatusConflict, strings.TrimPrefix(err.Error(), errAccountUnavailable.Error()+"\n"))
			return
		}
		log.Printf("readapi resolve account failed accountId=%d err=%v", accountID, err)
		writeError(w, http.StatusBadGateway, err.Error())
		return
	}

	buildFailed := 0
	var lastErr error
	for index, account := range candidates {
		if runCtx.Err() != nil {
			writeError(w, http.StatusServiceUnavailable, "阅读接口超时，请稍后重试")
			return
		}
		var clientErr error
		read := func(readCtx context.Context) error {
			lock := s.accountLock(account.ID)
			lock.Lock()
			defer lock.Unlock()
			if err := readCtx.Err(); err != nil {
				return err
			}
			log.Printf("readapi effective proxy site=%s source=%s proxy=%s account=%s candidate=%d/%d",
				SiteCode, proxySource, proxyLabel(proxy), account.Label, index+1, len(candidates))
			var client *uaa.ReadClient
			client, clientErr = s.client(readCtx, defaults, proxy, account)
			if clientErr != nil {
				return clientErr
			}
			return fn(readCtx, client, account, defaults)
		}
		var err error
		if body.ChapterID != "" && s.Schedule != nil {
			err = s.Schedule.Online(runCtx, account.ID, read)
		} else {
			err = read(runCtx)
		}
		if clientErr != nil {
			if errors.Is(clientErr, uaa.ErrLinesUnavailable) {
				writeError(w, http.StatusServiceUnavailable, clientErr.Error())
				return
			}
			buildFailed++
			log.Printf("readapi build client failed account=%s err=%v", account.Label, clientErr)
			continue
		}
		if err == nil {
			return
		}
		if !errors.Is(err, errRetryNextAccount) {
			// fn 已经把「不可恢复」的错误写进响应了（这里理论上不会发生）。
			writeError(w, http.StatusBadGateway, "阅读接口失败: "+err.Error())
			return
		}
		lastErr = err
		log.Printf("readapi account unusable, fallback to next account=%s reason=%v", account.Label, err)
	}
	if buildFailed > 0 && buildFailed == len(candidates) {
		writeError(w, http.StatusBadGateway, "UAA 客户端初始化失败，请检查账号配置")
		return
	}
	s.writeAllAccountsFailed(w, lastErr, hasMemberAccount(candidates))
}

// hasMemberAccount 判断候选里是否存在会员账户：没有会员号时正文失败的原因
// 多半是「该章是会员章、免费号无权限」，提示语要和「额度用完」区分开。
func hasMemberAccount(candidates []uaa.ReadAccount) bool {
	for _, account := range candidates {
		if account.Member {
			return true
		}
	}
	return false
}

// writeAllAccountsFailed 在「所有候选账户都失败」时给出准确原因，
// 不能一律报「额度用尽」——478、登录失效、没有会员号需要不同的处置提示。
func (s *Server) writeAllAccountsFailed(w http.ResponseWriter, lastErr error, hasMember bool) {
	switch {
	case uaa.IsCaptchaRequired(lastErr):
		writeError(w, http.StatusBadGateway, "UAA 返回 478（会员 viewId 池耗尽，需人工提交图形验证码），"+
			"可用账户均已停用；请到「站点设置 → 站点账户」处理后恢复调度")
	case lastErr != nil && uaa.IsLoginRequiredError(lastErr):
		writeError(w, http.StatusUnauthorized, "UAA 账户登录均已失效，请重新登录或换账户")
	case uaa.IsDailyQuotaError(lastErr):
		writeError(w, http.StatusTooManyRequests, "UAA 今日阅读额度已用尽，仍可浏览目录和已缓存内容")
	case !hasMember:
		writeError(w, http.StatusConflict, "该章节可能需要会员账户（免费账户只能看目录/免费章）；"+
			"请到「站点设置 → 站点账户」补充有额度的会员号")
	default:
		writeError(w, http.StatusTooManyRequests, "UAA 所有账户的今日阅读额度已用尽，请明天再试或补充会员账户")
	}
}

var errAccountUnavailable = errors.New("account unavailable")

// resolve 返回默认账户的配置 + 本次请求可依次尝试的账户列表（会员且有额度优先）。
//
// fallback=true（取正文）：显式选中的账户排最前，其余账户兜底，额度用完自动换下一个；
// fallback=false（列表/目录/简介）：只用选中的那个号，没有选中就用默认排序的第一个。
func (s *Server) resolve(ctx context.Context, accountID int64, proxy string, fallback bool) (uaa.ReadDefaults, []uaa.ReadAccount, error) {
	pool, err := s.backend.ReadAccountPool(ctx, SiteCode, accountID)
	if err != nil {
		return uaa.ReadDefaults{}, nil, errors.New("读取 UAA 账号池失败: " + err.Error())
	}
	defaults := uaa.ReadDefaults{
		Enabled:      s.cfg.UAAAPIEnabled,
		Bootstrap:    s.cfg.UAAAPIBootstrap,
		ViewIDNovels: s.cfg.UAAAPIViewIDNovels,
		// 在线阅读的代理只由后端在下发请求时提供（§A7.5）；worker 端不读任何环境变量代理。
		Proxy:          proxy,
		MemberChapters: !pool.GuestMode,
	}
	if pool.GuestMode {
		// 站点配置为游客模式：不登录、随机 viewId，与采集侧行为一致。
		return defaults, []uaa.ReadAccount{{ID: 0}}, nil
	}
	var accounts []uaa.ReadAccount
	if fallback {
		accounts, err = uaa.ReadChapterAccountCandidates(pool, accountID)
	} else {
		accounts, err = uaa.ReadAccountCandidates(pool, accountID)
	}
	if err != nil {
		return uaa.ReadDefaults{}, nil, errors.Join(errAccountUnavailable, err)
	}
	return defaults, accounts, nil
}

func (s *Server) client(ctx context.Context, defaults uaa.ReadDefaults, proxy string, account uaa.ReadAccount) (*uaa.ReadClient, error) {
	// 缓存键必须带代理：ReadClient 的 Transport 在创建时固定，换了代理必须重建（否则仍走旧出口）。
	key := clientKey(account.ID, proxy)
	s.mu.Lock()
	cached, ok := s.clients[key]
	s.mu.Unlock()
	if ok {
		return cached, nil
	}
	created, err := uaa.NewReadClient(ctx, defaults, account)
	if err != nil {
		return nil, err
	}
	s.mu.Lock()
	s.clients[key] = created
	s.mu.Unlock()
	return created, nil
}

func clientKey(accountID int64, proxy string) string {
	return strconv.FormatInt(accountID, 10) + "|" + proxy
}

func (s *Server) evict(accountID int64) {
	s.mu.Lock()
	for key := range s.clients {
		if strings.HasPrefix(key, strconv.FormatInt(accountID, 10)+"|") {
			delete(s.clients, key)
		}
	}
	s.mu.Unlock()
}

// proxyLabel 只返回 host:port，绝不打日志里的账号密码。
func proxyLabel(proxy string) string {
	proxy = strings.TrimSpace(proxy)
	if proxy == "" {
		return "direct"
	}
	parsed, err := url.Parse(proxy)
	if err != nil || parsed.Host == "" {
		return "invalid"
	}
	return parsed.Host
}

func directSource(proxy string) string {
	if strings.TrimSpace(proxy) == "" {
		return "DIRECT"
	}
	return "SITE"
}

func firstNonEmptyString(values ...string) string {
	for _, value := range values {
		if strings.TrimSpace(value) != "" {
			return strings.TrimSpace(value)
		}
	}
	return ""
}

// 小说和漫画按实际读取账户预留同一份额度，目录和搜索不经过这里。
func (s *Server) reserveReadChapter(ctx context.Context, account uaa.ReadAccount) (bool, error) {
	if account.ID <= 0 {
		return false, errors.New("读取正文需要启用可登录的 UAA 账户")
	}
	if account.DailyChapterLimit <= 0 {
		return false, nil
	}
	if account.TodayRemaining == 0 {
		return false, errors.Join(errRetryNextAccount, uaa.ErrDailyQuotaExhausted)
	}
	reservation, err := s.backend.ReserveChapterQuota(ctx, account.ID, 0)
	if err != nil {
		log.Printf("readapi reserve quota failed account=%s err=%v", account.Label, err)
		return false, errors.New("额度校验失败，请稍后重试")
	}
	if !reservation.Allowed {
		s.report(ctx, account, "DAILY_QUOTA_EXHAUSTED", "DAILY_LIMIT", "账户今日章节额度已用尽")
		return false, errors.Join(errRetryNextAccount, uaa.ErrDailyQuotaExhausted)
	}
	return true, nil
}

func (s *Server) releaseQuota(ctx context.Context, account uaa.ReadAccount) {
	if account.ID <= 0 {
		return
	}
	releaseCtx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	if err := s.backend.ReleaseChapterQuota(releaseCtx, account.ID); err != nil {
		log.Printf("readapi release quota failed account=%s err=%v", account.Label, err)
	}
}

func (s *Server) accountLock(accountID int64) *sync.Mutex {
	s.mu.Lock()
	defer s.mu.Unlock()
	lock, ok := s.accountLocks[accountID]
	if !ok {
		lock = &sync.Mutex{}
		s.accountLocks[accountID] = lock
	}
	return lock
}

func (s *Server) fail(ctx context.Context, w http.ResponseWriter, account uaa.ReadAccount, err error, action string) {
	log.Printf("readapi %s failed account=%s err=%v", action, account.Label, err)
	switch {
	case uaa.IsCaptchaRequired(err):
		// 需求 3.1 注（2026-12-02 调整）：478 只能由人手动登录 UAA 提交图形验证码解除，
		// worker 不自动取图/提交。上报 VERIFICATION_REQUIRED 后，后端把该账户置为
		// 「待人工处理」并停止调度；页面显示其账号密码供人手动处理。
		s.reportCaptcha(ctx, account, err)
		writeError(w, http.StatusBadGateway, "UAA 返回 478（需人工提交图形验证码），该账户已停止调度；"+
			"请到「站点设置 → 站点账户」按提示手动登录提交验证码后恢复调度")
	case uaa.IsLoginRequiredError(err):
		s.evict(account.ID)
		s.report(ctx, account, "LOGIN_FAILED", "LOGIN_REQUIRED", err.Error())
		writeError(w, http.StatusUnauthorized, "该账户登录已失效，请重新登录或换账户")
	case uaa.IsVerificationError(err):
		s.report(ctx, account, "VERIFICATION_REQUIRED", "VERIFICATION", err.Error())
		writeError(w, http.StatusBadGateway, "UAA 要求验证码，请稍后重试或换账户")
	default:
		s.report(ctx, account, "UNKNOWN", "", err.Error())
		writeError(w, http.StatusBadGateway, "UAA 接口失败: "+err.Error())
	}
}

func (s *Server) reportCaptcha(ctx context.Context, account uaa.ReadAccount, err error) {
	s.report(ctx, account, "VERIFICATION_REQUIRED", "478", err.Error())
}

func (s *Server) report(ctx context.Context, account uaa.ReadAccount, outcome, errorCode, message string) {
	if account.ID <= 0 {
		return
	}
	reportCtx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	err := s.backend.ReportUsage(reportCtx, backend.UsageReport{
		SiteCode:  SiteCode,
		AccountID: account.ID,
		Outcome:   outcome,
		ErrorCode: errorCode,
		Message:   trimMessage(message),
	})
	if err != nil {
		log.Printf("readapi report usage failed account=%s outcome=%s err=%v", account.Label, outcome, err)
	}
}

func trimMessage(message string) string {
	value := strings.TrimSpace(message)
	if len(value) > 500 {
		return value[:500]
	}
	return value
}

func writeJSON(w http.ResponseWriter, status int, payload map[string]any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(status)
	if err := json.NewEncoder(w).Encode(payload); err != nil {
		log.Printf("readapi write response failed: %v", err)
	}
}

func writeError(w http.ResponseWriter, status int, message string) {
	writeJSON(w, status, map[string]any{"ok": false, "error": message})
}
