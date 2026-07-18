package browser

import (
	"bytes"
	"context"
	"fmt"
	"io"
	"time"

	"github.com/playwright-community/playwright-go"
)

type SmokeOptions struct {
	CDPURL           string
	Headers          map[string]string
	URL              string
	Selector         string
	ClickSelector    string
	DownloadURL      string
	DownloadMaxBytes int
	PageTimeout      time.Duration
	SessionBundle    SessionBundle
}

type SmokeResult struct {
	Title           string
	HTMLLength      int
	SelectorCount   int
	DownloadedBytes int
}

func RunSmoke(ctx context.Context, options SmokeOptions) (SmokeResult, error) {
	if options.URL == "" {
		return SmokeResult{}, fmt.Errorf("smoke URL is required")
	}
	pw, err := playwright.Run()
	if err != nil {
		return SmokeResult{}, err
	}
	defer pw.Stop()

	browser, err := pw.Chromium.ConnectOverCDP(options.CDPURL, playwright.BrowserTypeConnectOverCDPOptions{
		Headers: options.Headers,
		Timeout: playwright.Float(float64(options.PageTimeout.Milliseconds())),
	})
	if err != nil {
		return SmokeResult{}, err
	}
	defer browser.Close()

	contexts := browser.Contexts()
	var browserContext playwright.BrowserContext
	if len(contexts) > 0 {
		browserContext = contexts[0]
	} else {
		browserContext, err = browser.NewContext(ContextOptions(options.SessionBundle))
		if err != nil {
			return SmokeResult{}, err
		}
	}
	if err := ApplySessionBundle(browserContext, options.SessionBundle); err != nil {
		return SmokeResult{}, err
	}

	page, err := browserContext.NewPage()
	if err != nil {
		return SmokeResult{}, err
	}
	defer page.Close()
	page.SetDefaultTimeout(float64(options.PageTimeout.Milliseconds()))

	if _, err := page.Goto(options.URL, playwright.PageGotoOptions{
		Timeout: playwright.Float(float64(options.PageTimeout.Milliseconds())),
	}); err != nil {
		return SmokeResult{}, err
	}
	if options.ClickSelector != "" {
		if err := page.Locator(options.ClickSelector).First().Click(); err != nil {
			return SmokeResult{}, err
		}
	}
	html, err := page.Content()
	if err != nil {
		return SmokeResult{}, err
	}
	selector := options.Selector
	if selector == "" {
		selector = "body"
	}
	count, err := page.Locator(selector).Count()
	if err != nil {
		return SmokeResult{}, err
	}

	result := SmokeResult{
		Title:         mustString(page.Title()),
		HTMLLength:    len(html),
		SelectorCount: count,
	}
	if options.DownloadURL != "" {
		downloaded, err := DownloadWithContext(ctx, browserContext, options.DownloadURL, options.DownloadMaxBytes)
		if err != nil {
			return SmokeResult{}, err
		}
		result.DownloadedBytes = downloaded
	}
	return result, nil
}

func ApplySessionBundle(context playwright.BrowserContext, bundle SessionBundle) error {
	cookies := CookieParams(bundle)
	if len(cookies) > 0 {
		if err := context.AddCookies(cookies); err != nil {
			return err
		}
	}
	headers := ExtraHTTPHeaders(bundle)
	if len(headers) > 0 {
		if err := context.SetExtraHTTPHeaders(headers); err != nil {
			return err
		}
	}
	return nil
}

func DownloadWithContext(ctx context.Context, browserContext playwright.BrowserContext, url string, maxBytes int) (int, error) {
	if maxBytes <= 0 {
		return 0, fmt.Errorf("download max bytes must be positive")
	}
	req, err := browserContext.Request().Get(url)
	if err != nil {
		return 0, err
	}
	defer req.Dispose()
	body, err := req.Body()
	if err != nil {
		return 0, err
	}
	select {
	case <-ctx.Done():
		return 0, ctx.Err()
	default:
	}
	reader := io.LimitReader(bytesReader(body), int64(maxBytes)+1)
	limited, err := io.ReadAll(reader)
	if err != nil {
		return 0, err
	}
	if len(limited) > maxBytes {
		return 0, fmt.Errorf("download exceeds max bytes: %d", maxBytes)
	}
	return len(limited), nil
}

func mustString(value string, err error) string {
	if err != nil {
		return ""
	}
	return value
}

func bytesReader(body []byte) io.Reader {
	return bytes.NewReader(body)
}
