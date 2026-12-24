package config

import (
	"testing"
	"time"
)

func TestLoadDefaultsToCloakManagerAndRequireCDP(t *testing.T) {
	// 这些变量已写死在代码里；即使容器里残留同名环境变量也不能生效。
	t.Setenv("CRAWLER_BROWSER_ENGINE", "chrome")
	t.Setenv("CRAWLER_CLOAK_MANAGER_URL", "http://wrong:9999")
	t.Setenv("CRAWLER_CLOAK_MANAGER_BASE_URL", "http://wrong:9999")
	t.Setenv("CRAWLER_REQUIRE_CDP", "false")
	t.Setenv("CRAWLER_TASK_STREAM", "wrong:stream")
	t.Setenv("CRAWLER_CONSUMER_GROUP", "wrong-group")
	t.Setenv("CRAWLER_CHECKPOINT_PREFIX", "wrong:checkpoint")

	cfg, err := Load()
	if err != nil {
		t.Fatalf("load config: %v", err)
	}

	if cfg.BrowserEngine != DefaultBrowserEngine {
		t.Fatalf("unexpected browser engine: %s", cfg.BrowserEngine)
	}
	if !cfg.RequireCDP {
		t.Fatal("require CDP should be hardcoded to true")
	}
	if cfg.CloakManagerURL != DefaultCloakManagerURL {
		t.Fatalf("unexpected manager url: %s", cfg.CloakManagerURL)
	}
	if cfg.TaskStream != DefaultTaskStream || cfg.ConsumerGroup != DefaultConsumerGroup ||
		cfg.CheckpointPrefix != DefaultCheckpointPrefix {
		t.Fatalf("queue constants were overridden: %#v", cfg)
	}
	if cfg.PageTimeout != DefaultPageTimeout {
		t.Fatalf("unexpected page timeout: %s", cfg.PageTimeout)
	}
}

func TestValidateStillRejectsNonCloakEngine(t *testing.T) {
	cfg, err := Load()
	if err != nil {
		t.Fatalf("load config: %v", err)
	}
	cfg.BrowserEngine = "chrome"
	if err := cfg.Validate(); err == nil {
		t.Fatal("expected non-cloak browser engine to be rejected")
	}
}

// CloakBrowser profile 指纹按当前运行的 main profile 写死，任何环境变量都不得覆盖。
func TestLoadHardcodesCloakProfileFingerprint(t *testing.T) {
	for key, value := range map[string]string{
		"CRAWLER_CLOAK_FINGERPRINT":                    "1",
		"CRAWLER_CLOAK_FINGERPRINT_SCOPE":              "none",
		"CRAWLER_CLOAK_TIMEZONE":                       "UTC",
		"CRAWLER_CLOAK_LOCALE":                         "en-US",
		"CRAWLER_CLOAK_PLATFORM":                       "linux",
		"CRAWLER_CLOAK_SCREEN_WIDTH":                   "800",
		"CRAWLER_CLOAK_SCREEN_HEIGHT":                  "600",
		"CRAWLER_CLOAK_GPU_VENDOR":                     "nvidia",
		"CRAWLER_CLOAK_GPU_RENDERER":                   "rtx",
		"CRAWLER_CLOAK_HARDWARE_CONCURRENCY":           "64",
		"CRAWLER_CLOAK_HEADLESS":                       "true",
		"CRAWLER_CLOAK_GEOIP":                          "true",
		"CRAWLER_CLOAK_MANAGER_TOKEN":                  "leaked-token",
		"CRAWLER_CLOAK_MANAGER_PROFILE_PREFIX":         "wrong",
		"CRAWLER_CLOAK_MANAGER_LAUNCH_TIMEOUT_SECONDS": "1",
	} {
		t.Setenv(key, value)
	}

	cfg, err := Load()
	if err != nil {
		t.Fatalf("load config: %v", err)
	}
	if cfg.CloakFingerprint != DefaultCloakFingerprint || cfg.CloakFingerprintScope != "profile" {
		t.Fatalf("fingerprint overridden: %q / %q", cfg.CloakFingerprint, cfg.CloakFingerprintScope)
	}
	if cfg.CloakTimezone != "Asia/Shanghai" || cfg.CloakLocale != "zh-CN" || cfg.CloakPlatform != "windows" {
		t.Fatalf("locale/timezone/platform overridden: %q %q %q", cfg.CloakTimezone, cfg.CloakLocale, cfg.CloakPlatform)
	}
	if cfg.CloakScreenWidth != 1920 || cfg.CloakScreenHeight != 1080 {
		t.Fatalf("screen overridden: %dx%d", cfg.CloakScreenWidth, cfg.CloakScreenHeight)
	}
	if cfg.CloakGPUVendor != "" || cfg.CloakGPURenderer != "" || cfg.CloakHardwareConcurrency != 0 {
		t.Fatal("gpu/hardware fingerprint should stay empty")
	}
	if cfg.CloakHeadless != "false" || cfg.CloakGeoIP {
		t.Fatalf("headless/geoip overridden: %q %v", cfg.CloakHeadless, cfg.CloakGeoIP)
	}
	if cfg.CloakManagerToken != "" || cfg.CloakManagerProfilePrefix != "crawler" {
		t.Fatal("manager token/prefix overridden")
	}
	if cfg.CloakManagerLaunchTimeout != DefaultLaunchTimeout {
		t.Fatalf("launch timeout overridden: %s", cfg.CloakManagerLaunchTimeout)
	}
}

