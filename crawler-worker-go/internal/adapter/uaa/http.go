package uaa

import (
	"context"
	"errors"
	"fmt"
	"io"
	"log"
	"net"
	"net/http"
	"net/url"
	"sort"
	"strings"
	"sync"
	"time"

	"github.com/playwright-community/playwright-go"

	"file-sync-system/crawler-worker-go/internal/httpx"
	"file-sync-system/crawler-worker-go/internal/verification"
)

const (
	defaultUA              = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/146.0.0.0 Safari/537.36"
	uaaCookieURL           = "https://www.uaa.com/member/center"
	htmlAccept             = "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8"
	jsonAccept             = "application/json, text/plain, */*"
	imageAccept            = "image/avif,image/webp,image/*,*/*;q=0.8"
	maxHTMLResponseBytes   = 16 << 20
	maxJSONResponseBytes   = 8 << 20
	defaultHTTPTimeout     = 90 * time.Second
	defaultHeaderTimeout   = 45 * time.Second
	defaultTLSHandshake    = 20 * time.Second
	defaultIdleConnTimeout = 90 * time.Second
	uaaHTTPMaxAttempts     = 3
)

var uaaHTTPRetryDelay = 500 * time.Millisecond

var uaaBrowserModeMu sync.Mutex

// httpSession 复用浏览器 profile 里的 cookie 和 UA，正文优先由 Go 发起。
// Cloudflare 会按 TLS/HTTP 指纹拦截纯 Go 请求；被拦截时用已登录的浏览器会话兜底取回原始内容，
// 解析仍然全部在 Go 侧完成。
type httpSession struct {
	client      *http.Client
	cookie      string
	userAgent   string
	page        playwright.Page
	request     map[string]any
	browserMode bool
}

func newHTTPSession(ctx context.Context, page playwright.Page, request map[string]any) (*httpSession, error) {
	if page == nil {
		return nil, fmt.Errorf("读取 UAA cookie 需要浏览器页面")
	}
	cookies, err := page.Context().Cookies(uaaCookieURL)
	if err != nil {
		return nil, fmt.Errorf("读取浏览器 UAA cookie 失败: %w", err)
	}
	header, count := uaaCookieHeader(cookies)
	if header == "" && !boolValue(request, "_uaa_allow_empty_cookie") {
		return nil, fmt.Errorf("浏览器 profile 中没有 UAA cookie，请先在 CloakBrowser 中登录 uaa.com")
	}
	userAgent := defaultUA
	if value, err := page.Evaluate("() => navigator.userAgent"); err == nil {
		if text, ok := value.(string); ok && strings.TrimSpace(text) != "" {
			userAgent = text
		}
	}
	proxyURL, proxyLabel := resolveUAAProxy(request)
	transport := &http.Transport{
		Proxy:                 proxyURL,
		TLSHandshakeTimeout:   defaultTLSHandshake,
		ResponseHeaderTimeout: defaultHeaderTimeout,
		IdleConnTimeout:       defaultIdleConnTimeout,
		ForceAttemptHTTP2:     true,
		MaxIdleConnsPerHost:   4,
	}
	log.Printf("uaa http session ready cookies=%d proxy=%s", count, proxyLabel)
	return &httpSession{
		client:      &http.Client{Transport: transport, Timeout: defaultHTTPTimeout},
		cookie:      header,
		userAgent:   userAgent,
		page:        page,
		request:     request,
		browserMode: uaaBrowserMode(request),
	}, nil
}

func (s *httpSession) get(ctx context.Context, target, accept string, limit int64) ([]byte, error) {
	body, _, err := s.getRaw(ctx, target, accept, limit)
	return body, err
}

func (s *httpSession) close() {
	if transport, ok := s.client.Transport.(*http.Transport); ok {
		transport.CloseIdleConnections()
	}
}

func (s *httpSession) getRaw(ctx context.Context, target, accept string, limit int64) ([]byte, http.Header, error) {
	parsed, parseErr := url.Parse(target)
	isUAA := parseErr == nil && isUAAHost(parsed.Hostname())
	if isUAA && (s.browserMode || uaaBrowserMode(s.request) || boolValue(s.request, "_uaa_browser_only")) {
		return s.browserGet(ctx, target, accept, limit)
	}
	body, header, err := s.goGet(ctx, target, accept, limit)
	if err == nil || !isUAA || !verification.IsRequiredError(err) {
		return body, header, err
	}
	log.Printf("uaa go http blocked by verification; fallback to browser target=%s", target)
	fallbackBody, fallbackHeader, fallbackErr := s.browserGet(ctx, target, accept, limit)
	if fallbackErr != nil {
		return nil, fallbackHeader, fmt.Errorf("%w; 浏览器兜底也失败: %v", err, fallbackErr)
	}
	// 同一个任务后续请求直接走浏览器，避免每条正文都先吃一次 403。
	s.browserMode = true
	uaaSetBrowserMode(s.request)
	_ = s.refreshCookies()
	return fallbackBody, fallbackHeader, nil
}

