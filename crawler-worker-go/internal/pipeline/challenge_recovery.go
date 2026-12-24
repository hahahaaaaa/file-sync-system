package pipeline

import (
	"context"
	"fmt"
	"log"
	"strings"
	"sync"
	"time"

	"github.com/playwright-community/playwright-go"

	"file-sync-system/crawler-worker-go/internal/browser"
	"file-sync-system/crawler-worker-go/internal/config"
	"file-sync-system/crawler-worker-go/internal/verification"
)

// recoveryCooldown 拦住"人工验证没完成时，成百上千条详情逐个等 10 分钟"的情况：
// 一次人工等待失败后，短时间内直接快速失败，等人工点完再让下一次请求重新走恢复。
const recoveryCooldown = 3 * time.Minute

var (
	recoveryMu       sync.Mutex
	recoveryBlockedAt = map[string]time.Time{}
)

func recoveryBlocked(key string) (time.Duration, bool) {
	recoveryMu.Lock()
	defer recoveryMu.Unlock()
	until, ok := recoveryBlockedAt[key]
	if !ok {
		return 0, false
	}
	remaining := time.Until(until)
	if remaining <= 0 {
		delete(recoveryBlockedAt, key)
		return 0, false
	}
	return remaining, true
}

func markRecoveryFailed(key string) {
	recoveryMu.Lock()
	defer recoveryMu.Unlock()
	recoveryBlockedAt[key] = time.Now().Add(recoveryCooldown)
}

func clearRecoveryFailed(key string) {
	recoveryMu.Lock()
	defer recoveryMu.Unlock()
	delete(recoveryBlockedAt, key)
}

