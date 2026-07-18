package config

import (
	"errors"
	"fmt"
	"os"
	"runtime"
	"strconv"
	"strings"
	"time"
)

const (
	DefaultBrowserEngine              = "cloak-manager"
	DefaultCloakManagerURL            = "http://cloakbrowser-manager:8080"
	DefaultRedisURL                   = "redis://redis:6379/0"
	DefaultBackendBaseURL             = "http://backend:8080/api"
	DefaultTaskStream                 = "crawler:tasks"
	DefaultConsumerGroup              = "crawler-workers"
	DefaultCheckpointPrefix           = "crawler:task"
	DefaultPageTimeout                = 45 * time.Second
	DefaultLaunchTimeout              = 60 * time.Second
	DefaultProfilePrefix              = "crawler"
	DefaultCDPRecoveryMaxAttempts     = 1
	DefaultCDPRecoveryRestartWait     = 3 * time.Second
	DefaultCDPRecoveryBackoff         = 5 * time.Second
	MaxCDPRecoveryMaxAttempts         = 5
	MaxCDPRecoveryWait                = 60 * time.Second
	DefaultSmokeMaxBytes          int = 10 * 1024 * 1024
)

type Config struct {
	BrowserEngine             string
	RedisURL                  string
	BackendBaseURL            string
	TaskStream                string
	ConsumerGroup             string
	ConsumerName              string
	CheckpointPrefix          string
	StreamBlock               time.Duration
	PendingClaimIdle          time.Duration
	PendingClaimCount         int
	TaskLockTTL               time.Duration
	TaskLockRefresh           time.Duration
	MaxConcurrentTasks        int
	DetailConcurrency         int
	StreamReadCount           int
	RequestDelay              time.Duration
	MaxDetailPerTask          int
	UAAContentReadDelay       time.Duration
	UAAContentReadDelayJitter time.Duration
	VerificationAutoAttempts  int
	VerificationControlWait   time.Duration
	VerificationRetryDelay    time.Duration
	VerificationPostClickWait time.Duration
	CloakManagerURL           string
	CloakManagerToken         string
	RequireCDP                bool
	PageTimeout               time.Duration
	CloakManagerLaunchTimeout time.Duration
	CloakManagerProfilePrefix string
	CDPRecoveryEnabled        bool
	CDPRecoveryMaxAttempts    int
	CDPRecoveryRestartWait    time.Duration
	CDPRecoveryBackoff        time.Duration
	CloakFingerprint          string
	CloakFingerprintScope     string
	CloakLocale               string
	CloakTimezone             string
	CloakPlatform             string
	CloakHeadless             string
	CloakProxy                string
	CloakGeoIP                bool
	CloakScreenWidth          int
	CloakScreenHeight         int
	CloakHardwareConcurrency  int
	CloakGPUVendor            string
	CloakGPURenderer          string
	SmokeURL                  string
	SmokeSelector             string
	SmokeClickSelector        string
	SmokeDownloadURL          string
	SmokeDownloadMaxBytes     int
	SmokeSiteCode             string
	SmokeProfileID            string
	SmokeAcceptLanguage       string
	SmokeUserAgent            string
	SmokeTimezone             string
	SmokeCookieName           string
	SmokeCookieValue          string
	SmokeCookieDomain         string
}

