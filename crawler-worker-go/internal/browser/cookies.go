package browser

import (
	"context"
	"encoding/json"
	"fmt"
	"strings"

	"github.com/playwright-community/playwright-go"

	"file-sync-system/crawler-worker-go/internal/config"
)

// ReadSiteCookies 通过 CloakBrowser Manager 的 CDP 读取现有 profile 的 Cookie。
// 与 UAA 适配器从 page.Context().Cookies() 取 Cookie 是同一套机制，只是这里不落页面：
// 直接 connectOverCDP 读取、断开，用于 HTTP 直连模式。
func ReadSiteCookies(ctx context.Context, cfg config.Config, siteCode, domainSuffix string) (string, error) {
	client := NewManagerClient(cfg)
	profile, ok, err := client.FindSiteProfile(ctx, cfg, SessionBundle{SiteCode: siteCode}, siteCode)
	if err != nil {
		return "", err
	}
	if !ok {
		return "", fmt.Errorf("没有可用的 %s profile", siteCode)
	}
	return readCookiesFromProfile(ctx, client, profile, domainSuffix)
}

// ReadSiteCookiesByProfile 直接使用任务选中的现有 profile（ID 或完整 name）通过 CDP 读取 Cookie。
func ReadSiteCookiesByProfile(ctx context.Context, cfg config.Config, profileRef, domainSuffix string) (string, error) {
	client := NewManagerClient(cfg)
	profile, ok, err := client.FindProfileByRef(ctx, profileRef)
	if err != nil {
		return "", err
	}
	if !ok {
		return "", fmt.Errorf("没有找到浏览器 profile: %s", profileRef)
	}
	if !strings.EqualFold(profile.Status, "running") {
		if _, err := client.LaunchProfile(ctx, profile.ID); err != nil {
			return "", fmt.Errorf("启动浏览器 profile 失败: %w", err)
		}
		status, err := client.WaitForRunning(ctx, profile.ID, cfg.CloakManagerLaunchTimeout)
		if err != nil {
			return "", fmt.Errorf("等待浏览器 profile 启动失败: %w", err)
		}
		if status.CDPURL != "" {
			profile.CDPURL = status.CDPURL
		}
	}
	return readCookiesFromProfile(ctx, client, profile, domainSuffix)
}

func readCookiesFromProfile(ctx context.Context, client *ManagerClient, profile Profile, domainSuffix string) (string, error) {
	cdpURL := client.AbsoluteURL(fmt.Sprintf("/api/profiles/%s/cdp", profile.ID))

	pw, err := playwright.Run()
	if err != nil {
		return "", fmt.Errorf("启动 playwright driver 失败: %w", err)
	}
	defer func() { _ = pw.Stop() }()

	connectCtx, cancel := context.WithTimeout(ctx, 20e9)
	defer cancel()
	browser, err := pw.Chromium.ConnectOverCDP(cdpURL, playwright.BrowserTypeConnectOverCDPOptions{
		Timeout: playwright.Float(15000),
	})
	if err != nil {
		return "", fmt.Errorf("连接 CloakBrowser CDP 失败: %w", err)
	}
	// connectOverCDP 的 Close 只断开连接，不会关闭浏览器。
	defer func() { _ = browser.Close() }()

	contexts := browser.Contexts()
	if len(contexts) == 0 {
		return "", fmt.Errorf("profile 没有浏览器上下文")
	}
	cookies, err := contexts[0].Cookies()
	if err != nil {
		return "", fmt.Errorf("读取浏览器 Cookie 失败: %w", err)
	}
	select {
	case <-connectCtx.Done():
		return "", connectCtx.Err()
	default:
	}

	parts := make([]string, 0, len(cookies))
	for _, cookie := range cookies {
		if cookie.Name == "" {
			continue
		}
		if domainSuffix != "" && !strings.Contains(cookie.Domain, domainSuffix) {
			continue
		}
		parts = append(parts, cookie.Name+"="+cookie.Value)
	}
	if len(parts) == 0 {
		return "", fmt.Errorf("profile 中没有 %s 的 Cookie", domainSuffix)
	}
	return strings.Join(parts, "; "), nil
}

// CDPCookieSource 把 CDP 读取适配成 httpx.CookieSource，供任何站点复用。
type CDPCookieSource struct {
	Cfg        config.Config
	SiteCode   string
	ProfileRef string
	Domain     string
}

func (s CDPCookieSource) Load(ctx context.Context) (string, error) {
	if strings.TrimSpace(s.Cfg.CloakManagerURL) == "" {
		// 没配 CloakBrowser Manager（纯 HTTP 直连部署）时会直接请求 ""，错误还会被
		// 「使用直连」判定当成任务级失败。这里明确回一句可读的原因，让调用方按未登录处理。
		return "", fmt.Errorf("未配置 CLOAK_MANAGER_URL，无法从浏览器 profile 读取 Cookie")
	}
	if strings.TrimSpace(s.ProfileRef) != "" {
		return ReadSiteCookiesByProfile(ctx, s.Cfg, s.ProfileRef, s.Domain)
	}
	return ReadSiteCookies(ctx, s.Cfg, s.SiteCode, s.Domain)
}

// ProfileSession 是 CDP 浏览器自报的请求头基线（UA + 语言 + Client Hints）。
// HTTP 直连时必须用它，不能用写死的常量：实测同一批 Cookie 下浏览器真实 UA 返回 200，
// 写死的 Chrome/146 或不发 UA 都会被 Cloudflare 判成人机验证页。
type ProfileSession struct {
	UserAgent string
	Headers   map[string]string
}

