package pixiv

import (
	"context"
	"fmt"
	"net/http"
	"strings"
	"time"

	"file-sync-system/crawler-worker-go/internal/httpx"
)

const (
	defaultUserAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/146.0.0.0 Safari/537.36"
	jsonAccept       = "application/json, text/plain, */*"
	imageAccept      = "image/avif,image/webp,image/*,*/*;q=0.8"
)

type httpSession struct {
	fetcher *httpx.Fetcher
	request map[string]any
}

func newHTTPSession(request map[string]any) (*httpSession, error) {
	provider, _ := request["_http_cookie_provider"].(*httpx.CookieProvider)
	if provider == nil {
		if fallback, _ := request["_http_cookie"].(string); strings.TrimSpace(fallback) != "" {
			provider = httpx.NewCookieProvider(httpx.StaticCookieSource{Value: fallback}, 0)
		}
	}
	if provider == nil {
		return nil, ErrLoginRequired
	}
	userAgent, _ := request["_http_user_agent"].(string)
	if strings.TrimSpace(userAgent) == "" {
		userAgent = defaultUserAgent
	}
	// 代理只来自后端 runtime-config 下发的 _http_proxy；站点 options.proxy 已废弃（V7 删除）。
	proxyAddr, _ := request["_http_proxy"].(string)
	acceptLanguage := "zh-CN,zh;q=0.9,ja;q=0.8"
	if options, ok := request["_site_options"].(map[string]any); ok {
		if value, ok := options["acceptLanguage"].(string); ok && strings.TrimSpace(value) != "" {
			acceptLanguage = value
		}
	}
	return &httpSession{
		fetcher: &httpx.Fetcher{
			UserAgent:      userAgent,
			Proxy:          proxyAddr,
			Cookies:        provider,
			Referer:        BaseURL + "/",
			Accept:         jsonAccept,
			AcceptLanguage: acceptLanguage,
			Timeout:        45 * time.Second,
			IsChallenge:    looksLikeChallenge,
			RequireCookie:  true,
		},
		request: request,
	}, nil
}

func (s *httpSession) get(ctx context.Context, target string) ([]byte, error) {
	body, status, err := s.fetcher.Get(ctx, target)
	if err != nil {
		return nil, fmt.Errorf("Pixiv 请求失败: %w", err)
	}
	switch status {
	case http.StatusOK:
		if looksLikeChallenge(body) {
			return nil, ErrChallenge
		}
		return []byte(body), nil
	case http.StatusBadRequest:
		return nil, ErrLoginRequired
	case http.StatusForbidden:
		if looksLikeChallenge(body) {
			return nil, ErrChallenge
		}
		lowered := strings.ToLower(body)
		if strings.Contains(lowered, "r-18") || strings.Contains(lowered, "r18") {
			return nil, ErrR18Disabled
		}
		message := strings.TrimSpace(body)
		if len(message) > 200 {
			message = message[:200]
		}
		return nil, fmt.Errorf("Pixiv HTTP 403: %s", message)
	case http.StatusTooManyRequests:
		return nil, ErrRateLimited
	case http.StatusNotFound:
		// 作品/系列被删除、转为不公开，或 id 属于非小说作品：接口返回 {"error":true,"body":[]}。
		return nil, ErrNotFound
	default:
		return nil, fmt.Errorf("Pixiv HTTP %d: %s", status, strings.TrimSpace(body))
	}
}

func (s *httpSession) getText(ctx context.Context, target string) (string, error) {
	body, err := s.get(ctx, target)
	if err != nil {
		return "", err
	}
	return string(body), nil
}

func (s *httpSession) downloadCover(ctx context.Context, target string) ([]byte, string, error) {
	fetcher := *s.fetcher
	fetcher.Accept = imageAccept
	fetcher.IsChallenge = nil
	body, status, err := fetcher.Get(ctx, target)
	if err != nil {
		return nil, "", err
	}
	if status != http.StatusOK {
		return nil, "", fmt.Errorf("Pixiv 封面 HTTP %d", status)
	}
	mime := http.DetectContentType([]byte(body))
	return []byte(body), mime, nil
}

func looksLikeChallenge(body string) bool {
	lowered := strings.ToLower(body)
	for _, marker := range []string{"cf-mitigated", "just a moment", "verify you are human", "challenges.cloudflare.com", "cf_chl_opt"} {
		if strings.Contains(lowered, marker) {
			return true
		}
	}
	return false
}