func Load() (Config, error) {
	cfg := Config{
		BrowserEngine:             strings.ToLower(getenv("CRAWLER_BROWSER_ENGINE", DefaultBrowserEngine)),
		RedisURL:                  getenv("CRAWLER_REDIS_URL", DefaultRedisURL),
		BackendBaseURL:            strings.TrimRight(getenv("CRAWLER_BACKEND_BASE_URL", DefaultBackendBaseURL), "/"),
		TaskStream:                getenv("CRAWLER_TASK_STREAM", DefaultTaskStream),
		ConsumerGroup:             getenv("CRAWLER_CONSUMER_GROUP", DefaultConsumerGroup),
		ConsumerName:              getenv("CRAWLER_CONSUMER_NAME", defaultConsumerName()),
		CheckpointPrefix:          getenv("CRAWLER_CHECKPOINT_PREFIX", DefaultCheckpointPrefix),
		StreamBlock:               getenvMillis("CRAWLER_STREAM_BLOCK_MS", 5*time.Second),
		PendingClaimIdle:          getenvMillis("CRAWLER_PENDING_CLAIM_IDLE_MS", 60*time.Second),
		PendingClaimCount:         getenvInt("CRAWLER_PENDING_CLAIM_COUNT", 5),
		TaskLockTTL:               getenvMillis("CRAWLER_TASK_LOCK_TTL_MS", 300*time.Second),
		TaskLockRefresh:           getenvMillis("CRAWLER_TASK_LOCK_REFRESH_MS", 60*time.Second),
		MaxConcurrentTasks:        getenvInt("CRAWLER_MAX_CONCURRENT_TASKS", 1),
		DetailConcurrency:         getenvInt("CRAWLER_DETAIL_CONCURRENCY", 1),
		StreamReadCount:           getenvInt("CRAWLER_STREAM_READ_COUNT", 1),
		RequestDelay:              getenvSeconds("CRAWLER_REQUEST_DELAY_SECONDS", 1500*time.Millisecond),
		MaxDetailPerTask:          getenvInt("CRAWLER_MAX_DETAIL_PER_TASK", 0),
		UAAContentReadDelay:       getenvNonNegativeSeconds("CRAWLER_UAA_CONTENT_READ_DELAY_SECONDS", 30*time.Second),
		UAAContentReadDelayJitter: getenvNonNegativeSeconds("CRAWLER_UAA_CONTENT_READ_DELAY_JITTER_SECONDS", 2*time.Second),
		VerificationAutoAttempts:  getenvInt("CRAWLER_VERIFICATION_AUTO_ATTEMPTS", 3),
		VerificationControlWait:   getenvNonNegativeSeconds("CRAWLER_VERIFICATION_CONTROL_WAIT_SECONDS", 12*time.Second),
		VerificationRetryDelay:    getenvNonNegativeSeconds("CRAWLER_VERIFICATION_RETRY_DELAY_SECONDS", 8*time.Second),
		VerificationPostClickWait: getenvNonNegativeSeconds("CRAWLER_VERIFICATION_POST_CLICK_WAIT_SECONDS", 8*time.Second),
		CloakManagerURL:           strings.TrimRight(getenvEither("CRAWLER_CLOAK_MANAGER_URL", "CRAWLER_CLOAK_MANAGER_BASE_URL", DefaultCloakManagerURL), "/"),
		CloakManagerToken:         os.Getenv("CRAWLER_CLOAK_MANAGER_TOKEN"),
		RequireCDP:                getenvBool("CRAWLER_REQUIRE_CDP", true),
		PageTimeout:               getenvMillis("CRAWLER_PAGE_TIMEOUT_MS", DefaultPageTimeout),
		CloakManagerLaunchTimeout: getenvSeconds("CRAWLER_CLOAK_MANAGER_LAUNCH_TIMEOUT_SECONDS", DefaultLaunchTimeout),
		CloakManagerProfilePrefix: getenv("CRAWLER_CLOAK_MANAGER_PROFILE_PREFIX", DefaultProfilePrefix),
		CDPRecoveryEnabled:        getenvBool("CRAWLER_CDP_RECOVERY_ENABLED", true),
		CDPRecoveryMaxAttempts:    clampInt(getenvInt("CRAWLER_CDP_RECOVERY_MAX_ATTEMPTS", DefaultCDPRecoveryMaxAttempts), 0, MaxCDPRecoveryMaxAttempts),
		CDPRecoveryRestartWait:    clampDuration(getenvNonNegativeSeconds("CRAWLER_CDP_RECOVERY_RESTART_WAIT_SECONDS", DefaultCDPRecoveryRestartWait), 0, MaxCDPRecoveryWait),
		CDPRecoveryBackoff:        clampDuration(getenvNonNegativeSeconds("CRAWLER_CDP_RECOVERY_BACKOFF_SECONDS", DefaultCDPRecoveryBackoff), 0, MaxCDPRecoveryWait),
		CloakFingerprint:          os.Getenv("CRAWLER_CLOAK_FINGERPRINT"),
		CloakFingerprintScope:     strings.ToLower(getenv("CRAWLER_CLOAK_FINGERPRINT_SCOPE", "profile")),
		CloakLocale:               os.Getenv("CRAWLER_CLOAK_LOCALE"),
		CloakTimezone:             os.Getenv("CRAWLER_CLOAK_TIMEZONE"),
		CloakPlatform:             strings.ToLower(getenv("CRAWLER_CLOAK_PLATFORM", "windows")),
		CloakHeadless:             os.Getenv("CRAWLER_CLOAK_HEADLESS"),
		CloakProxy:                getenvEither("CRAWLER_CLOAK_PROXY", "http_proxy", os.Getenv("HTTP_PROXY")),
		CloakGeoIP:                getenvBool("CRAWLER_CLOAK_GEOIP", false),
		CloakScreenWidth:          getenvInt("CRAWLER_CLOAK_SCREEN_WIDTH", 0),
		CloakScreenHeight:         getenvInt("CRAWLER_CLOAK_SCREEN_HEIGHT", 0),
		CloakHardwareConcurrency:  getenvInt("CRAWLER_CLOAK_HARDWARE_CONCURRENCY", 0),
		CloakGPUVendor:            os.Getenv("CRAWLER_CLOAK_GPU_VENDOR"),
		CloakGPURenderer:          os.Getenv("CRAWLER_CLOAK_GPU_RENDERER"),
		SmokeURL:                  os.Getenv("CRAWLER_SMOKE_URL"),
		SmokeSelector:             getenv("CRAWLER_SMOKE_SELECTOR", "body"),
		SmokeClickSelector:        os.Getenv("CRAWLER_SMOKE_CLICK_SELECTOR"),
		SmokeDownloadURL:          os.Getenv("CRAWLER_SMOKE_DOWNLOAD_URL"),
		SmokeDownloadMaxBytes:     getenvInt("CRAWLER_SMOKE_DOWNLOAD_MAX_BYTES", DefaultSmokeMaxBytes),
		SmokeSiteCode:             getenv("CRAWLER_SMOKE_SITE_CODE", "default"),
		SmokeProfileID:            getenv("CRAWLER_SMOKE_PROFILE_ID", "default"),
		SmokeAcceptLanguage:       os.Getenv("CRAWLER_SMOKE_ACCEPT_LANGUAGE"),
		SmokeUserAgent:            os.Getenv("CRAWLER_SMOKE_USER_AGENT"),
		SmokeTimezone:             os.Getenv("CRAWLER_SMOKE_TIMEZONE"),
		SmokeCookieName:           os.Getenv("CRAWLER_SMOKE_COOKIE_NAME"),
		SmokeCookieValue:          os.Getenv("CRAWLER_SMOKE_COOKIE_VALUE"),
		SmokeCookieDomain:         os.Getenv("CRAWLER_SMOKE_COOKIE_DOMAIN"),
	}
	return cfg, cfg.Validate()
}

