package adapter

import (
	"context"

	"github.com/playwright-community/playwright-go"

	"file-sync-system/crawler-worker-go/internal/model"
)

// Metadata 是适配器的静态信息：注册表 key、允许域名与兜底正文选择器。
// 实际类型定义在 model 包，避免 adapter 与具体适配器包互相 import。
type Metadata = model.Metadata

type SiteAdapter interface {
	Metadata() model.Metadata
	BuildListURLs(request map[string]any) ([]string, error)
	DiscoverDetails(ctx context.Context, page playwright.Page, url string, request map[string]any) ([]model.DetailRef, error)
	ParseDetail(ctx context.Context, page playwright.Page, ref model.DetailRef, request map[string]any) ([]model.Article, error)
}

// Code 返回适配器注册表 key，供日志、比较与数据归属使用。
func Code(a SiteAdapter) string {
	if a == nil {
		return ""
	}
	return a.Metadata().Code
}

type DetailRefGrouper interface {
	GroupDetailRefs(refs []model.DetailRef, request map[string]any) []model.DetailRef
}

// ListPageEnumerator 用于“全部”列表页模式：适配器读取第一页的分页信息后返回所有列表页 URL。
type ListPageEnumerator interface {
	EnumerateListURLs(ctx context.Context, page playwright.Page, request map[string]any) ([]string, error)
}

// DirectHTTPAdapter 表示适配器可以不依赖 Playwright，直接用 HTTP 抓取页面。
type DirectHTTPAdapter interface {
	UseDirectHTTP(request map[string]any) bool
	FetchHTTP(ctx context.Context, rawURL string, request map[string]any) (string, error)
}

type RuleRefresher interface {
	RefreshRules(ctx context.Context, request map[string]any) error
}

// CookieFunc 返回站点 Cookie；force=true 表示强制刷新（例如命中人机验证页）。
type CookieFunc func(force bool) (string, error)

// HTTPCookieSite 由支持 HTTP 直连的站点适配器实现，返回 Cookie 所属域名，
// 供公共 Cookie 组件（internal/httpx）按站点复用。
type HTTPCookieSite interface {
	HTTPCookieDomain() string
}
