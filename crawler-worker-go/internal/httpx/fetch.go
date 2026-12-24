package httpx

import (
	"context"
	"fmt"
	"io"
	"net/http"
	"strings"
	"time"
)

// Fetcher 是站点无关的 HTTP 直连抓取器：
// 自动带上 Cookie、UA、代理，命中验证页时刷新 Cookie 重试一次。
type Fetcher struct {
	UserAgent      string
	Proxy          string
	Cookies        *CookieProvider
	IsChallenge    func(body string) bool
	Timeout        time.Duration
	Referer        string
	Accept         string
	AcceptLanguage string
	// Headers 是浏览器自报的请求头基线（UA / Accept-Language / Client Hints），
	// 由 CDP 读取后注入，覆盖本文件里的默认值。
	Headers map[string]string
	// Recover 在"刷新 Cookie 后仍是验证页"时被调用：用浏览器过一次人机验证并回读 Cookie。
	// 返回空字符串表示放弃。未配置时行为与旧版一致（直接返回验证页）。
	Recover func(ctx context.Context, targetURL string) (string, error)
	// RequireCookie 为 true 时，Cookie 读取失败直接返回错误，避免把“未选到 profile”
	// 误报成 403/R-18 之类站点权限错误。
	RequireCookie bool
}

// Get 抓取页面，返回正文和状态码；验证页且 Cookie 可刷新时会自动重试一次。
func (f *Fetcher) Get(ctx context.Context, rawURL string) (string, int, error) {
	cookie := ""
	if f.Cookies != nil {
		value, loadErr := f.Cookies.Header(ctx)
		if loadErr != nil {
			if f.RequireCookie {
				return "", 0, fmt.Errorf("读取浏览器 Cookie 失败: %w", loadErr)
			}
		} else {
			cookie = value
		}
	}
	body, status, err := f.get(ctx, rawURL, cookie)
	if err != nil {
		return "", status, err
	}
	if status == http.StatusOK && !f.challenged(body) {
		return body, status, nil
	}
	if f.Cookies != nil {
		fresh, refreshErr := f.Cookies.Refresh(ctx)
		if refreshErr == nil && fresh != "" && fresh != cookie {
			body, status, err = f.get(ctx, rawURL, fresh)
			if err != nil {
				return "", status, err
			}
			if status == http.StatusOK && !f.challenged(body) {
				return body, status, nil
			}
		}
	}
	// 刷新后仍是验证页：让浏览器真的过一次验证，再回读 Cookie 重试。
	// cf_clearance 过期后只有这条路能恢复，纯 HTTP 重试永远不会过。
	if f.Recover != nil {
		recovered, recoverErr := f.Recover(ctx, rawURL)
		if recoverErr == nil && recovered != "" {
			if f.Cookies != nil {
				f.Cookies.Store(recovered)
			}
			body, status, err = f.get(ctx, rawURL, recovered)
			if err != nil {
				return "", status, err
			}
			return body, status, nil
		}
	}
	return body, status, nil
}

func (f *Fetcher) challenged(body string) bool {
	return f.IsChallenge != nil && f.IsChallenge(body)
}

func (f *Fetcher) get(ctx context.Context, rawURL, cookie string) (string, int, error) {
	timeout := f.Timeout
	if timeout <= 0 {
		timeout = 45 * time.Second
	}
	transport := &http.Transport{}
	// 显式设置 Proxy：为空即直连。不能留空 Transport 或使用 DefaultTransport，否则会读环境变量代理。
	transport.Proxy = ProxyFuncFor(f.Proxy)
	if strings.TrimSpace(f.Proxy) != "" && transport.Proxy == nil {
		return "", 0, fmt.Errorf("解析代理失败: %s", f.Proxy)
	}
	client := &http.Client{Timeout: timeout, Transport: transport}
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, rawURL, nil)
	if err != nil {
		return "", 0, err
	}
	if f.UserAgent != "" {
		req.Header.Set("User-Agent", f.UserAgent)
	}
	if cookie != "" {
		req.Header.Set("Cookie", cookie)
	}
	accept := f.Accept
	if accept == "" {
		accept = "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"
	}
	acceptLanguage := f.AcceptLanguage
	if acceptLanguage == "" {
		acceptLanguage = "zh-CN,zh;q=0.9"
	}
	req.Header.Set("Accept", accept)
	req.Header.Set("Accept-Language", acceptLanguage)
	if f.Referer != "" {
		req.Header.Set("Referer", f.Referer)
	}
	// 浏览器自报的请求头最后覆盖：UA / Accept-Language / Client Hints 必须与
	// 签发 cf_clearance 的浏览器一致，否则会被判成验证页。
	for key, value := range f.Headers {
		if strings.TrimSpace(key) == "" || strings.TrimSpace(value) == "" {
			continue
		}
		req.Header.Set(key, value)
	}
	resp, err := client.Do(req)
	if err != nil {
		return "", 0, err
	}
	defer resp.Body.Close()
	body, err := io.ReadAll(resp.Body)
	if err != nil {
		return "", resp.StatusCode, err
	}
	return string(body), resp.StatusCode, nil
}