func TestLoadGuestModeAllowsMissingCredentials(t *testing.T) {
	// UAA 的账号、代理、会员章节都改由「站点账户」提供，环境变量不再生效
	t.Setenv("CRAWLER_UAA_API_LOGIN_NAME", "")
	t.Setenv("CRAWLER_UAA_API_PASSWORD", "")
	t.Setenv("CRAWLER_UAA_PROXY", "http://127.0.0.1:10808")

	cfg, err := Load()
	if err != nil {
		t.Fatalf("guest mode should not require credentials: %v", err)
	}
	if !cfg.UAAAPIEnabled {
		t.Fatal("UAA API 模式应默认启用")
	}
}

func TestLoadIgnoresLocalBrowserFallbackEnv(t *testing.T) {
	// 引擎与 RequireCDP 已写死，残留的 chrome/false 环境变量不得让 worker 回退到本地浏览器。
	t.Setenv("CRAWLER_BROWSER_ENGINE", "chrome")
	t.Setenv("CRAWLER_REQUIRE_CDP", "false")

	cfg, err := Load()
	if err != nil {
		t.Fatalf("load config: %v", err)
	}
	if cfg.BrowserEngine != DefaultBrowserEngine || !cfg.RequireCDP {
		t.Fatalf("hardcoded browser settings were overridden: %#v", cfg)
	}
}

func TestLoadReadsPageTimeoutButHardcodesManagerSettings(t *testing.T) {
	t.Setenv("CRAWLER_CLOAK_MANAGER_URL", "")
	t.Setenv("CRAWLER_CLOAK_MANAGER_BASE_URL", "http://manager:8080/")
	t.Setenv("CRAWLER_CLOAK_MANAGER_LAUNCH_TIMEOUT_SECONDS", "2.5")
	t.Setenv("CRAWLER_PAGE_TIMEOUT_MS", "1234")

	cfg, err := Load()
	if err != nil {
		t.Fatalf("load config: %v", err)
	}

	if cfg.CloakManagerURL != DefaultCloakManagerURL {
		t.Fatalf("unexpected manager url: %s", cfg.CloakManagerURL)
	}
	if cfg.PageTimeout != 1234*time.Millisecond {
		t.Fatalf("unexpected page timeout: %s", cfg.PageTimeout)
	}
	if cfg.CloakManagerLaunchTimeout != DefaultLaunchTimeout {
		t.Fatalf("launch timeout should be hardcoded to %s, got %s", DefaultLaunchTimeout, cfg.CloakManagerLaunchTimeout)
	}
}

