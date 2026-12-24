package readapi

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"net"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"time"

	"file-sync-system/crawler-worker-go/internal/browser"
)

const (
	// browserFetchTotalTimeout 是整个请求处理（排队 + 渲染 + 重试）的硬上限。
	browserFetchTotalTimeout = 40 * time.Second
	// browserFetchPageTimeout 是单页渲染超时，与清单要求一致（不超过 30s）。
	browserFetchPageTimeout = 30 * time.Second
	// browserFetchQueueTimeout 是排队等待运行槽的上限，超时按 PROFILE_BUSY 处理。
	browserFetchQueueTimeout = 5 * time.Second
	// browserFetchMaxQueue 是「有界等待队列」长度（不含正在运行的 1 个）。
	browserFetchMaxQueue = 5
)

var (
	// 全局并发容量 1（跨全部书源）：runSlot 控制实际只有 1 个渲染在跑；
	// tickets 容量 = 1 运行 + 5 排队，满则立即拒绝，避免无界堆积。
	browserFetchRunSlot = make(chan struct{}, 1)
	browserFetchTickets = make(chan struct{}, 1+browserFetchMaxQueue)
)

type browserFetchRequest struct {
	URL     string `json:"url"`
	Cookie  string `json:"cookie"`
	Timeout int    `json:"timeout"` // 秒；<=0 或 >30 一律按 30s 处理
	Profile string `json:"profile"` // profile id 或 name，由后端从 reader_engine_config 读取后下发
}

// handleBrowserFetch 是独立的浏览器渲染回退接口：
// POST /internal/browser/fetch -> 用已运行的浏览器会话渲染页面并返回完整 HTML。
// 它完全不触碰 UAA / sis001 / Pixiv 的既有链路，也不停止/重启/创建 Profile、不改写其代理。
func (s *Server) handleBrowserFetch(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeError(w, http.StatusMethodNotAllowed, "BLOCKED")
		return
	}
	var body browserFetchRequest
	decoder := json.NewDecoder(http.MaxBytesReader(w, r.Body, maxBodyBytes))
	if err := decoder.Decode(&body); err != nil && !errors.Is(err, io.EOF) {
		writeError(w, http.StatusBadRequest, "BLOCKED")
		return
	}

	// 基本 SSRF 防护：只放行公网 http/https，拒绝内网/本机/元数据地址。
	if err := validateBrowserFetchURL(body.URL); err != nil {
		log.Printf("readapi browser fetch blocked url=%q err=%v", body.URL, err)
		writeError(w, http.StatusBadRequest, "BLOCKED")
		return
	}

	runCtx, cancel := context.WithTimeout(r.Context(), browserFetchTotalTimeout)
	defer cancel()

	// 全局并发容量 1 + 有界等待队列；队列满或排队超时都返回 PROFILE_BUSY。
	release, acquired := acquireBrowserFetchSlot(runCtx, browserFetchQueueTimeout)
	if !acquired {
		writeError(w, http.StatusServiceUnavailable, "PROFILE_BUSY")
		return
	}
	defer release()

	manager := browser.NewManagerClient(s.cfg)
	profile, cdpURL, err := s.resolveBrowserProfile(runCtx, manager, body.Profile)
	if err != nil {
		log.Printf("readapi browser fetch profile unavailable profile=%q err=%v", body.Profile, err)
		writeError(w, http.StatusConflict, "PROFILE_UNAVAILABLE")
		return
	}

	// 出口代理直接读取所选 Profile 的 proxy 字段；日志/响应只暴露 host:port，绝不打密码。
	proxyHost := browserProxyHost(profile.Proxy)
	proxyDisplay := proxyHost
	if proxyDisplay == "" {
		proxyDisplay = "direct"
	}
	log.Printf("readapi browser fetch profile=%s status=running 来源：浏览器会话(browser-profile) proxy=%s",
		profile.ID, proxyDisplay)

	pageTimeout := browserFetchPageTimeout
	if body.Timeout > 0 {
		if requested := time.Duration(body.Timeout) * time.Second; requested > 0 && requested < pageTimeout {
			pageTimeout = requested
		}
	}

	// 渲染放到独立 goroutine，主流程用 runCtx 兜底，确保「处理总超时不超过 40s」：
	// 即使 playwright 同步调用卡住，也能按时返回 ENGINE_TIMEOUT。
	resultCh := make(chan renderOutcome, 1)
	go func() {
		html, renderErr := renderWithRetry(runCtx, cdpURL, body.URL, body.Cookie, pageTimeout)
		resultCh <- renderOutcome{html: html, err: renderErr}
	}()

	var outcome renderOutcome
	select {
	case outcome = <-resultCh:
	case <-runCtx.Done():
		writeError(w, http.StatusGatewayTimeout, "ENGINE_TIMEOUT")
		return
	}
	if outcome.err != nil {
		if errors.Is(outcome.err, context.DeadlineExceeded) || errors.Is(outcome.err, context.Canceled) || runCtx.Err() != nil {
			writeError(w, http.StatusGatewayTimeout, "ENGINE_TIMEOUT")
			return
		}
		log.Printf("readapi browser fetch render failed profile=%s err=%v", profile.ID, outcome.err)
		writeError(w, http.StatusBadGateway, "浏览器渲染失败: "+trimMessage(outcome.err.Error()))
		return
	}

	writeJSON(w, http.StatusOK, map[string]any{
		"ok":             true,
		"html":           outcome.html,
		"effectiveProxy": proxyHost,
		"proxySource":    "browser-profile",
	})
}

