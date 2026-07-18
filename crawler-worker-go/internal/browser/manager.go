package browser

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/binary"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"regexp"
	"strconv"
	"strings"
	"sync"
	"time"

	"file-sync-system/crawler-worker-go/internal/config"
)

var safeNameRe = regexp.MustCompile(`[^A-Za-z0-9_.-]+`)
var profileRestartLocks sync.Map

type ManagerClient struct {
	baseURL    string
	token      string
	httpClient *http.Client
}

type Profile struct {
	ID     string `json:"id"`
	Name   string `json:"name"`
	Status string `json:"status"`
	CDPURL string `json:"cdp_url"`
}

type ProfileStatus struct {
	ProfileID string `json:"profile_id"`
	Status    string `json:"status"`
	CDPURL    string `json:"cdp_url"`
}

func NewManagerClient(cfg config.Config) *ManagerClient {
	return &ManagerClient{
		baseURL: strings.TrimRight(cfg.CloakManagerURL, "/"),
		token:   cfg.CloakManagerToken,
		httpClient: &http.Client{
			Timeout: cfg.CloakManagerLaunchTimeout,
		},
	}
}

func (c *ManagerClient) EnsureProfile(ctx context.Context, cfg config.Config, bundle SessionBundle, siteCode, profileID string) (Profile, error) {
	profileName := ProfileName(cfg, bundle, siteCode, profileID)
	payload := ProfilePayload(cfg, bundle, siteCode, profileID)

	profile, found, err := c.FindProfile(ctx, profileName)
	if err != nil {
		return Profile{}, err
	}
	if !found {
		profile, err = c.CreateProfile(ctx, payload)
		if err != nil {
			return Profile{}, err
		}
	}
	if profile.ID == "" {
		return Profile{}, fmt.Errorf("CloakBrowser Manager profile missing id: %s", profileName)
	}

	if strings.ToLower(profile.Status) == "running" {
		refreshed, err := c.GetProfile(ctx, profile.ID)
		if err == nil && refreshed.ID != "" {
			profile = refreshed
		}
	} else {
		if err := c.UpdateProfile(ctx, profile.ID, payload); err != nil {
			return Profile{}, err
		}
		launched, err := c.LaunchProfile(ctx, profile.ID)
		if err != nil {
			return Profile{}, err
		}
		if launched.ID != "" {
			profile = launched
		}
	}

	status, err := c.WaitForRunning(ctx, profile.ID, cfg.CloakManagerLaunchTimeout)
	if err != nil {
		return Profile{}, err
	}
	cdp := firstNonEmpty(profile.CDPURL, status.CDPURL, fmt.Sprintf("/api/profiles/%s/cdp", profile.ID))
	profile.CDPURL = c.AbsoluteURL(cdp)
	return profile, nil
}

func (c *ManagerClient) FindProfile(ctx context.Context, name string) (Profile, bool, error) {
	var profiles []Profile
	if err := c.requestJSON(ctx, http.MethodGet, "/api/profiles", nil, &profiles, http.StatusOK); err != nil {
		return Profile{}, false, err
	}
	for _, profile := range profiles {
		if profile.Name == name {
			return profile, true, nil
		}
	}
	return Profile{}, false, nil
}

func (c *ManagerClient) CreateProfile(ctx context.Context, payload map[string]any) (Profile, error) {
	var profile Profile
	err := c.requestJSON(ctx, http.MethodPost, "/api/profiles", payload, &profile, http.StatusOK, http.StatusCreated)
	return profile, err
}

func (c *ManagerClient) GetProfile(ctx context.Context, profileID string) (Profile, error) {
	var profile Profile
	err := c.requestJSON(ctx, http.MethodGet, "/api/profiles/"+url.PathEscape(profileID), nil, &profile, http.StatusOK)
	return profile, err
}

func (c *ManagerClient) UpdateProfile(ctx context.Context, profileID string, payload map[string]any) error {
	return c.requestJSON(ctx, http.MethodPut, "/api/profiles/"+url.PathEscape(profileID), payload, nil, http.StatusOK)
}

func (c *ManagerClient) LaunchProfile(ctx context.Context, profileID string) (Profile, error) {
	var profile Profile
	err := c.requestJSON(ctx, http.MethodPost, "/api/profiles/"+url.PathEscape(profileID)+"/launch", nil, &profile, http.StatusOK, http.StatusCreated, http.StatusConflict)
	return profile, err
}

