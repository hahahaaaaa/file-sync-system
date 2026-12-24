package browser

import (
	"context"
	"fmt"
	"strings"
	"sync"
	"time"

	"github.com/playwright-community/playwright-go"

	"file-sync-system/crawler-worker-go/internal/config"
)

type RecoveryOptions struct {
	Enabled     bool
	MaxAttempts int
	RestartWait time.Duration
	Backoff     time.Duration
	OnStatus    func(status, profileID, cdpURL, lastError string)
	// ProxyOverride 是后端下发的有效代理，启动 Profile 前写入 Profile；空表示直连。
	ProxyOverride string
}

type RemoteBrowser struct {
	mu               sync.Mutex
	closed           bool
	Playwright       *playwright.Playwright
	Browser          playwright.Browser
	Context          playwright.BrowserContext
	Page             playwright.Page
	ManagerProfileID string
	CDPURL           string
	Proxy            string
}

func OpenRemote(ctx context.Context, cfg config.Config, bundle SessionBundle, siteCode, profileID string) (*RemoteBrowser, error) {
	return OpenRemoteWithRecovery(ctx, cfg, bundle, siteCode, profileID, RecoveryOptions{
		Enabled:     cfg.CDPRecoveryEnabled,
		MaxAttempts: cfg.CDPRecoveryMaxAttempts,
		RestartWait: cfg.CDPRecoveryRestartWait,
		Backoff:     cfg.CDPRecoveryBackoff,
	})
}

func OpenRemoteWithRecovery(ctx context.Context, cfg config.Config, bundle SessionBundle, siteCode, profileID string, recovery RecoveryOptions) (*RemoteBrowser, error) {
	manager := NewManagerClient(cfg)
	profile, err := manager.EnsureProfile(ctx, cfg, bundle, siteCode, profileID, recovery.ProxyOverride)
	if err != nil {
		return nil, err
	}
	if recovery.OnStatus != nil {
		recovery.OnStatus("RUNNING", profile.ID, profile.CDPURL, "")
	}
	remote, err := connectProfile(cfg, manager, bundle, profile)
	if err == nil {
		return remote, nil
	}
	if !shouldRecoverCDP(err, recovery) {
		return nil, err
	}
	lastErr := err
	for attempt := 1; attempt <= recovery.MaxAttempts; attempt++ {
		if recovery.OnStatus != nil {
			recovery.OnStatus("RECOVERING", profile.ID, profile.CDPURL, fmt.Sprintf("CDP连接失败，开始恢复 %d/%d: %v", attempt, recovery.MaxAttempts, lastErr))
		}
		restarted, restartErr := manager.RestartProfile(ctx, cfg, profile.ID, recovery.RestartWait)
		if restartErr != nil {
			lastErr = restartErr
			if recovery.OnStatus != nil {
				recovery.OnStatus("RECOVERING", profile.ID, profile.CDPURL, restartErr.Error())
			}
			sleep(ctx, recovery.Backoff)
			continue
		}
		if restarted.ID != "" {
			profile = restarted
		}
		remote, err = connectProfile(cfg, manager, bundle, profile)
		if err == nil {
			if recovery.OnStatus != nil {
				recovery.OnStatus("RUNNING", profile.ID, profile.CDPURL, "")
			}
			return remote, nil
		}
		lastErr = err
		sleep(ctx, recovery.Backoff)
	}
	if recovery.OnStatus != nil {
		recovery.OnStatus("FAILED", profile.ID, profile.CDPURL, lastErr.Error())
	}
	return nil, fmt.Errorf("CDP恢复失败，已达到最大次数 %d: %w", recovery.MaxAttempts, lastErr)
}

func connectProfile(cfg config.Config, manager *ManagerClient, bundle SessionBundle, profile Profile) (*RemoteBrowser, error) {
	if strings.TrimSpace(profile.Proxy) == "" {
		if refreshed, err := manager.GetProfile(context.Background(), profile.ID); err == nil && refreshed.ID != "" {
			profile = refreshed
		}
	}
	pw, err := playwright.Run()
	if err != nil {
		return nil, err
	}
	browser, err := pw.Chromium.ConnectOverCDP(profile.CDPURL, playwright.BrowserTypeConnectOverCDPOptions{
		Headers: managerHeaders(cfg),
		Timeout: playwright.Float(float64(cfg.PageTimeout.Milliseconds())),
	})
	if err != nil {
		pw.Stop()
		return nil, err
	}
	var browserContext playwright.BrowserContext
	contexts := browser.Contexts()
	if len(contexts) > 0 {
		browserContext = contexts[0]
	} else {
		browserContext, err = browser.NewContext(ContextOptions(bundle))
		if err != nil {
			browser.Close()
			pw.Stop()
			return nil, err
		}
	}
	if err := ApplySessionBundle(browserContext, bundle); err != nil {
		browser.Close()
		pw.Stop()
		return nil, err
	}
	page, err := browserContext.NewPage()
	if err != nil {
		browser.Close()
		pw.Stop()
		return nil, err
	}
	page.SetDefaultTimeout(float64(maxDuration(time.Second, cfg.PageTimeout).Milliseconds()))
	return &RemoteBrowser{
		Playwright:       pw,
		Browser:          browser,
		Context:          browserContext,
		Page:             page,
		ManagerProfileID: profile.ID,
		CDPURL:           profile.CDPURL,
		Proxy:            profile.Proxy,
	}, nil
}

func shouldRecoverCDP(err error, recovery RecoveryOptions) bool {
	if err == nil || !recovery.Enabled || recovery.MaxAttempts <= 0 {
		return false
	}
	return IsRecoverableCDPError(err)
}

func IsRecoverableCDPError(err error) bool {
	if err == nil {
		return false
	}
	message := strings.ToLower(err.Error())
	markers := []string{
		"websocket",
		"connectovercdp",
		"connect over cdp",
		"target closed",
		"browser closed",
		"connection closed",
		"timeout",
		"deadline exceeded",
		"404",
		"502",
		"503",
	}
	for _, marker := range markers {
		if strings.Contains(message, marker) {
			return true
		}
	}
	return false
}

func (b *RemoteBrowser) Close() {
	if b == nil {
		return
	}
	b.mu.Lock()
	if b.closed {
		b.mu.Unlock()
		return
	}
	b.closed = true
	b.mu.Unlock()
	if b.Page != nil {
		_ = b.Page.Close()
	}
	if b.Browser != nil {
		_ = b.Browser.Close()
	}
	if b.Playwright != nil {
		b.Playwright.Stop()
	}
}

func managerHeaders(cfg config.Config) map[string]string {
	if cfg.CloakManagerToken == "" {
		return nil
	}
	return map[string]string{"Authorization": "Bearer " + cfg.CloakManagerToken}
}

func maxDuration(a, b time.Duration) time.Duration {
	if a > b {
		return a
	}
	return b
}