func (c Config) Validate() error {
	if c.BrowserEngine == "" {
		return errors.New("CRAWLER_BROWSER_ENGINE is required")
	}
	if !c.IsCloakManager() {
		return fmt.Errorf("unsupported CRAWLER_BROWSER_ENGINE %q: stage 0 only supports cloak-manager", c.BrowserEngine)
	}
	if c.CloakManagerURL == "" {
		return errors.New("CRAWLER_CLOAK_MANAGER_URL is required")
	}
	if c.RedisURL == "" {
		return errors.New("CRAWLER_REDIS_URL is required")
	}
	if c.BackendBaseURL == "" {
		return errors.New("CRAWLER_BACKEND_BASE_URL is required")
	}
	if c.TaskStream == "" || c.ConsumerGroup == "" || c.ConsumerName == "" {
		return errors.New("Redis stream, consumer group, and consumer name are required")
	}
	if c.RequireCDP == false {
		return errors.New("CRAWLER_REQUIRE_CDP=false is not supported in Go worker")
	}
	if c.PageTimeout <= 0 {
		return errors.New("CRAWLER_PAGE_TIMEOUT_MS must be positive")
	}
	if c.CloakManagerLaunchTimeout <= 0 {
		return errors.New("CRAWLER_CLOAK_MANAGER_LAUNCH_TIMEOUT_SECONDS must be positive")
	}
	if c.CDPRecoveryMaxAttempts < 0 || c.CDPRecoveryRestartWait < 0 || c.CDPRecoveryBackoff < 0 {
		return errors.New("CDP recovery settings must be non-negative")
	}
	if c.SmokeDownloadMaxBytes <= 0 {
		return errors.New("CRAWLER_SMOKE_DOWNLOAD_MAX_BYTES must be positive")
	}
	if c.UAAContentReadDelay < 0 || c.UAAContentReadDelayJitter < 0 {
		return errors.New("UAA content read delay must be non-negative")
	}
	if c.VerificationAutoAttempts <= 0 {
		return errors.New("verification attempt counts must be positive")
	}
	if c.PendingClaimCount <= 0 || c.MaxConcurrentTasks <= 0 || c.DetailConcurrency <= 0 || c.StreamReadCount <= 0 {
		return errors.New("Redis queue counts and task concurrency must be positive")
	}
	return nil
}

