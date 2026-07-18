package smoke

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"net/url"

	"github.com/playwright-community/playwright-go"

	"file-sync-system/crawler-worker-go/internal/model"
)

type Adapter struct{}

func New() *Adapter {
	return &Adapter{}
}

func (a *Adapter) SiteCode() string {
	return "smoke"
}

func (a *Adapter) AllowedDomains() []string {
	return []string{}
}

func (a *Adapter) NormalContentSelectors() []string {
	return []string{"body"}
}

func (a *Adapter) BuildListURLs(request map[string]any) ([]string, error) {
	scope, _ := request["scope"].(map[string]any)
	startURL, _ := scope["startUrl"].(string)
	if startURL == "" {
		startURL = "https://example.com"
	}
	return []string{startURL}, nil
}

func (a *Adapter) DiscoverDetails(ctx context.Context, page playwright.Page, currentURL string, _ map[string]any) ([]model.DetailRef, error) {
	if _, err := page.Goto(currentURL, playwright.PageGotoOptions{WaitUntil: playwright.WaitUntilStateDomcontentloaded}); err != nil {
		return nil, err
	}
	select {
	case <-ctx.Done():
		return nil, ctx.Err()
	default:
	}
	parsed, _ := url.Parse(currentURL)
	sourceID := parsed.Host + parsed.Path
	if sourceID == "" {
		sourceID = currentURL
	}
	return []model.DetailRef{{SiteCode: "smoke", SourceID: sourceID, SourceURL: currentURL, Title: "Smoke Page"}}, nil
}

func (a *Adapter) ParseDetail(ctx context.Context, page playwright.Page, ref model.DetailRef, _ map[string]any) ([]model.Article, error) {
	if _, err := page.Goto(ref.SourceURL, playwright.PageGotoOptions{WaitUntil: playwright.WaitUntilStateDomcontentloaded}); err != nil {
		return nil, err
	}
	html, err := page.Content()
	if err != nil {
		return nil, err
	}
	select {
	case <-ctx.Done():
		return nil, ctx.Err()
	default:
	}
	hash := sha256.Sum256([]byte(html))
	return []model.Article{{
		SiteCode:    "smoke",
		SourceID:    ref.SourceID,
		SourceURL:   ref.SourceURL,
		Title:       ref.Title,
		ContentHTML: html,
		ContentHash: hex.EncodeToString(hash[:]),
	}}, nil
}
