package browser

import (
	"context"
	"fmt"
	"net/url"
	"strings"
	"time"

	"github.com/playwright-community/playwright-go"
)

// RenderHTML 通过 CDP 连接一个「已经在运行」的浏览器会话，导航到 targetURL 并返回
// page.Content() 得到的渲染后完整 HTML。
//
// 它与 cdp.go / connection.go 使用同一套 playwright-go 连接方式（ConnectOverCDP +
// Contexts()[0] + NewPage + Goto + Content），但刻意保持只读语义：
//   - 不启动、不停止、不重启、不创建 Profile，也不改写它的代理；
//   - 本次请求携带的 cookie 通过 session.go 的 CookieParams/ExtraHTTPHeaders 注入；
//   - 用完只关闭自己新建的 Page（复用已有 context 时不关闭它）。
func RenderHTML(ctx context.Context, cdpURL string, targetURL string, cookie string, timeout time.Duration) (string, error) {
	if timeout <= 0 {
		timeout = 30 * time.Second
	}
	if err := ctx.Err(); err != nil {
		return "", err
	}

	// cookie 串纯字符串处理，先组装成 SessionBundle 以便复用 session.go 的实现。
	bundle := buildRenderSessionBundle(targetURL, cookie)

	pw, err := playwright.Run()
	if err != nil {
		return "", fmt.Errorf("启动 playwright driver 失败: %w", err)
	}
	defer func() { _ = pw.Stop() }()

	timeoutMs := float64(timeout.Milliseconds())
	browserSession, err := pw.Chromium.ConnectOverCDP(cdpURL, playwright.BrowserTypeConnectOverCDPOptions{
		Timeout: playwright.Float(timeoutMs),
	})
	if err != nil {
		return "", fmt.Errorf("连接浏览器 CDP 失败: %w", err)
	}
	// connectOverCDP 的 Close 只断开连接，不会关闭浏览器/Profile。
	defer func() { _ = browserSession.Close() }()

	contexts := browserSession.Contexts()
	var browserContext playwright.BrowserContext
	if len(contexts) > 0 {
		browserContext = contexts[0]
	} else {
		browserContext, err = browserSession.NewContext(ContextOptions(bundle))
		if err != nil {
			return "", fmt.Errorf("创建浏览器上下文失败: %w", err)
		}
		defer func() { _ = browserContext.Close() }()
	}

	if err := ctx.Err(); err != nil {
		return "", err
	}

	if cookies := CookieParams(bundle); len(cookies) > 0 {
		if err := browserContext.AddCookies(cookies); err != nil {
			return "", fmt.Errorf("注入 Cookie 失败: %w", err)
		}
	}
	if headers := ExtraHTTPHeaders(bundle); len(headers) > 0 {
		if err := browserContext.SetExtraHTTPHeaders(headers); err != nil {
			return "", fmt.Errorf("注入请求头失败: %w", err)
		}
	}

	page, err := browserContext.NewPage()
	if err != nil {
		return "", fmt.Errorf("创建页面失败: %w", err)
	}
	defer func() { _ = page.Close() }()
	page.SetDefaultTimeout(timeoutMs)

	if _, err := page.Goto(targetURL, playwright.PageGotoOptions{
		Timeout: playwright.Float(timeoutMs),
	}); err != nil {
		return "", fmt.Errorf("页面导航失败: %w", err)
	}
	if err := ctx.Err(); err != nil {
		return "", err
	}
	html, err := page.Content()
	if err != nil {
		return "", fmt.Errorf("读取页面 HTML 失败: %w", err)
	}
	return html, nil
}

// buildRenderSessionBundle 把 "a=1; b=2" 形式的 cookie 串按目标 URL 的域拆成
// SessionBundle，从而直接复用 session.go 的 CookieParams / ExtraHTTPHeaders /
// ContextOptions，不在本文件另写一套 cookie 注入逻辑。
func buildRenderSessionBundle(targetURL, cookie string) SessionBundle {
	bundle := SessionBundle{}
	domain := ""
	if parsed, err := url.Parse(targetURL); err == nil {
		domain = strings.TrimPrefix(parsed.Hostname(), ".")
	}
	if domain == "" {
		return bundle
	}
	for _, part := range strings.Split(cookie, ";") {
		part = strings.TrimSpace(part)
		name, value, ok := strings.Cut(part, "=")
		if !ok || strings.TrimSpace(name) == "" {
			continue
		}
		bundle.Payload.Cookies = append(bundle.Payload.Cookies, SessionCookie{
			Name:   strings.TrimSpace(name),
			Value:  strings.TrimSpace(value),
			Domain: domain,
			Path:   "/",
		})
	}
	return bundle
}
