package adapter

import (
	"context"

	"github.com/playwright-community/playwright-go"

	"file-sync-system/crawler-worker-go/internal/model"
)

type SiteAdapter interface {
	SiteCode() string
	AllowedDomains() []string
	NormalContentSelectors() []string
	BuildListURLs(request map[string]any) ([]string, error)
	DiscoverDetails(ctx context.Context, page playwright.Page, url string, request map[string]any) ([]model.DetailRef, error)
	ParseDetail(ctx context.Context, page playwright.Page, ref model.DetailRef, request map[string]any) ([]model.Article, error)
}

type DetailRefGrouper interface {
	GroupDetailRefs(refs []model.DetailRef, request map[string]any) []model.DetailRef
}

type RuleRefresher interface {
	RefreshRules(ctx context.Context, request map[string]any) error
}
