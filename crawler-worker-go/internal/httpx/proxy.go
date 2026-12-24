// Package httpx 的代理约定：爬虫请求的代理只有两个来源 —— 后端下发的有效代理，
// 或者不使用代理（直连）。绝不读取 HTTP_PROXY / HTTPS_PROXY / CRAWLER_*_PROXY 环境变量。
package httpx

import (
	"net/http"
	"net/url"
	"strings"
)

// ProxyKeys 是 request 中承载有效代理的键：_http_proxy 给站点 HTTP 抓取，
// _uaa_proxy 给 UAA App 接口。两者都由后端 runtime-config 下发。
var ProxyKeys = []string{"_http_proxy", "_uaa_proxy"}

// ProxyFunc 返回可直接赋给 http.Transport.Proxy 的函数。
//
// 返回值语义与 net/http 一致：
//   - 返回 nil：直连（Go 不会再去读环境变量）
//   - 返回 http.ProxyURL(...)：使用该代理
//
// 因此所有爬虫用的 http.Client 都必须显式设置 Transport.Proxy = httpx.ProxyFunc(request)，
// 不能留空（留空时 Go 用的是 DefaultTransport，它会读环境变量）。
func ProxyFunc(request map[string]any) func(*http.Request) (*url.URL, error) {
	for _, key := range ProxyKeys {
		if value, ok := request[key].(string); ok {
			if fn := ProxyFuncFor(value); fn != nil {
				return fn
			}
		}
	}
	return nil
}

// ProxyFuncFor 按代理地址生成 Proxy 函数；空地址或非法地址返回 nil（直连）。
func ProxyFuncFor(raw string) func(*http.Request) (*url.URL, error) {
	raw = strings.TrimSpace(raw)
	if raw == "" {
		return nil
	}
	parsed, err := url.Parse(raw)
	if err != nil || parsed.Host == "" {
		return nil
	}
	switch strings.ToLower(parsed.Scheme) {
	case "http", "https", "socks5", "socks5h":
		return http.ProxyURL(parsed)
	default:
		return nil
	}
}

// ProxyLabel 返回日志用的代理标识（host:port 或 direct），不含认证信息。
func ProxyLabel(request map[string]any) string {
	for _, key := range ProxyKeys {
		value, ok := request[key].(string)
		if !ok || strings.TrimSpace(value) == "" {
			continue
		}
		if parsed, err := url.Parse(strings.TrimSpace(value)); err == nil && parsed.Host != "" {
			return parsed.Host
		}
		return strings.TrimSpace(value)
	}
	return "direct"
}