type renderOutcome struct {
	html string
	err  error
}

// renderWithRetry 失败重试 1 次（共最多 2 次 RenderHTML）。每次的单页超时取
// min(pageTimeout, 剩余总预算)，保证两次渲染之和不会突破 40s 硬上限。
func renderWithRetry(ctx context.Context, cdpURL, targetURL, cookie string, pageTimeout time.Duration) (string, error) {
	var lastErr error
	for attempt := 0; attempt < 2; attempt++ {
		if err := ctx.Err(); err != nil {
			return "", err
		}
		attemptTimeout := pageTimeout
		if deadline, ok := ctx.Deadline(); ok {
			if remain := time.Until(deadline); remain < attemptTimeout {
				attemptTimeout = remain
			}
		}
		if attemptTimeout <= 0 {
			if ctx.Err() != nil {
				return "", ctx.Err()
			}
			return "", context.DeadlineExceeded
		}
		html, err := browser.RenderHTML(ctx, cdpURL, targetURL, cookie, attemptTimeout)
		if err == nil {
			return html, nil
		}
		lastErr = err
		if errors.Is(err, context.DeadlineExceeded) || errors.Is(err, context.Canceled) {
			return "", err
		}
	}
	return "", lastErr
}

// acquireBrowserFetchSlot 先抢「运行 + 排队」总名额，再抢唯一的运行槽。
// 名额满 / 排队超时 / 总超时都返回 false（由调用方映射为 PROFILE_BUSY）。
func acquireBrowserFetchSlot(ctx context.Context, queueWait time.Duration) (func(), bool) {
	select {
	case browserFetchTickets <- struct{}{}:
	default:
		return nil, false
	}
	timer := time.NewTimer(queueWait)
	defer timer.Stop()
	select {
	case browserFetchRunSlot <- struct{}{}:
		return func() {
			<-browserFetchRunSlot
			<-browserFetchTickets
		}, true
	case <-timer.C:
		<-browserFetchTickets
		return nil, false
	case <-ctx.Done():
		<-browserFetchTickets
		return nil, false
	}
}