// challengeRecovery 在 HTTP 直连被 Cloudflare 拦下时，用任务所选 profile 打开页面过一次验证，
// 然后回读 Cookie。
//
// 顺序（按产品要求）：
//  1. xdotool 的 OS 级点击（只走这一种自动方案，不回退 CDP —— CDP 点击命中复选框也会被
//     Cloudflare 重新挑战，反而抬高风控分）；
//  2. 自动点击没通过就转为等待人工：在 CloakBrowser 的 VNC 里点一次，最多等 10 分钟。
//
// 没有这一步时，cf_clearance 过期后 HTTP 直连只会“重新读一次过期的 Cookie”，
// 然后整批详情全部 403，任务只能整条失败。
func challengeRecovery(cfg config.Config, profileRef, domainSuffix string, normalSelectors []string, onStatus func(context.Context, string, string)) func(context.Context, string) (string, error) {
	return func(ctx context.Context, targetURL string) (string, error) {
		if strings.TrimSpace(profileRef) == "" {
			return "", fmt.Errorf("没有可用的浏览器 profile，无法完成人机验证")
		}
		if strings.TrimSpace(cfg.CloakManagerURL) == "" {
			// 未配置 CloakBrowser Manager（例如纯 HTTP 直连部署）时直接放弃恢复，
			// 不去请求空地址，也不把这条错误冒泡成任务级失败。
			return "", fmt.Errorf("未配置 CLOAK_MANAGER_URL，无法通过浏览器完成人机验证")
		}
		if strings.TrimSpace(cfg.X11ClickURL) == "" {
			return "", fmt.Errorf("未配置 CRAWLER_X11_CLICK_URL（xdotool helper），无法自动完成人机验证；" +
				"请启动 crawler-x11-click 并配置该变量，或在 VNC 里人工点一次")
		}
		key := profileRef + "|" + domainSuffix
		if remaining, blocked := recoveryBlocked(key); blocked {
			return "", fmt.Errorf("上一次人机验证没完成，%.0f 分钟内不再重试；请在 Manager VNC 里点完后等冷却结束", remaining.Minutes())
		}
		client := browser.NewManagerClient(cfg)
		profile, found, err := client.FindProfileByRef(ctx, profileRef)
		if err != nil {
			return "", err
		}
		if !found {
			return "", fmt.Errorf("没有找到浏览器 profile: %s", profileRef)
		}
		if !strings.EqualFold(profile.Status, "running") {
			if _, err := client.LaunchProfile(ctx, profile.ID); err != nil {
				return "", fmt.Errorf("启动浏览器 profile 失败: %w", err)
			}
			if _, err := client.WaitForRunning(ctx, profile.ID, cfg.CloakManagerLaunchTimeout); err != nil {
				return "", fmt.Errorf("等待浏览器 profile 启动失败: %w", err)
			}
		}

		cdpURL := client.AbsoluteURL(fmt.Sprintf("/api/profiles/%s/cdp", profile.ID))
		pw, err := playwright.Run()
		if err != nil {
			return "", fmt.Errorf("启动 playwright driver 失败: %w", err)
		}
		defer func() { _ = pw.Stop() }()

		browserSession, err := pw.Chromium.ConnectOverCDP(cdpURL, playwright.BrowserTypeConnectOverCDPOptions{
			Timeout: playwright.Float(15000),
		})
		if err != nil {
			return "", fmt.Errorf("连接 CloakBrowser CDP 失败: %w", err)
		}
		defer func() { _ = browserSession.Close() }()

		contexts := browserSession.Contexts()
		if len(contexts) == 0 {
			return "", fmt.Errorf("profile 没有浏览器上下文")
		}
		page, err := contexts[0].NewPage()
		if err != nil {
			return "", fmt.Errorf("打开验证页面失败: %w", err)
		}
		defer func() { _ = page.Close() }()

		log.Printf("challenge recovery start url=%s profile=%s x11=%v", targetURL, profile.Name, cfg.X11ClickURL != "")
		if _, err := page.Goto(targetURL, playwright.PageGotoOptions{
			WaitUntil: playwright.WaitUntilStateDomcontentloaded,
			Timeout:   playwright.Float(45000),
		}); err != nil {
			log.Printf("challenge recovery goto failed url=%s: %v", targetURL, err)
		}

		options := verification.AutoOptions{
			MaxAttempts:            cfg.X11ClickMaxAttempts,
			AutoWait:               cfg.VerificationAutoWait,
			ControlWait:            cfg.VerificationControlWait,
			RetryDelay:             cfg.VerificationRetryDelay,
			PostClickWait:          cfg.X11ClickPostClickWait,
			X11ClickURL:            cfg.X11ClickURL,
			X11ProfileID:           profile.ID,
			X11Only:                true,
			NormalContentSelectors: normalSelectors,
		}
		if x, y, ok := config.ParseClickPoint(cfg.X11ClickForceCSS); ok {
			options.X11ForceX, options.X11ForceY, options.X11ForceSet = x, y, true
		}

		cleared, err := verification.AttemptAutoVerification(ctx, page, options)
		if err != nil {
			return "", fmt.Errorf("自动过验证失败: %w", err)
		}
		if !cleared {
			// 自动点击（xdotool）不行就转人工：把页面留在前台等人在 VNC 里点一次。
			log.Printf("challenge recovery auto click failed, waiting for manual verification url=%s", targetURL)
			if onStatus != nil {
				onStatus(ctx, "verification_required",
					"人机验证需要人工点击：请打开 CloakBrowser Manager（8088 端口 / VNC）在当前页面点一次，worker 最多等待 10 分钟")
			}
			page, _, err = verification.WaitForManualVerification(ctx, page, targetURL, 10*time.Minute, nil, normalSelectors)
			if err != nil {
				markRecoveryFailed(key)
				return "", fmt.Errorf("等待人工验证未通过: %w", err)
			}
			log.Printf("challenge recovery manual verification cleared url=%s", targetURL)
		}

		cookies, err := browser.ReadSiteCookiesByProfile(ctx, cfg, profile.ID, domainSuffix)
		if err != nil {
			markRecoveryFailed(key)
			return "", fmt.Errorf("验证通过但回读 Cookie 失败: %w", err)
		}
		clearRecoveryFailed(key)
		log.Printf("challenge recovery cleared url=%s cookies=%d", targetURL, len(strings.Split(cookies, ";")))
		return cookies, nil
	}
}
