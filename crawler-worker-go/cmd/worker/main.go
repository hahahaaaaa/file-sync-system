package main

import (
	"context"
	"fmt"
	"log"

	"file-sync-system/crawler-worker-go/internal/backend"
	"file-sync-system/crawler-worker-go/internal/browser"
	"file-sync-system/crawler-worker-go/internal/checkpoint"
	"file-sync-system/crawler-worker-go/internal/config"
	"file-sync-system/crawler-worker-go/internal/pipeline"
	"file-sync-system/crawler-worker-go/internal/redisqueue"
)

func main() {
	cfg, err := config.Load()
	if err != nil {
		log.Fatalf("load config: %v", err)
	}

	log.Printf(
		"crawler-worker-go stage0 browserEngine=%s manager=%s requireCDP=%t pageTimeout=%s streamBlock=%s pendingClaimCount=%d taskLockTTL=%s taskLockRefresh=%s maxConcurrentTasks=%d detailConcurrency=%d streamReadCount=%d uaaContentReadDelay=%s uaaContentReadDelayJitter=%s verificationAutoAttempts=%d verificationControlWait=%s verificationRetryDelay=%s verificationPostClickWait=%s",
		cfg.BrowserEngine,
		cfg.CloakManagerURL,
		cfg.RequireCDP,
		cfg.PageTimeout,
		cfg.StreamBlock,
		cfg.PendingClaimCount,
		cfg.TaskLockTTL,
		cfg.TaskLockRefresh,
		cfg.MaxConcurrentTasks,
		cfg.DetailConcurrency,
		cfg.StreamReadCount,
		cfg.UAAContentReadDelay,
		cfg.UAAContentReadDelayJitter,
		cfg.VerificationAutoAttempts,
		cfg.VerificationControlWait,
		cfg.VerificationRetryDelay,
		cfg.VerificationPostClickWait,
	)
	if cfg.SmokeURL == "" {
		if err := runWorker(context.Background(), cfg); err != nil {
			log.Fatalf("run worker: %v", err)
		}
		return
	}

	ctx, cancel := context.WithTimeout(context.Background(), cfg.CloakManagerLaunchTimeout+cfg.PageTimeout)
	defer cancel()

	bundle := browser.SessionBundle{
		SiteCode:       cfg.SmokeSiteCode,
		ProfileID:      cfg.SmokeProfileID,
		UserAgent:      cfg.SmokeUserAgent,
		AcceptLanguage: cfg.SmokeAcceptLanguage,
		Timezone:       firstNonEmpty(cfg.SmokeTimezone, cfg.CloakTimezone),
		Payload: browser.SessionPayload{
			Headers: map[string]string{},
		},
	}
	if cfg.SmokeCookieName != "" && cfg.SmokeCookieDomain != "" {
		bundle.Payload.Cookies = append(bundle.Payload.Cookies, browser.SessionCookie{
			Name:   cfg.SmokeCookieName,
			Value:  cfg.SmokeCookieValue,
			Domain: cfg.SmokeCookieDomain,
			Path:   "/",
			Secure: true,
		})
	}

	client := browser.NewManagerClient(cfg)
	profile, err := client.EnsureProfile(ctx, cfg, bundle, cfg.SmokeSiteCode, cfg.SmokeProfileID)
	if err != nil {
		log.Fatalf("ensure cloak profile: %v", err)
	}
	result, err := browser.RunSmoke(ctx, browser.SmokeOptions{
		CDPURL:           profile.CDPURL,
		Headers:          managerHeaders(cfg),
		URL:              cfg.SmokeURL,
		Selector:         cfg.SmokeSelector,
		ClickSelector:    cfg.SmokeClickSelector,
		DownloadURL:      cfg.SmokeDownloadURL,
		DownloadMaxBytes: cfg.SmokeDownloadMaxBytes,
		PageTimeout:      cfg.PageTimeout,
		SessionBundle:    bundle,
	})
	if err != nil {
		log.Fatalf("run smoke: %v", err)
	}
	fmt.Printf("smoke title=%q htmlLength=%d selectorCount=%d downloadedBytes=%d\n", result.Title, result.HTMLLength, result.SelectorCount, result.DownloadedBytes)
}

func runWorker(ctx context.Context, cfg config.Config) error {
	client, err := redisqueue.NewRedisClient(cfg)
	if err != nil {
		return err
	}
	defer client.Close()
	queue := redisqueue.New(cfg, client)
	backendClient := backend.New(cfg)
	runner := pipeline.NewRunner(cfg, backendClient, queue, checkpoint.RedisStore{Client: client})
	return runner.Run(ctx)
}

func managerHeaders(cfg config.Config) map[string]string {
	if cfg.CloakManagerToken == "" {
		return nil
	}
	return map[string]string{"Authorization": "Bearer " + cfg.CloakManagerToken}
}

func firstNonEmpty(values ...string) string {
	for _, value := range values {
		if value != "" {
			return value
		}
	}
	return ""
}
