package config

import (
	"testing"
	"time"
)

func TestLoadDefaultsToCloakManagerAndRequireCDP(t *testing.T) {
	t.Setenv("CRAWLER_BROWSER_ENGINE", "")
	t.Setenv("CRAWLER_CLOAK_MANAGER_URL", "")
	t.Setenv("CRAWLER_CLOAK_MANAGER_BASE_URL", "")
	t.Setenv("CRAWLER_REQUIRE_CDP", "")

	cfg, err := Load()
	if err != nil {
		t.Fatalf("load config: %v", err)
	}

	if cfg.BrowserEngine != DefaultBrowserEngine {
		t.Fatalf("unexpected browser engine: %s", cfg.BrowserEngine)
	}
	if !cfg.RequireCDP {
		t.Fatal("require CDP should default to true")
	}
	if cfg.PageTimeout != DefaultPageTimeout {
		t.Fatalf("unexpected page timeout: %s", cfg.PageTimeout)
	}
}

func TestLoadRejectsLocalBrowserFallback(t *testing.T) {
	t.Setenv("CRAWLER_BROWSER_ENGINE", "chrome")
	t.Setenv("CRAWLER_REQUIRE_CDP", "false")

	if _, err := Load(); err == nil {
		t.Fatal("expected local browser fallback rejection")
	}
}

func TestLoadReadsTimeoutsAndManagerAlias(t *testing.T) {
	t.Setenv("CRAWLER_BROWSER_ENGINE", "cloak")
	t.Setenv("CRAWLER_CLOAK_MANAGER_URL", "")
	t.Setenv("CRAWLER_CLOAK_MANAGER_BASE_URL", "http://manager:8080/")
	t.Setenv("CRAWLER_REQUIRE_CDP", "true")
	t.Setenv("CRAWLER_PAGE_TIMEOUT_MS", "1234")
	t.Setenv("CRAWLER_CLOAK_MANAGER_LAUNCH_TIMEOUT_SECONDS", "2.5")

	cfg, err := Load()
	if err != nil {
		t.Fatalf("load config: %v", err)
	}

	if cfg.CloakManagerURL != "http://manager:8080" {
		t.Fatalf("unexpected manager url: %s", cfg.CloakManagerURL)
	}
	if cfg.PageTimeout != 1234*time.Millisecond {
		t.Fatalf("unexpected page timeout: %s", cfg.PageTimeout)
	}
	if cfg.CloakManagerLaunchTimeout != 2500*time.Millisecond {
		t.Fatalf("unexpected launch timeout: %s", cfg.CloakManagerLaunchTimeout)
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
	if cfg.UAAContentReadDelay != 0 {
		t.Fatalf("unexpected UAA content read delay: %s", cfg.UAAContentReadDelay)
	}
	if cfg.UAAContentReadDelayJitter != 1500*time.Millisecond {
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