// resolveBrowserProfile 只按请求体给出的 id/name 查找现有 Profile 并校验状态，
// 不停止、不重启、不创建，也不改写其代理。返回渲染所需的 CDP 地址。
func (s *Server) resolveBrowserProfile(ctx context.Context, manager *browser.ManagerClient, ref string) (browser.Profile, string, error) {
	ref = strings.TrimSpace(ref)
	if ref == "" {
		return browser.Profile{}, "", fmt.Errorf("profile 为空")
	}
	profile, ok, err := manager.FindProfileByRef(ctx, ref)
	if err != nil {
		return browser.Profile{}, "", err
	}
	if !ok || profile.ID == "" {
		return browser.Profile{}, "", fmt.Errorf("找不到浏览器 profile: %s", ref)
	}
	if !strings.EqualFold(profile.Status, "running") {
		return browser.Profile{}, "", fmt.Errorf("profile 状态非 running: %s", profile.Status)
	}
	// 列表接口可能不返回 proxy：仅在为空时按 id 单独读一次（只读，不改写）。
	if strings.TrimSpace(profile.Proxy) == "" {
		if refreshed, getErr := manager.GetProfile(ctx, profile.ID); getErr == nil && strings.TrimSpace(refreshed.Proxy) != "" {
			profile.Proxy = refreshed.Proxy
		}
	}
	cdp := strings.TrimSpace(profile.CDPURL)
	if cdp == "" {
		cdp = "/api/profiles/" + url.PathEscape(profile.ID) + "/cdp"
	}
	return profile, manager.AbsoluteURL(cdp), nil
}

// browserProxyHost 把 Profile 的 proxy 归一成 host:port 摘要，去掉 userinfo
// （账号密码）、scheme 与路径，供响应与日志使用，确保绝不泄露密码。
func browserProxyHost(proxy string) string {
	proxy = strings.TrimSpace(proxy)
	if proxy == "" {
		return ""
	}
	if at := strings.LastIndex(proxy, "@"); at >= 0 {
		proxy = proxy[at+1:]
	}
	if scheme := strings.Index(proxy, "://"); scheme >= 0 {
		proxy = proxy[scheme+3:]
	}
	if slash := strings.IndexByte(proxy, '/'); slash >= 0 {
		proxy = proxy[:slash]
	}
	return strings.TrimSpace(proxy)
}

// validateBrowserFetchURL 做基本 SSRF 防护：拒绝非 http/https、本机、内网、
// 链路本地、未指定/组播以及常见云元数据地址。
func validateBrowserFetchURL(raw string) error {
	raw = strings.TrimSpace(raw)
	if raw == "" {
		return fmt.Errorf("url 为空")
	}
	parsed, err := url.Parse(raw)
	if err != nil {
		return fmt.Errorf("url 非法: %w", err)
	}
	scheme := strings.ToLower(parsed.Scheme)
	if scheme != "http" && scheme != "https" {
		return fmt.Errorf("仅支持 http/https，实际 %q", parsed.Scheme)
	}
	host := strings.ToLower(strings.Trim(parsed.Hostname(), "[]"))
	if host == "" {
		return fmt.Errorf("url 缺少 host")
	}
	if host == "localhost" || strings.HasSuffix(host, ".localhost") {
		return fmt.Errorf("禁止访问本机地址")
	}
	for _, blocked := range []string{
		"169.254.169.254", "100.100.100.200",
		"metadata.google.internal", "metadata", "instance-data",
	} {
		if host == blocked || strings.HasSuffix(host, "."+blocked) {
			return fmt.Errorf("禁止访问元数据/内网地址")
		}
	}
	if ip := net.ParseIP(host); ip != nil {
		if ip.IsLoopback() || ip.IsPrivate() || ip.IsLinkLocalUnicast() ||
			ip.IsLinkLocalMulticast() || ip.IsUnspecified() || ip.IsMulticast() ||
			ip.IsInterfaceLocalMulticast() {
			return fmt.Errorf("禁止访问内网/保留地址")
		}
		return nil
	}
	for _, prefix := range []string{"127.", "10.", "192.168.", "169.254.", "0."} {
		if strings.HasPrefix(host, prefix) {
			return fmt.Errorf("禁止访问内网地址")
		}
	}
	if strings.HasPrefix(host, "172.") {
		parts := strings.Split(host, ".")
		if len(parts) >= 2 {
			if second, convErr := strconv.Atoi(parts[1]); convErr == nil && second >= 16 && second <= 31 {
				return fmt.Errorf("禁止访问内网地址(172.16-31)")
			}
		}
	}
	return nil
}