func TestLoadReadsQueueAndConcurrencyConfig(t *testing.T) {
	t.Setenv("CRAWLER_PENDING_CLAIM_COUNT", "7")
	t.Setenv("CRAWLER_TASK_LOCK_TTL_MS", "90000")
	t.Setenv("CRAWLER_TASK_LOCK_REFRESH_MS", "15000")
	t.Setenv("CRAWLER_STREAM_BLOCK_MS", "2500")
	t.Setenv("CRAWLER_MAX_CONCURRENT_TASKS", "3")
	t.Setenv("CRAWLER_DETAIL_CONCURRENCY", "4")
	t.Setenv("CRAWLER_STREAM_READ_COUNT", "6")
	t.Setenv("CRAWLER_UAA_CONTENT_READ_DELAY_SECONDS", "0")
	t.Setenv("CRAWLER_UAA_CONTENT_READ_DELAY_JITTER_SECONDS", "1.5")
	t.Setenv("CRAWLER_VERIFICATION_AUTO_ATTEMPTS", "5")
	t.Setenv("CRAWLER_VERIFICATION_CONTROL_WAIT_SECONDS", "9")
	t.Setenv("CRAWLER_VERIFICATION_RETRY_DELAY_SECONDS", "4.5")
	t.Setenv("CRAWLER_VERIFICATION_POST_CLICK_WAIT_SECONDS", "3")

	cfg, err := Load()
	if err != nil {
		t.Fatalf("load config: %v", err)
	}

	if cfg.PendingClaimCount != 7 {
		t.Fatalf("unexpected pending claim count: %d", cfg.PendingClaimCount)
	}
	if cfg.TaskLockTTL != 90*time.Second {
		t.Fatalf("unexpected task lock ttl: %s", cfg.TaskLockTTL)
	}
	if cfg.TaskLockRefresh != 15*time.Second {
		t.Fatalf("unexpected task lock refresh: %s", cfg.TaskLockRefresh)
	}
	if cfg.StreamBlock != 2500*time.Millisecond {
		t.Fatalf("unexpected stream block: %s", cfg.StreamBlock)
	}
	if cfg.MaxConcurrentTasks != 3 {
		t.Fatalf("unexpected max concurrent tasks: %d", cfg.MaxConcurrentTasks)
	}
	if cfg.DetailConcurrency != 4 {
		t.Fatalf("unexpected detail concurrency: %d", cfg.DetailConcurrency)
	}
	if cfg.StreamReadCount != 6 {
		t.Fatalf("unexpected stream read count: %d", cfg.StreamReadCount)
	}
	if cfg.UAAContentReadDelay != 4*time.Second {
		t.Fatalf("unexpected UAA content read delay: %s", cfg.UAAContentReadDelay)
	}
	if cfg.UAAContentReadDelayJitter != 1*time.Second {
		t.Fatalf("unexpected UAA content read delay jitter: %s", cfg.UAAContentReadDelayJitter)
	}
	if cfg.VerificationAutoAttempts != 5 {
		t.Fatalf("unexpected verification auto attempts: %d", cfg.VerificationAutoAttempts)
	}
	if cfg.VerificationControlWait != 9*time.Second {
		t.Fatalf("unexpected verification control wait: %s", cfg.VerificationControlWait)
	}
	if cfg.VerificationRetryDelay != 4500*time.Millisecond {
		t.Fatalf("unexpected verification retry delay: %s", cfg.VerificationRetryDelay)
	}
	if cfg.VerificationPostClickWait != 3*time.Second {
		t.Fatalf("unexpected verification post click wait: %s", cfg.VerificationPostClickWait)
	}
}