func (c *ManagerClient) StopProfile(ctx context.Context, profileID string) error {
	return c.requestJSON(ctx, http.MethodPost, "/api/profiles/"+url.PathEscape(profileID)+"/stop", nil, nil, http.StatusOK, http.StatusAccepted, http.StatusConflict, http.StatusNotFound)
}

func (c *ManagerClient) RestartProfile(ctx context.Context, cfg config.Config, profileID string, wait time.Duration) (Profile, error) {
	lock := restartLock(profileID)
	lock.Lock()
	defer lock.Unlock()

	if err := c.StopProfile(ctx, profileID); err != nil {
		return Profile{}, err
	}
	sleep(ctx, wait)
	profile, err := c.LaunchProfile(ctx, profileID)
	if err != nil {
		return Profile{}, err
	}
	status, err := c.WaitForRunning(ctx, profileID, cfg.CloakManagerLaunchTimeout)
	if err != nil {
		return Profile{}, err
	}
	if profile.ID == "" {
		profile.ID = profileID
	}
	cdp := firstNonEmpty(profile.CDPURL, status.CDPURL, fmt.Sprintf("/api/profiles/%s/cdp", profileID))
	profile.CDPURL = c.AbsoluteURL(cdp)
	return profile, nil
}

func (c *ManagerClient) WaitForRunning(ctx context.Context, profileID string, timeout time.Duration) (ProfileStatus, error) {
	deadline := time.Now().Add(timeout)
	var last ProfileStatus
	for time.Now().Before(deadline) {
		var status ProfileStatus
		err := c.requestJSON(ctx, http.MethodGet, "/api/profiles/"+url.PathEscape(profileID)+"/status", nil, &status, http.StatusOK)
		if err != nil {
			return ProfileStatus{}, err
		}
		last = status
		if strings.ToLower(status.Status) == "running" {
			return status, nil
		}
		select {
		case <-ctx.Done():
			return ProfileStatus{}, ctx.Err()
		case <-time.After(time.Second):
		}
	}
	return ProfileStatus{}, fmt.Errorf("CloakBrowser Manager profile launch timeout: %s, status=%+v", profileID, last)
}

func (c *ManagerClient) AbsoluteURL(pathOrURL string) string {
	if strings.HasPrefix(pathOrURL, "http://") || strings.HasPrefix(pathOrURL, "https://") {
		return pathOrURL
	}
	return strings.TrimRight(c.baseURL, "/") + "/" + strings.TrimLeft(pathOrURL, "/")
}

func (c *ManagerClient) requestJSON(ctx context.Context, method, path string, payload any, out any, statuses ...int) error {
	var body io.Reader
	if payload != nil {
		encoded, err := json.Marshal(payload)
		if err != nil {
			return err
		}
		body = bytes.NewReader(encoded)
	}
	req, err := http.NewRequestWithContext(ctx, method, c.AbsoluteURL(path), body)
	if err != nil {
		return err
	}
	if payload != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	if c.token != "" {
		req.Header.Set("Authorization", "Bearer "+c.token)
	}
	resp, err := c.httpClient.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()

	if !statusAllowed(resp.StatusCode, statuses) {
		snippet, _ := io.ReadAll(io.LimitReader(resp.Body, 2048))
		return fmt.Errorf("%s %s returned %d: %s", method, path, resp.StatusCode, strings.TrimSpace(string(snippet)))
	}
	if out == nil || resp.StatusCode == http.StatusConflict {
		return nil
	}
	return json.NewDecoder(resp.Body).Decode(out)
}