func clampInt(value, minValue, maxValue int) int {
	if value < minValue {
		return minValue
	}
	if value > maxValue {
		return maxValue
	}
	return value
}

func clampDuration(value, minValue, maxValue time.Duration) time.Duration {
	if value < minValue {
		return minValue
	}
	if value > maxValue {
		return maxValue
	}
	return value
}

func (c Config) IsCloakManager() bool {
	switch strings.ToLower(c.BrowserEngine) {
	case "cloak", "cloakbrowser", "cloak-manager", "cloakbrowser-manager":
		return true
	default:
		return false
	}
}

func getenv(name, fallback string) string {
	value := os.Getenv(name)
	if value == "" {
		return fallback
	}
	return value
}

func getenvEither(primary, secondary, fallback string) string {
	if value := os.Getenv(primary); value != "" {
		return value
	}
	if value := os.Getenv(secondary); value != "" {
		return value
	}
	return fallback
}

func getenvBool(name string, fallback bool) bool {
	value := strings.ToLower(strings.TrimSpace(os.Getenv(name)))
	if value == "" {
		return fallback
	}
	return value == "true" || value == "1" || value == "yes" || value == "on"
}

func getenvInt(name string, fallback int) int {
	value := strings.TrimSpace(os.Getenv(name))
	if value == "" {
		return fallback
	}
	parsed, err := strconv.Atoi(value)
	if err != nil {
		return fallback
	}
	return parsed
}

func getenvMillis(name string, fallback time.Duration) time.Duration {
	value := getenvInt(name, 0)
	if value <= 0 {
		return fallback
	}
	return time.Duration(value) * time.Millisecond
}

func getenvSeconds(name string, fallback time.Duration) time.Duration {
	value := strings.TrimSpace(os.Getenv(name))
	if value == "" {
		return fallback
	}
	parsed, err := strconv.ParseFloat(value, 64)
	if err != nil || parsed <= 0 {
		return fallback
	}
	return time.Duration(parsed * float64(time.Second))
}

func getenvNonNegativeSeconds(name string, fallback time.Duration) time.Duration {
	value := strings.TrimSpace(os.Getenv(name))
	if value == "" {
		return fallback
	}
	parsed, err := strconv.ParseFloat(value, 64)
	if err != nil || parsed < 0 {
		return fallback
	}
	return time.Duration(parsed * float64(time.Second))
}

func defaultConsumerName() string {
	host, err := os.Hostname()
	if err == nil && host != "" {
		return host
	}
	return runtime.GOOS + "-worker"
}