func TestLoadReadsX11ClickExperimentConfig(t *testing.T) {
	t.Setenv("CRAWLER_X11_CLICK_URL", "http://x11-click:8090/")
	t.Setenv("CRAWLER_X11_FORCE_CSS", "600, 300")
	t.Setenv("CRAWLER_X11_MAX_ATTEMPTS", "2")
	t.Setenv("CRAWLER_X11_POST_CLICK_WAIT_SECONDS", "45")

	cfg, err := Load()
	if err != nil {
		t.Fatalf("load config: %v", err)
	}

	if cfg.X11ClickURL != "http://x11-click:8090" {
		t.Fatalf("unexpected x11 click url: %s", cfg.X11ClickURL)
	}
	if cfg.X11ClickForceCSS != "600, 300" {
		t.Fatalf("unexpected force css: %s", cfg.X11ClickForceCSS)
	}
	x, y, ok := ParseClickPoint(cfg.X11ClickForceCSS)
	if !ok || x != 600 || y != 300 {
		t.Fatalf("unexpected parsed point: %v %v %v", x, y, ok)
	}
	if cfg.X11ClickMaxAttempts != 2 {
		t.Fatalf("unexpected x11 attempts: %d", cfg.X11ClickMaxAttempts)
	}
	if cfg.X11ClickPostClickWait != 45*time.Second {
		t.Fatalf("unexpected x11 post click wait: %s", cfg.X11ClickPostClickWait)
	}
}

func TestLoadDefaultsX11ClickToSingleAttemptAndThirtySeconds(t *testing.T) {
	t.Setenv("CRAWLER_X11_MAX_ATTEMPTS", "")
	t.Setenv("CRAWLER_X11_POST_CLICK_WAIT_SECONDS", "")

	cfg, err := Load()
	if err != nil {
		t.Fatalf("load config: %v", err)
	}
	if cfg.X11ClickMaxAttempts != 1 {
		t.Fatalf("unexpected x11 attempts: %d", cfg.X11ClickMaxAttempts)
	}
	if cfg.X11ClickPostClickWait != 30*time.Second {
		t.Fatalf("unexpected x11 post click wait: %s", cfg.X11ClickPostClickWait)
	}
}

func TestLoadRejectsInvalidForcedClickPoint(t *testing.T) {
	for _, value := range []string{"600", "600,", "a,300", "-1,300", "600,-1"} {
		t.Setenv("CRAWLER_X11_FORCE_CSS", value)
		if _, err := Load(); err == nil {
			t.Fatalf("expected invalid CRAWLER_X11_FORCE_CSS %q to be rejected", value)
		}
	}
}

func TestLoadReadsCDPRecoveryConfig(t *testing.T) {
	t.Setenv("CRAWLER_CDP_RECOVERY_ENABLED", "false")
	t.Setenv("CRAWLER_CDP_RECOVERY_MAX_ATTEMPTS", "9")
	t.Setenv("CRAWLER_CDP_RECOVERY_RESTART_WAIT_SECONDS", "4")
	t.Setenv("CRAWLER_CDP_RECOVERY_BACKOFF_SECONDS", "6")

	cfg, err := Load()
	if err != nil {
		t.Fatalf("load config: %v", err)
	}

	if cfg.CDPRecoveryEnabled {
		t.Fatal("expected cdp recovery disabled")
	}
	if cfg.CDPRecoveryMaxAttempts != MaxCDPRecoveryMaxAttempts {
		t.Fatalf("unexpected capped attempts: %d", cfg.CDPRecoveryMaxAttempts)
	}
	if cfg.CDPRecoveryRestartWait != 4*time.Second {
		t.Fatalf("unexpected restart wait: %s", cfg.CDPRecoveryRestartWait)
	}
	if cfg.CDPRecoveryBackoff != 6*time.Second {
		t.Fatalf("unexpected backoff: %s", cfg.CDPRecoveryBackoff)
	}
}

// SIS001 的 HTTP/浏览器切换属于站点参数，不再读取环境变量。
func TestLoadIgnoresSis001HTTPEnv(t *testing.T) {
	t.Setenv("CRAWLER_SIS001_HTTP_ENABLED", "true")
	t.Setenv("CRAWLER_SIS001_COOKIE", "cf_clearance=test")
	t.Setenv("CRAWLER_SIS001_USER_AGENT", "UA-Test")
	t.Setenv("CRAWLER_SIS001_PROXY", "http://127.0.0.1:10808")

	cfg, err := Load()
	if err != nil {
		t.Fatalf("load config: %v", err)
	}
	if cfg.SIS001Cookie != "" || cfg.SIS001UserAgent == "" {
		t.Fatalf("unexpected sis001 config: %#v", cfg)
	}
}