func uaaBrowserMode(request map[string]any) bool {
	uaaBrowserModeMu.Lock()
	defer uaaBrowserModeMu.Unlock()
	return boolValue(request, "_uaa_browser_mode")
}

func uaaSetBrowserMode(request map[string]any) {
	if request == nil {
		return
	}
	uaaBrowserModeMu.Lock()
	defer uaaBrowserModeMu.Unlock()
	request["_uaa_browser_mode"] = true
}

func (s *httpSession) goGet(ctx context.Context, target, accept string, limit int64) ([]byte, http.Header, error) {
	var lastErr error
	var lastHeader http.Header
	for attempt := 1; attempt <= uaaHTTPMaxAttempts; attempt++ {
		body, header, err := s.goGetOnce(ctx, target, accept, limit)
		if err == nil {
			return body, header, nil
		}
		lastErr = err
		lastHeader = header
		if !isTransientHTTPError(err) || attempt >= uaaHTTPMaxAttempts {
			break
		}
		delay := time.Duration(attempt) * uaaHTTPRetryDelay
		log.Printf("uaa http transient error, retry %d/%d target=%s err=%v", attempt, uaaHTTPMaxAttempts-1, target, err)
		timer := time.NewTimer(delay)
		select {
		case <-ctx.Done():
			timer.Stop()
			return nil, lastHeader, ctx.Err()
		case <-timer.C:
		}
	}
	return nil, lastHeader, lastErr
}

func (s *httpSession) goGetOnce(ctx context.Context, target, accept string, limit int64) ([]byte, http.Header, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, target, nil)
	if err != nil {
		return nil, nil, err
	}
	req.Header.Set("User-Agent", s.userAgent)
	if isUAAHost(req.URL.Hostname()) {
		req.Header.Set("Cookie", s.cookie)
	}
	req.Header.Set("Accept", accept)
	req.Header.Set("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
	req.Header.Set("Referer", BaseURL+"/")
	resp, err := s.client.Do(req)
	if err != nil {
		return nil, nil, err
	}
	defer resp.Body.Close()
	body, readErr := io.ReadAll(io.LimitReader(resp.Body, limit))
	if readErr != nil {
		return nil, resp.Header, readErr
	}
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		text := string(body)
		if resp.StatusCode == http.StatusForbidden || resp.StatusCode == http.StatusServiceUnavailable || isUAAChallenge(text) {
			return nil, resp.Header, &verification.RequiredError{
				Message: fmt.Sprintf("UAA 返回 HTTP %d，登录或 Cloudflare 验证可能已失效: %s", resp.StatusCode, target),
			}
		}
		return nil, resp.Header, fmt.Errorf("GET %s returned %d: %s", target, resp.StatusCode, truncateText(text, 300))
	}
	if isUAAChallenge(string(body)) {
		return nil, resp.Header, &verification.RequiredError{
			Message: "UAA 返回了 Cloudflare 验证页: " + target,
		}
	}
	return body, resp.Header, nil
}

func isTransientHTTPError(err error) bool {
	if err == nil {
		return false
	}
	if errors.Is(err, context.Canceled) {
		return false
	}
	if errors.Is(err, io.ErrUnexpectedEOF) || errors.Is(err, io.EOF) || errors.Is(err, context.DeadlineExceeded) {
		return true
	}
	var networkErr net.Error
	if errors.As(err, &networkErr) && networkErr.Timeout() {
		return true
	}
	message := strings.ToLower(err.Error())
	for _, marker := range []string{
		"connection reset",
		"unexpected eof",
		"broken pipe",
		"use of closed network connection",
		"server closed idle connection",
		"http2: client connection lost",
	} {
		if strings.Contains(message, marker) {
			return true
		}
	}
	return false
}

// browserGet 只在纯 Go 请求被 Cloudflare 按指纹拦截时使用：
// 由已登录浏览器取回原始 HTML/JSON，后续解析仍然由 Go 完成。
func (s *httpSession) browserGet(ctx context.Context, target, accept string, limit int64) ([]byte, http.Header, error) {
	if s.page == nil {
		return nil, nil, fmt.Errorf("浏览器兜底需要页面会话")
	}
	resp, err := s.page.Goto(target, playwright.PageGotoOptions{
		WaitUntil: playwright.WaitUntilStateDomcontentloaded,
		Timeout:   playwright.Float(45000),
	})
	if err != nil {
		return nil, nil, err
	}
	content, _ := s.page.Content()
	if (resp != nil && resp.Status() >= 400) || isUAAChallenge(content) {
		if err := s.ensurePageReady(ctx, target); err != nil {
			return nil, nil, err
		}
		if _, err := s.page.Goto(target, playwright.PageGotoOptions{
			WaitUntil: playwright.WaitUntilStateDomcontentloaded,
			Timeout:   playwright.Float(45000),
		}); err != nil {
			return nil, nil, err
		}
	}
	var body []byte
	if isJSONAccept(accept) {
		value, err := s.page.Evaluate("() => document.body ? document.body.innerText : ''")
		if err != nil {
			return nil, nil, err
		}
		text, _ := value.(string)
		body = []byte(strings.TrimSpace(strings.TrimPrefix(text, "\ufeff")))
	} else {
		html, err := s.page.Content()
		if err != nil {
			return nil, nil, err
		}
		body = []byte(html)
	}
	if int64(len(body)) > limit {
		body = body[:limit]
	}
	if len(body) == 0 {
		return nil, nil, fmt.Errorf("浏览器兜底返回空内容: %s", target)
	}
	header := http.Header{}
	if isJSONAccept(accept) {
		header.Set("Content-Type", "application/json; charset=utf-8")
	} else {
		header.Set("Content-Type", "text/html; charset=utf-8")
	}
	return body, header, nil
}

