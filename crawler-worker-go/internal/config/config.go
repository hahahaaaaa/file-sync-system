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
	// DefaultFollowTaskStream 是追更任务独立 Stream：worker 先 drain 它，再消费普通任务（D20 串行屏障）。
	DefaultFollowTaskStream           = "crawler:tasks:follow"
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

	// CloakBrowser / worker 运行参数：按当前运行的 main profile 与生产 compose 固定写死，
	// 不再读取环境变量（2026-11-08）。main profile 实测值：
	//   fingerprint_seed=87076、1920x1080、geoip=false、gpu_family=auto、humanize=true、
	//   human_preset=careful、timezone/locale 由容器 TZ=Asia/Shanghai 与 zh-CN 决定。
	// 注意：改动 fingerprint / 屏幕 / locale 会改变浏览器指纹，可能让已登录站点的
	// cf_clearance 与 Cookie 失效，变更必须先在测试站点验证。
	DefaultCloakManagerToken        = ""
	DefaultCloakFingerprint         = "87076"
	DefaultCloakFingerprintScope    = "profile"
	DefaultCloakTimezone            = "Asia/Shanghai"
	DefaultCloakLocale              = "zh-CN"
	DefaultCloakPlatform            = "windows"
	DefaultCloakScreenWidth         = 1920
	DefaultCloakScreenHeight        = 1080
	DefaultCloakGPUVendor           = ""
	DefaultCloakGPURenderer         = ""
	DefaultCloakHardwareConcurrency = 0
	DefaultCloakHeadless            = "false"
	DefaultCloakGeoIP               = false
	DefaultRequireCDP               = true

	// X11 helper 走的是 OS 级真实点击，连续点击会抬高 Cloudflare 风险分，
	// 因此 helper 路径默认只点一次、点击后等 30 秒再判定。
	DefaultX11ClickMaxAttempts   = 1
	DefaultX11ClickPostClickWait = 30 * time.Second
)