func ProfilePayload(cfg config.Config, bundle SessionBundle, siteCode, profileID string) map[string]any {
	payload := map[string]any{
		"name":           ProfileName(cfg, bundle, siteCode, profileID),
		"platform":       cloakPlatform(cfg.CloakPlatform),
		"headless":       false,
		"geoip":          cfg.CloakGeoIP,
		"clipboard_sync": true,
		"auto_launch":    false,
		"humanize":       true,
		"human_preset":   "careful",
	}
	if headless, ok := optionalBool(cfg.CloakHeadless); ok {
		payload["headless"] = headless
	}
	if seed := FingerprintSeed(cfg, bundle, siteCode, profileID); seed > 0 {
		payload["fingerprint_seed"] = seed
	}
	optional := map[string]any{
		"proxy":                cfg.CloakProxy,
		"timezone":             firstNonEmpty(cfg.CloakTimezone, bundle.Timezone),
		"locale":               cloakLocale(cfg, bundle),
		"user_agent":           firstNonEmpty(bundle.UserAgent, bundle.Payload.Headers["User-Agent"], bundle.Payload.Headers["userAgent"]),
		"screen_width":         positiveInt(cfg.CloakScreenWidth),
		"screen_height":        positiveInt(cfg.CloakScreenHeight),
		"gpu_vendor":           cfg.CloakGPUVendor,
		"gpu_renderer":         cfg.CloakGPURenderer,
		"hardware_concurrency": positiveInt(cfg.CloakHardwareConcurrency),
	}
	for key, value := range optional {
		if isPresent(value) {
			payload[key] = value
		}
	}
	return payload
}

func ProfileName(cfg config.Config, bundle SessionBundle, siteCode, profileID string) string {
	effectiveSite := firstNonEmpty(siteCode, bundle.SiteCode, "default")
	effectiveProfile := firstNonEmpty(profileID, bundle.ProfileID, "default")
	return fmt.Sprintf("%s-%s-%s", safeName(firstNonEmpty(cfg.CloakManagerProfilePrefix, "crawler")), safeName(effectiveSite), safeName(effectiveProfile))
}

func FingerprintSeed(cfg config.Config, bundle SessionBundle, siteCode, profileID string) int64 {
	raw := cfg.CloakFingerprint
	if raw == "" {
		scope := firstNonEmpty(cfg.CloakFingerprintScope, "profile")
		if scope == "none" || scope == "shared" || scope == "default" {
			return 0
		}
		effectiveSite := firstNonEmpty(siteCode, bundle.SiteCode, "default")
		effectiveProfile := firstNonEmpty(profileID, bundle.ProfileID, "default")
		if scope == "site" {
			raw = "site:" + effectiveSite
		} else {
			raw = "profile:" + effectiveSite + ":" + effectiveProfile
		}
	}
	if parsed, err := strconv.ParseInt(strings.TrimSpace(raw), 10, 64); err == nil && parsed > 0 {
		return parsed
	}
	sum := sha256.Sum256([]byte(raw))
	value := binary.BigEndian.Uint64(sum[:8])%900000000 + 100000000
	return int64(value)
}

func safeName(value string) string {
	value = strings.TrimSpace(value)
	if value == "" {
		return "default"
	}
	return strings.Trim(safeNameRe.ReplaceAllString(value, "_"), "_")
}

func cloakPlatform(value string) string {
	switch strings.ToLower(value) {
	case "mac", "darwin":
		return "macos"
	case "linux", "macos":
		return strings.ToLower(value)
	default:
		return "windows"
	}
}

func cloakLocale(cfg config.Config, bundle SessionBundle) string {
	if cfg.CloakLocale != "" {
		return cfg.CloakLocale
	}
	if bundle.AcceptLanguage != "" {
		return normalizeLocale(bundle.AcceptLanguage)
	}
	return ""
}

func optionalBool(value string) (bool, bool) {
	switch strings.ToLower(strings.TrimSpace(value)) {
	case "true", "1", "yes", "on":
		return true, true
	case "false", "0", "no", "off":
		return false, true
	default:
		return false, false
	}
}

func positiveInt(value int) any {
	if value > 0 {
		return value
	}
	return nil
}

func isPresent(value any) bool {
	switch typed := value.(type) {
	case nil:
		return false
	case string:
		return typed != ""
	default:
		return true
	}
}

func firstNonEmpty(values ...string) string {
	for _, value := range values {
		if value != "" {
			return value
		}
	}
	return ""
}

func statusAllowed(status int, allowed []int) bool {
	for _, candidate := range allowed {
		if status == candidate {
			return true
		}
	}
	return false
}

func restartLock(profileID string) *sync.Mutex {
	value, _ := profileRestartLocks.LoadOrStore(profileID, &sync.Mutex{})
	return value.(*sync.Mutex)
}

func sleep(ctx context.Context, duration time.Duration) {
	if duration <= 0 {
		return
	}
	timer := time.NewTimer(duration)
	defer timer.Stop()
	select {
	case <-ctx.Done():
	case <-timer.C:
	}
}