func (s *httpSession) ensurePageReady(ctx context.Context, target string) error {
	ensure, ok := s.request["_ensure_page_ready"].(func(context.Context, playwright.Page, string, []string) (playwright.Page, error))
	if !ok {
		return &verification.RequiredError{Message: "需要人工完成 Cloudflare 验证: " + target}
	}
	_, err := ensure(ctx, s.page, target, nil)
	return err
}

func (s *httpSession) refreshCookies() error {
	if s.page == nil {
		return nil
	}
	cookies, err := s.page.Context().Cookies(uaaCookieURL)
	if err != nil {
		return err
	}
	header, _ := uaaCookieHeader(cookies)
	if header != "" {
		s.cookie = header
	}
	return nil
}

func isJSONAccept(accept string) bool {
	return strings.Contains(strings.ToLower(accept), "application/json")
}

// downloadCover 全量下载封面，不设大小上限（正文图片共用 downloadImage）。
func (s *httpSession) downloadCover(ctx context.Context, coverURL string) (CoverData, error) {
	if strings.TrimSpace(coverURL) == "" {
		return CoverData{}, nil
	}
	return DownloadImage(ctx, s.client, coverURL, nil)
}

func imageContentType(headerType string, body []byte) string {
	normalized := strings.ToLower(strings.TrimSpace(strings.Split(headerType, ";")[0]))
	if strings.HasPrefix(normalized, "image/") {
		return normalized
	}
	detected := strings.ToLower(strings.TrimSpace(strings.Split(http.DetectContentType(body), ";")[0]))
	if strings.HasPrefix(detected, "image/") {
		return detected
	}
	// 部分 CDN 把 webp 标成 application/octet-stream，按文件头兜底识别。
	if len(body) >= 12 && string(body[0:4]) == "RIFF" && string(body[8:12]) == "WEBP" {
		return "image/webp"
	}
	return ""
}

func uaaCookieHeader(cookies []playwright.Cookie) (string, int) {
	selected := map[string]playwright.Cookie{}
	for _, cookie := range cookies {
		if cookie.Name == "" || !isUAACookieDomain(cookie.Domain) {
			continue
		}
		previous, exists := selected[cookie.Name]
		if !exists || (strings.HasPrefix(previous.Domain, ".") && !strings.HasPrefix(cookie.Domain, ".")) {
			selected[cookie.Name] = cookie
		}
	}
	if len(selected) == 0 {
		return "", 0
	}
	names := make([]string, 0, len(selected))
	for name := range selected {
		names = append(names, name)
	}
	sort.Strings(names)
	parts := make([]string, 0, len(names))
	for _, name := range names {
		parts = append(parts, name+"="+selected[name].Value)
	}
	return strings.Join(parts, "; "), len(selected)
}

func isUAACookieDomain(domain string) bool {
	normalized := strings.TrimPrefix(strings.ToLower(strings.TrimSpace(domain)), ".")
	return normalized == "uaa.com" || strings.HasSuffix(normalized, ".uaa.com")
}

func isUAAHost(host string) bool {
	normalized := strings.ToLower(strings.TrimSpace(host))
	return normalized == "uaa.com" || strings.HasSuffix(normalized, ".uaa.com")
}

// resolveUAAProxy 只使用后端下发的 _uaa_proxy；为空即直连。
// 不再回退 CRAWLER_CLOAK_PROXY 或 http.ProxyFromEnvironment（§A7.2）。
func resolveUAAProxy(request map[string]any) (func(*http.Request) (*url.URL, error), string) {
	raw := strings.TrimSpace(stringValue(request, "_uaa_proxy"))
	if raw == "" {
		return nil, "direct"
	}
	proxyFunc := httpx.ProxyFuncFor(raw)
	if proxyFunc == nil {
		log.Printf("uaa http proxy %q is not usable by net/http; fallback to direct", raw)
		return nil, "direct"
	}
	if parsed, err := url.Parse(raw); err == nil && parsed.Host != "" {
		return proxyFunc, parsed.Host
	}
	return proxyFunc, "proxy"
}

func isUAAChallenge(value string) bool {
	markers := []string{
		"Just a moment",
		"cf-challenge",
		"cf-mitigated",
		"Checking your browser",
		"managed_checking_msg",
		"Attention Required",
		"Enable JavaScript and cookies",
	}
	for _, marker := range markers {
		if strings.Contains(value, marker) {
			return true
		}
	}
	return false
}

func truncateText(value string, limit int) string {
	if len(value) <= limit {
		return value
	}
	return value[:limit] + "..."
}