// ReadProfileSession 通过 CDP 读取 profile 浏览器的 UA 与配套请求头，读完只断开连接，不导航页面。
func ReadProfileSession(ctx context.Context, cfg config.Config, profileRef string) (ProfileSession, error) {
	client := NewManagerClient(cfg)
	profile, ok, err := client.FindProfileByRef(ctx, profileRef)
	if err != nil {
		return ProfileSession{}, err
	}
	if !ok {
		return ProfileSession{}, fmt.Errorf("没有找到浏览器 profile: %s", profileRef)
	}
	if !strings.EqualFold(profile.Status, "running") {
		if _, err := client.LaunchProfile(ctx, profile.ID); err != nil {
			return ProfileSession{}, fmt.Errorf("启动浏览器 profile 失败: %w", err)
		}
		if _, err := client.WaitForRunning(ctx, profile.ID, cfg.CloakManagerLaunchTimeout); err != nil {
			return ProfileSession{}, fmt.Errorf("等待浏览器 profile 启动失败: %w", err)
		}
	}
	cdpURL := client.AbsoluteURL(fmt.Sprintf("/api/profiles/%s/cdp", profile.ID))

	pw, err := playwright.Run()
	if err != nil {
		return ProfileSession{}, fmt.Errorf("启动 playwright driver 失败: %w", err)
	}
	defer func() { _ = pw.Stop() }()

	connectCtx, cancel := context.WithTimeout(ctx, 20e9)
	defer cancel()
	browserSession, err := pw.Chromium.ConnectOverCDP(cdpURL, playwright.BrowserTypeConnectOverCDPOptions{
		Timeout: playwright.Float(15000),
	})
	if err != nil {
		return ProfileSession{}, fmt.Errorf("连接 CloakBrowser CDP 失败: %w", err)
	}
	// connectOverCDP 的 Close 只断开连接，不会关闭浏览器。
	defer func() { _ = browserSession.Close() }()

	contexts := browserSession.Contexts()
	if len(contexts) == 0 {
		return ProfileSession{}, fmt.Errorf("profile 没有浏览器上下文")
	}
	pages := contexts[0].Pages()
	var page playwright.Page
	if len(pages) > 0 {
		page = pages[0]
	} else {
		created, createErr := contexts[0].NewPage()
		if createErr != nil {
			return ProfileSession{}, fmt.Errorf("创建临时页面失败: %w", createErr)
		}
		page = created
		defer func() { _ = page.Close() }()
	}
	value, err := page.Evaluate(`() => {
		const d = navigator.userAgentData || null;
		return JSON.stringify({
			ua: navigator.userAgent,
			language: navigator.language,
			languages: navigator.languages || [],
			brands: d ? d.brands : null,
			platform: d ? d.platform : null,
			mobile: d ? d.mobile : null
		});
	}`)
	if err != nil {
		return ProfileSession{}, fmt.Errorf("读取浏览器请求头基线失败: %w", err)
	}
	select {
	case <-connectCtx.Done():
		return ProfileSession{}, connectCtx.Err()
	default:
	}
	return parseProfileSession(fmt.Sprint(value))
}

func parseProfileSession(raw string) (ProfileSession, error) {
	var info struct {
		UserAgent string   `json:"ua"`
		Language  string   `json:"language"`
		Languages []string `json:"languages"`
		Brands    []struct {
			Brand   string `json:"brand"`
			Version string `json:"version"`
		} `json:"brands"`
		Platform string `json:"platform"`
		Mobile   *bool  `json:"mobile"`
	}
	if err := json.Unmarshal([]byte(raw), &info); err != nil {
		return ProfileSession{}, fmt.Errorf("解析浏览器请求头基线失败: %w", err)
	}
	ua := strings.TrimSpace(info.UserAgent)
	if ua == "" {
		return ProfileSession{}, fmt.Errorf("profile 返回空 UA")
	}
	headers := map[string]string{"User-Agent": ua}
	if languages := cleanLanguages(info.Languages); len(languages) > 0 {
		headers["Accept-Language"] = strings.Join(languages, ",")
	} else if language := strings.TrimSpace(info.Language); language != "" {
		headers["Accept-Language"] = language
	}
	// Client Hints：只有浏览器提供了 userAgentData 才发，避免和 UA 自相矛盾。
	if len(info.Brands) > 0 {
		parts := make([]string, 0, len(info.Brands))
		for _, brand := range info.Brands {
			if strings.TrimSpace(brand.Brand) == "" {
				continue
			}
			parts = append(parts, fmt.Sprintf(`"%s";v="%s"`, brand.Brand, brand.Version))
		}
		if len(parts) > 0 {
			headers["sec-ch-ua"] = strings.Join(parts, ", ")
			mobile := "?0"
			if info.Mobile != nil && *info.Mobile {
				mobile = "?1"
			}
			headers["sec-ch-ua-mobile"] = mobile
			if platform := strings.TrimSpace(info.Platform); platform != "" {
				headers["sec-ch-ua-platform"] = fmt.Sprintf(`"%s"`, platform)
			}
		}
	}
	return ProfileSession{UserAgent: ua, Headers: headers}, nil
}

func cleanLanguages(values []string) []string {
	seen := map[string]struct{}{}
	result := make([]string, 0, len(values))
	for _, value := range values {
		trimmed := strings.TrimSpace(value)
		if trimmed == "" {
			continue
		}
		if _, ok := seen[trimmed]; ok {
			continue
		}
		seen[trimmed] = struct{}{}
		result = append(result, trimmed)
	}
	return result
}