type Config struct {
	BrowserEngine             string
	RedisURL                  string
	BackendBaseURL            string
	TaskStream                string
	FollowTaskStream          string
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
	UAAAllowEmptyCookie       bool
	UAABrowserOnly            bool
	UAAAPIEnabled             bool
	UAAAPILoginName           string
	UAAAPIPassword            string
	UAAAPIBootstrap           string
	UAAAPIBase                string
	UAAAPIViewIDNovels        string
	UAAMemberChapters         bool
	// ReadAPIAddr 是同步阅读接口的监听地址（UAA 在线阅读按需入库）。
	// 默认绑 0.0.0.0 方便容器互访，对外只通过 compose expose，不发布端口。
	ReadAPIAddr               string
	SIS001Cookie              string
	SIS001UserAgent           string
	VerificationAutoAttempts  int
	VerificationAutoWait      time.Duration
	VerificationControlWait   time.Duration
	VerificationRetryDelay    time.Duration
	VerificationPostClickWait time.Duration
	CloakManagerURL           string
	X11ClickURL               string
	X11ClickForceCSS          string
	X11ClickMaxAttempts       int
	X11ClickPostClickWait     time.Duration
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

const (
	// uaaAPIBootstrapDefault 是 UAA 登录入口默认域名；主站/备用域名以「站点账户」配置为准。
	uaaAPIBootstrapDefault = "https://api.t26jiu1603.com"
	// defaultChromeUserAgent 与 CloakBrowser profile 的指纹 UA 保持一致；cookie 只有 UA 一致才有效。
	defaultChromeUserAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/146.0.0.0 Safari/537.36"
)

func Load() (Config, error) {
	cfg := Config{
		// 引擎 / 队列名称等为固定部署常量，不再读取 CRAWLER_* 环境变量。
		BrowserEngine:             DefaultBrowserEngine,
		RedisURL:                  getenv("CRAWLER_REDIS_URL", DefaultRedisURL),
		BackendBaseURL:            strings.TrimRight(getenv("CRAWLER_BACKEND_BASE_URL", DefaultBackendBaseURL), "/"),
		TaskStream:                DefaultTaskStream,
		FollowTaskStream:          getenv("CRAWLER_FOLLOW_TASK_STREAM", DefaultFollowTaskStream),
		ConsumerGroup:             DefaultConsumerGroup,
		ConsumerName:              getenv("CRAWLER_CONSUMER_NAME", defaultConsumerName()),
		CheckpointPrefix:          DefaultCheckpointPrefix,
		StreamBlock:               getenvMillis("CRAWLER_STREAM_BLOCK_MS", 5*time.Second),
		PendingClaimIdle:          getenvMillis("CRAWLER_PENDING_CLAIM_IDLE_MS", 60*time.Second),
		PendingClaimCount:         getenvInt("CRAWLER_PENDING_CLAIM_COUNT", 5),
		TaskLockTTL:               getenvMillis("CRAWLER_TASK_LOCK_TTL_MS", 300*time.Second),
		TaskLockRefresh:           getenvMillis("CRAWLER_TASK_LOCK_REFRESH_MS", 60*time.Second),
		MaxConcurrentTasks:        getenvInt("CRAWLER_MAX_CONCURRENT_TASKS", 4),
		DetailConcurrency:         getenvInt("CRAWLER_DETAIL_CONCURRENCY", 1),
		StreamReadCount:           getenvInt("CRAWLER_STREAM_READ_COUNT", 1),
		RequestDelay:              getenvSeconds("CRAWLER_REQUEST_DELAY_SECONDS", 1500*time.Millisecond),
		MaxDetailPerTask:          getenvInt("CRAWLER_MAX_DETAIL_PER_TASK", 0),
		UAAContentReadDelay:       4 * time.Second, // 固定节奏，不再用环境变量
		UAAContentReadDelayJitter: 1 * time.Second,
		UAAAllowEmptyCookie:       getenvBool("CRAWLER_UAA_ALLOW_EMPTY_COOKIE", false),
		UAABrowserOnly:            getenvBool("CRAWLER_UAA_BROWSER_ONLY", false),
		UAAAPIEnabled:             true, // UAA 一律走 App 接口
		UAAAPILoginName:           "",   // 只从后端「站点账户」取，不再读环境变量
		UAAAPIPassword:            "",   // 只从后端「站点账户」取，不再读环境变量
		UAAAPIBootstrap:           uaaAPIBootstrapDefault,
		UAAAPIBase:                "", // 从「站点账户」读取主站地址
		UAAAPIViewIDNovels:        strings.TrimSpace(os.Getenv("CRAWLER_UAA_API_VIEWID_NOVELS")),
		UAAMemberChapters:         true, // 默认值；站点账户/任务开关可覆盖
		ReadAPIAddr:               getenv("CRAWLER_READ_API_ADDR", "0.0.0.0:8099"),
		SIS001Cookie:              "", // cookie 只从 profile 浏览器实时读，不再读环境变量
		SIS001UserAgent:           defaultChromeUserAgent,
		VerificationAutoAttempts:  getenvInt("CRAWLER_VERIFICATION_AUTO_ATTEMPTS", 10),
		VerificationAutoWait:      getenvNonNegativeSeconds("CRAWLER_VERIFICATION_AUTO_WAIT_SECONDS", 30*time.Second),
		VerificationControlWait:   getenvNonNegativeSeconds("CRAWLER_VERIFICATION_CONTROL_WAIT_SECONDS", 12*time.Second),
		VerificationRetryDelay:    getenvNonNegativeSeconds("CRAWLER_VERIFICATION_RETRY_DELAY_SECONDS", 2*time.Second),
		VerificationPostClickWait: getenvNonNegativeSeconds("CRAWLER_VERIFICATION_POST_CLICK_WAIT_SECONDS", 10*time.Second),
		CloakManagerURL:           DefaultCloakManagerURL,
		X11ClickURL:               strings.TrimRight(os.Getenv("CRAWLER_X11_CLICK_URL"), "/"),
		X11ClickForceCSS:          strings.TrimSpace(os.Getenv("CRAWLER_X11_FORCE_CSS")),
		X11ClickMaxAttempts:       getenvInt("CRAWLER_X11_MAX_ATTEMPTS", DefaultX11ClickMaxAttempts),
		X11ClickPostClickWait:     getenvSeconds("CRAWLER_X11_POST_CLICK_WAIT_SECONDS", DefaultX11ClickPostClickWait),
		CloakManagerToken:         DefaultCloakManagerToken,
		RequireCDP:                DefaultRequireCDP,
		PageTimeout:               getenvMillis("CRAWLER_PAGE_TIMEOUT_MS", DefaultPageTimeout),
		CloakManagerLaunchTimeout: DefaultLaunchTimeout,
		CloakManagerProfilePrefix: DefaultProfilePrefix,
		CDPRecoveryEnabled:        getenvBool("CRAWLER_CDP_RECOVERY_ENABLED", true),
		CDPRecoveryMaxAttempts:    clampInt(getenvInt("CRAWLER_CDP_RECOVERY_MAX_ATTEMPTS", DefaultCDPRecoveryMaxAttempts), 0, MaxCDPRecoveryMaxAttempts),
		CDPRecoveryRestartWait:    clampDuration(getenvNonNegativeSeconds("CRAWLER_CDP_RECOVERY_RESTART_WAIT_SECONDS", DefaultCDPRecoveryRestartWait), 0, MaxCDPRecoveryWait),
		CDPRecoveryBackoff:        clampDuration(getenvNonNegativeSeconds("CRAWLER_CDP_RECOVERY_BACKOFF_SECONDS", DefaultCDPRecoveryBackoff), 0, MaxCDPRecoveryWait),
		// CloakBrowser profile 指纹按当前运行的 main profile 写死，环境变量一律不生效。
		CloakFingerprint:         DefaultCloakFingerprint,
		CloakFingerprintScope:    DefaultCloakFingerprintScope,
		CloakLocale:              DefaultCloakLocale,
		CloakTimezone:            DefaultCloakTimezone,
		CloakPlatform:            DefaultCloakPlatform,
		CloakHeadless:            DefaultCloakHeadless,
		CloakGeoIP:               DefaultCloakGeoIP,
		CloakScreenWidth:         DefaultCloakScreenWidth,
		CloakScreenHeight:        DefaultCloakScreenHeight,
		CloakHardwareConcurrency: DefaultCloakHardwareConcurrency,
		CloakGPUVendor:           DefaultCloakGPUVendor,
		CloakGPURenderer:         DefaultCloakGPURenderer,
		SmokeURL:                 os.Getenv("CRAWLER_SMOKE_URL"),
		SmokeSelector:            getenv("CRAWLER_SMOKE_SELECTOR", "body"),
		SmokeClickSelector:       os.Getenv("CRAWLER_SMOKE_CLICK_SELECTOR"),
		SmokeDownloadURL:         os.Getenv("CRAWLER_SMOKE_DOWNLOAD_URL"),
		SmokeDownloadMaxBytes:    getenvInt("CRAWLER_SMOKE_DOWNLOAD_MAX_BYTES", DefaultSmokeMaxBytes),
		SmokeSiteCode:            getenv("CRAWLER_SMOKE_SITE_CODE", "default"),
		SmokeProfileID:           getenv("CRAWLER_SMOKE_PROFILE_ID", "default"),
		SmokeAcceptLanguage:      os.Getenv("CRAWLER_SMOKE_ACCEPT_LANGUAGE"),
		SmokeUserAgent:           os.Getenv("CRAWLER_SMOKE_USER_AGENT"),
		SmokeTimezone:            os.Getenv("CRAWLER_SMOKE_TIMEZONE"),
		SmokeCookieName:          os.Getenv("CRAWLER_SMOKE_COOKIE_NAME"),
		SmokeCookieValue:         os.Getenv("CRAWLER_SMOKE_COOKIE_VALUE"),
		SmokeCookieDomain:        os.Getenv("CRAWLER_SMOKE_COOKIE_DOMAIN"),
	}
	return cfg, cfg.Validate()
}

func (c Config) Validate() error {
	if c.BrowserEngine == "" {
		return errors.New("browser engine is required")
	}
	if !c.IsCloakManager() {
		return fmt.Errorf("unsupported browser engine %q: stage 0 only supports cloak-manager", c.BrowserEngine)
	}
	if c.CloakManagerURL == "" {
		return errors.New("cloak manager URL is required")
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
	if !c.RequireCDP {
		return errors.New("RequireCDP=false is not supported in Go worker")
	}
	if c.PageTimeout <= 0 {
		return errors.New("CRAWLER_PAGE_TIMEOUT_MS must be positive")
	}
	if c.CloakManagerLaunchTimeout <= 0 {
		return errors.New("cloak manager launch timeout must be positive")
	}
	if c.CDPRecoveryMaxAttempts < 0 || c.CDPRecoveryRestartWait < 0 || c.CDPRecoveryBackoff < 0 {
		return errors.New("CDP recovery settings must be non-negative")
	}
	if c.SmokeDownloadMaxBytes <= 0 {
		return errors.New("CRAWLER_SMOKE_DOWNLOAD_MAX_BYTES must be positive")
	}
	// Cookie 由运行时从 CloakBrowser profile 实时读取（见 md/爬虫Cookie公共组件.md），
	// UA 内置为与 profile 指纹一致的 Chrome UA，因此这里不再校验环境变量。
	// 账号密码改为任务开始时从后端「站点账户」读取，不再要求环境变量
	if c.UAAContentReadDelay < 0 || c.UAAContentReadDelayJitter < 0 {
		return errors.New("UAA content read delay must be non-negative")
	}
	if c.VerificationAutoAttempts <= 0 {
		return errors.New("verification attempt counts must be positive")
	}
	if c.X11ClickMaxAttempts <= 0 {
		return errors.New("CRAWLER_X11_MAX_ATTEMPTS must be positive")
	}
	if c.X11ClickForceCSS != "" {
		if _, _, ok := ParseClickPoint(c.X11ClickForceCSS); !ok {
			return fmt.Errorf("CRAWLER_X11_FORCE_CSS must be \"x,y\" in CSS pixels, got %q", c.X11ClickForceCSS)
		}
	}
	if c.PendingClaimCount <= 0 || c.MaxConcurrentTasks <= 0 || c.DetailConcurrency <= 0 || c.StreamReadCount <= 0 {
		return errors.New("Redis queue counts and task concurrency must be positive")
	}
	return nil
}

// ParseClickPoint 解析 "x,y" 形式的 CSS 坐标，供 X11 落点对照实验写死点击点。
func ParseClickPoint(value string) (float64, float64, bool) {
	parts := strings.Split(value, ",")
	if len(parts) != 2 {
		return 0, 0, false
	}
	x, err := strconv.ParseFloat(strings.TrimSpace(parts[0]), 64)
	if err != nil || x < 0 {
		return 0, 0, false
	}
	y, err := strconv.ParseFloat(strings.TrimSpace(parts[1]), 64)
	if err != nil || y < 0 {
		return 0, 0, false
	}
	return x, y, true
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

// SiteCookie 返回站点在 HTTP 直连模式下的兜底 Cookie。
// 新增站点时在这里登记即可，公共组件会按站点读取。
func (c Config) SiteCookie(siteCode string) string {
	switch strings.ToLower(strings.TrimSpace(siteCode)) {
	case "sis001":
		return c.SIS001Cookie
	default:
		return ""
	}
}
