// Package httpx 提供 HTTP 直连抓取的公共能力：Cookie 缓存/刷新、带验证页重试的请求。
// 任何站点适配器只要提供 Cookie 来源和验证页判定，就能复用这套逻辑。
package httpx

import (
	"context"
	"strings"
	"sync"
	"time"
)

// CookieSource 从外部读取某个站点的 Cookie（例如 CloakBrowser 的浏览器 profile）。
type CookieSource interface {
	Load(ctx context.Context) (string, error)
}

// CookieProvider 给 Cookie 加缓存：正常情况下直接返回缓存，
// 遇到验证页时调用 Refresh 强制从来源重新读取。
type CookieProvider struct {
	source CookieSource
	ttl    time.Duration

	mu     sync.Mutex
	cached string
	at     time.Time
}

func NewCookieProvider(source CookieSource, ttl time.Duration) *CookieProvider {
	if ttl <= 0 {
		ttl = 10 * time.Minute
	}
	return &CookieProvider{source: source, ttl: ttl}
}

// Header 返回可用 Cookie；缓存过期或为空时回源读取。
func (p *CookieProvider) Header(ctx context.Context) (string, error) {
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.cached != "" && time.Since(p.at) < p.ttl {
		return p.cached, nil
	}
	return p.loadLocked(ctx)
}

// Refresh 忽略缓存，强制回源读取并更新缓存。
func (p *CookieProvider) Refresh(ctx context.Context) (string, error) {
	p.mu.Lock()
	defer p.mu.Unlock()
	return p.loadLocked(ctx)
}

// Store 用外部刚取到的新 Cookie（例如过完人机验证后回读的）覆盖缓存，
// 避免后续请求继续用已经失效的旧值。
func (p *CookieProvider) Store(value string) {
	value = strings.TrimSpace(value)
	if value == "" {
		return
	}
	p.mu.Lock()
	defer p.mu.Unlock()
	p.cached = value
	p.at = time.Now()
}

// Func 返回适配器使用的 (force bool) (string, error) 形式，方便放进 request。
func (p *CookieProvider) Func() func(force bool) (string, error) {
	return func(force bool) (string, error) {
		if force {
			return p.Refresh(context.Background())
		}
		return p.Header(context.Background())
	}
}

func (p *CookieProvider) loadLocked(ctx context.Context) (string, error) {
	value, err := p.source.Load(ctx)
	value = strings.TrimSpace(value)
	if err != nil {
		if p.cached != "" {
			return p.cached, nil
		}
		return "", err
	}
	if value == "" {
		if p.cached != "" {
			return p.cached, nil
		}
		return "", nil
	}
	p.cached = value
	p.at = time.Now()
	return value, nil
}

// StaticCookieSource 用于环境变量/配置里的兜底 Cookie。
type StaticCookieSource struct {
	Value string
}

func (s StaticCookieSource) Load(context.Context) (string, error) {
	return s.Value, nil
}
