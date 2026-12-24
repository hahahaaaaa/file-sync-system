package main

import (
	"context"
	"errors"
	"fmt"
	"log"
	"net/http"
	"strings"
	"time"

	"file-sync-system/crawler-worker-go/internal/backend"
	"file-sync-system/crawler-worker-go/internal/browser"
	"file-sync-system/crawler-worker-go/internal/checkpoint"
	"file-sync-system/crawler-worker-go/internal/config"
	"file-sync-system/crawler-worker-go/internal/pipeline"
	"file-sync-system/crawler-worker-go/internal/readapi"
	"file-sync-system/crawler-worker-go/internal/redisqueue"
	"file-sync-system/crawler-worker-go/internal/uaaschedule"
)

func main() {
	cfg, err := config.Load()
	if err != nil {
		log.Fatalf("load config: %v", err)
	}

	log.Printf(
		"crawler-worker-go stage0 browserEngine=%s manager=%s requireCDP=%t pageTimeout=%s streamBlock=%s pendingClaimCount=%d taskLockTTL=%s taskLockRefresh=%s maxConcurrentTasks=%d detailConcurrency=%d streamReadCount=%d uaaContentReadDelay=%s uaaContentReadDelayJitter=%s verificationAutoAttempts=%d verificationControlWait=%s verificationRetryDelay=%s verificationPostClickWait=%s x11ClickURL=%s x11ForceCSS=%s x11Attempts=%d x11PostClickWait=%s",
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
		cfg.X11ClickURL,
		cfg.X11ClickForceCSS,
		cfg.X11ClickMaxAttempts,
		cfg.X11ClickPostClickWait,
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
	profile, err := client.EnsureProfile(ctx, cfg, bundle, cfg.SmokeSiteCode, cfg.SmokeProfileID, "")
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
	if err := backendClient.ReportAdapters(ctx, cfg.ConsumerName, []backend.AdapterInfo{
		{Adapter: "uaa", DisplayName: "UAA 小说", Capabilities: map[string]any{"directHttp": false}},
		{Adapter: "sis001", DisplayName: "SIS001 小说论坛", Capabilities: map[string]any{"directHttp": true}},
		{Adapter: "pixiv", DisplayName: "Pixiv 小说", Capabilities: map[string]any{"directHttp": true}},
		{Adapter: "smoke", DisplayName: "Smoke", Capabilities: map[string]any{"directHttp": false}},
	}); err != nil {
		log.Printf("report adapters failed: %v", err)
	}
	schedule := uaaschedule.New(client, cfg.UAAContentReadDelay, cfg.UAAContentReadDelayJitter)
	startReadAPI(cfg, backendClient, schedule)
	runner := pipeline.NewRunner(cfg, backendClient, queue, checkpoint.RedisStore{Client: client})
	runner.Schedule = schedule
	return runner.Run(ctx)
}

// startReadAPI 启动 UAA 在线阅读的同步接口（见 md/UAA在线阅读按需入库方案.md §4.1）。
// 独立 goroutine：失败只记日志，不能让阅读不可用拖垮采集。
func startReadAPI(cfg config.Config, backendClient *backend.Client, schedule *uaaschedule.Scheduler) {
	if strings.TrimSpace(cfg.ReadAPIAddr) == "" {
		log.Printf("read api disabled: CRAWLER_READ_API_ADDR 为空")
		return
	}
	api := readapi.New(cfg, backendClient)
	api.Schedule = schedule
	srv := &http.Server{
		Addr:              cfg.ReadAPIAddr,
		Handler:           api.Handler(),
		ReadHeaderTimeout: 10 * time.Second,
	}
	go func() {
		log.Printf("read api listening addr=%s", cfg.ReadAPIAddr)
		if err := srv.ListenAndServe(); err != nil && !errors.Is(err, http.ErrServerClosed) {
			log.Printf("read api server stopped: %v", err)
		}
	}()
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
