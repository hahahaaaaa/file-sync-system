package browser

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"reflect"
	"testing"
	"time"

	"file-sync-system/crawler-worker-go/internal/config"
)

func TestProfilePayloadUsesStableSettings(t *testing.T) {
	cfg := config.Config{
		CloakManagerProfilePrefix: "novel",
		CloakTimezone:             "Asia/Tokyo",
		CloakScreenWidth:          1366,
		CloakScreenHeight:         768,
		CloakHardwareConcurrency:  8,
		CloakGPUVendor:            "Intel",
		CloakGPURenderer:          "Mesa",
		CloakGeoIP:                true,
		CloakFingerprintScope:     "profile",
	}
	bundle := SessionBundle{
		SiteCode:       "uaa",
		ProfileID:      "main",
		AcceptLanguage: "zh-CN,zh;q=0.9",
		Timezone:       "Asia/Shanghai",
		UserAgent:      "Mozilla/5.0 Test",
	}

	payload := ProfilePayload(cfg, bundle, "uaa", "main", "socks5://user:pass@proxy:1080")

	if payload["name"] != "novel-uaa-main" {
		t.Fatalf("unexpected name: %v", payload["name"])
	}
	if payload["timezone"] != "Asia/Tokyo" {
		t.Fatalf("unexpected timezone: %v", payload["timezone"])
	}
	if payload["locale"] != "zh-CN" {
		t.Fatalf("unexpected locale: %v", payload["locale"])
	}
	if payload["user_agent"] != nil {
		t.Fatalf("user_agent 不在 Manager schema 里，不应发送: %v", payload["user_agent"])
	}
	if payload["headless"] != nil {
		t.Fatalf("headless 不在 Manager schema 里，不应发送: %v", payload["headless"])
	}
	allowed := map[string]bool{
		"name": true, "fingerprint_seed": true, "proxy": true, "timezone": true, "locale": true,
		"screen_width": true, "screen_height": true, "gpu_family": true, "humanize": true,
		"human_preset": true, "geoip": true, "clipboard_sync": true, "auto_launch": true,
	}
	for key := range payload {
		if !allowed[key] {
			t.Fatalf("payload 含 Manager 不接受的字段: %s", key)
		}
	}
	if FingerprintSeed(cfg, bundle, "uaa", "main") != FingerprintSeed(cfg, bundle, "uaa", "main") {
		t.Fatal("fingerprint seed is not stable")
	}
}

func TestProfileNameSanitizesValues(t *testing.T) {
	cfg := config.Config{CloakManagerProfilePrefix: "novel crawler"}

	got := ProfileName(cfg, SessionBundle{}, "sis001", "main/profile")

	if got != "novel_crawler-sis001-main_profile" {
		t.Fatalf("unexpected profile name: %s", got)
	}
}

func TestEnsureProfileCreatesLaunchesAndWaits(t *testing.T) {
	requests := make([]string, 0)
	var createdPayload map[string]any
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		requests = append(requests, r.Method+" "+r.URL.Path)
		switch r.Method + " " + r.URL.Path {
		case "GET /api/profiles":
			writeJSON(t, w, []Profile{})
		case "POST /api/profiles":
			if err := json.NewDecoder(r.Body).Decode(&createdPayload); err != nil {
				t.Fatalf("decode create payload: %v", err)
			}
			w.WriteHeader(http.StatusCreated)
			writeJSON(t, w, Profile{ID: "profile-1", Name: "crawler-uaa-main", Status: "stopped"})
		case "PUT /api/profiles/profile-1":
			writeJSON(t, w, Profile{ID: "profile-1", Name: "crawler-uaa-main", Status: "stopped"})
		case "POST /api/profiles/profile-1/launch":
			writeJSON(t, w, Profile{ID: "profile-1", Name: "crawler-uaa-main", Status: "starting"})
		case "GET /api/profiles/profile-1/status":
			writeJSON(t, w, ProfileStatus{ProfileID: "profile-1", Status: "running", CDPURL: "/api/profiles/profile-1/cdp"})
		default:
			t.Fatalf("unexpected request: %s %s", r.Method, r.URL.Path)
		}
	}))
	defer server.Close()

	cfg := config.Config{
		CloakManagerURL:           server.URL,
		CloakManagerLaunchTimeout: time.Second,
		CloakManagerProfilePrefix: "crawler",
		CloakFingerprintScope:     "profile",
	}
	profile, err := NewManagerClient(cfg).EnsureProfile(context.Background(), cfg, SessionBundle{}, "uaa", "main", "http://proxy:10808")
	if err != nil {
		t.Fatalf("ensure profile: %v", err)
	}

	if profile.CDPURL != server.URL+"/api/profiles/profile-1/cdp" {
		t.Fatalf("unexpected cdp url: %s", profile.CDPURL)
	}
	if createdPayload["name"] != "crawler-uaa-main" {
		t.Fatalf("unexpected create payload name: %v", createdPayload["name"])
	}
	expected := []string{
		"GET /api/profiles",
		"GET /api/profiles",
		"GET /api/profiles",
		"POST /api/profiles",
		"PUT /api/profiles/profile-1",
		"POST /api/profiles/profile-1/launch",
		"GET /api/profiles/profile-1/status",
	}
	if !reflect.DeepEqual(requests, expected) {
		t.Fatalf("requests mismatch:\nwant %#v\n got %#v", expected, requests)
	}
}

func TestEnsureProfileReusesRunningSiteProfile(t *testing.T) {
	requests := make([]string, 0)
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		requests = append(requests, r.Method+" "+r.URL.Path)
		switch r.Method + " " + r.URL.Path {
		case "GET /api/profiles":
			writeJSON(t, w, []Profile{{ID: "profile-9", Name: "crawler-sis001-sis001-main", Status: "running", Proxy: "http://proxy:10808"}})
		case "GET /api/profiles/profile-9":
			writeJSON(t, w, Profile{ID: "profile-9", Name: "crawler-sis001-sis001-main", Status: "running", Proxy: "http://proxy:10808"})
		case "GET /api/profiles/profile-9/status":
			writeJSON(t, w, ProfileStatus{ProfileID: "profile-9", Status: "running", CDPURL: "/api/profiles/profile-9/cdp"})
		default:
			t.Fatalf("unexpected request: %s %s", r.Method, r.URL.Path)
		}
	}))
	defer server.Close()

	cfg := config.Config{
		CloakManagerURL:           server.URL,
		CloakManagerLaunchTimeout: time.Second,
		CloakManagerProfilePrefix: "crawler",
	}
	profile, err := NewManagerClient(cfg).EnsureProfile(context.Background(), cfg, SessionBundle{}, "sis001", "", "http://proxy:10808")
	if err != nil {
		t.Fatalf("ensure profile: %v", err)
	}
	if profile.ID != "profile-9" || profile.CDPURL != server.URL+"/api/profiles/profile-9/cdp" {
		t.Fatalf("unexpected profile: %#v", profile)
	}
	expected := []string{
		"GET /api/profiles",
		"GET /api/profiles",
		"GET /api/profiles/profile-9",
		"GET /api/profiles/profile-9/status",
	}
	if !reflect.DeepEqual(requests, expected) {
		t.Fatalf("requests mismatch:\nwant %#v\n got %#v", expected, requests)
	}
}

func TestEnsureProfileClearsStaleProxyOnStoppedProfile(t *testing.T) {
	requests := make([]string, 0)
	updatedPayload := map[string]any{}
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		requests = append(requests, r.Method+" "+r.URL.Path)
		switch r.Method + " " + r.URL.Path {
		case "GET /api/profiles":
			writeJSON(t, w, []Profile{{ID: "profile-9", Name: "crawler-sis001-sis001-main", Status: "stopped", Proxy: "http://proxy:10808"}})
		case "PUT /api/profiles/profile-9":
			if err := json.NewDecoder(r.Body).Decode(&updatedPayload); err != nil {
				t.Fatalf("decode update payload: %v", err)
			}
			writeJSON(t, w, Profile{ID: "profile-9", Name: "crawler-sis001-sis001-main", Status: "stopped"})
		case "POST /api/profiles/profile-9/launch":
			writeJSON(t, w, Profile{ID: "profile-9", Name: "crawler-sis001-sis001-main", Status: "starting"})
		case "GET /api/profiles/profile-9/status":
			writeJSON(t, w, ProfileStatus{ProfileID: "profile-9", Status: "running", CDPURL: "/api/profiles/profile-9/cdp"})
		default:
			t.Fatalf("unexpected request: %s %s", r.Method, r.URL.Path)
		}
	}))
	defer server.Close()

	cfg := config.Config{
		CloakManagerURL:           server.URL,
		CloakManagerLaunchTimeout: time.Second,
		CloakManagerProfilePrefix: "crawler",
	}
	if _, err := NewManagerClient(cfg).EnsureProfile(context.Background(), cfg, SessionBundle{}, "sis001", "", ""); err != nil {
		t.Fatalf("ensure profile: %v", err)
	}
	expected := []string{
		"GET /api/profiles",
		"GET /api/profiles",
		"PUT /api/profiles/profile-9",
		"POST /api/profiles/profile-9/launch",
		"GET /api/profiles/profile-9/status",
	}
	if !reflect.DeepEqual(requests, expected) {
		t.Fatalf("requests mismatch:\nwant %#v\n got %#v", expected, requests)
	}
	if proxy, ok := updatedPayload["proxy"]; !ok || proxy != "" {
		t.Fatalf("直连时必须把 Profile 代理清空: %#v", updatedPayload)
	}
}

func TestEnsureProfileRejectsProxyMismatchOnRunningSharedProfile(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.Method + " " + r.URL.Path {
		case "GET /api/profiles":
			writeJSON(t, w, []Profile{{ID: "profile-9", Name: "crawler-sis001-sis001-main", Status: "running", Proxy: "http://old-proxy:10808"}})
		default:
			t.Fatalf("共享 Profile 代理冲突时不应改写 Profile，收到请求: %s %s", r.Method, r.URL.Path)
		}
	}))
	defer server.Close()

	cfg := config.Config{
		CloakManagerURL:           server.URL,
		CloakManagerLaunchTimeout: time.Second,
		CloakManagerProfilePrefix: "crawler",
	}
	if _, err := NewManagerClient(cfg).EnsureProfile(context.Background(), cfg, SessionBundle{}, "sis001", "", ""); err == nil {
		t.Fatal("共享会话 Profile 正在运行且代理不一致时应明确失败")
	}
}

func TestRestartProfileStopsLaunchesAndWaits(t *testing.T) {
	requests := make([]string, 0)
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		requests = append(requests, r.Method+" "+r.URL.Path)
		switch r.Method + " " + r.URL.Path {
		case "POST /api/profiles/profile-1/stop":
			writeJSON(t, w, map[string]any{})
		case "POST /api/profiles/profile-1/launch":
			writeJSON(t, w, Profile{ID: "profile-1", Name: "crawler-uaa-main", Status: "starting"})
		case "GET /api/profiles/profile-1/status":
			writeJSON(t, w, ProfileStatus{ProfileID: "profile-1", Status: "running", CDPURL: "/api/profiles/profile-1/cdp"})
		default:
			t.Fatalf("unexpected request: %s %s", r.Method, r.URL.Path)
		}
	}))
	defer server.Close()

	cfg := config.Config{
		CloakManagerURL:           server.URL,
		CloakManagerLaunchTimeout: time.Second,
	}
	profile, err := NewManagerClient(cfg).RestartProfile(context.Background(), cfg, "profile-1", 0)
	if err != nil {
		t.Fatalf("restart profile: %v", err)
	}

	if profile.CDPURL != server.URL+"/api/profiles/profile-1/cdp" {
		t.Fatalf("unexpected cdp url: %s", profile.CDPURL)
	}
	expected := []string{
		"POST /api/profiles/profile-1/stop",
		"POST /api/profiles/profile-1/launch",
		"GET /api/profiles/profile-1/status",
	}
	if !reflect.DeepEqual(requests, expected) {
		t.Fatalf("requests mismatch:\nwant %#v\n got %#v", expected, requests)
	}
}

func TestSessionBundleHeadersAndCookies(t *testing.T) {
	bundle := SessionBundle{
		AcceptLanguage: "zh-CN,zh;q=0.9",
		Payload: SessionPayload{
			Headers: map[string]string{
				"acceptLanguage": "ja-JP,ja;q=0.9",
			},
			Cookies: []SessionCookie{
				{Name: "sid", Value: "abc", Domain: ".example.com", SameSite: "None", Secure: true, Expires: 123},
			},
		},
	}

	headers := ExtraHTTPHeaders(bundle)
	if headers["Accept-Language"] != "ja-JP,ja;q=0.9" {
		t.Fatalf("unexpected headers: %#v", headers)
	}
	cookies := CookieParams(bundle)
	if len(cookies) != 1 {
		t.Fatalf("unexpected cookie count: %d", len(cookies))
	}
	if *cookies[0].Domain != ".example.com" || *cookies[0].Path != "/" || *cookies[0].SameSite != "None" {
		t.Fatalf("unexpected cookie: %#v", cookies[0])
	}
}

func TestIsRecoverableCDPError(t *testing.T) {
	if !IsRecoverableCDPError(context.DeadlineExceeded) {
		t.Fatal("timeout should be recoverable")
	}
	if !IsRecoverableCDPError(&fakeError{"ConnectOverCDP failed: websocket 503"}) {
		t.Fatal("websocket 503 should be recoverable")
	}
	if IsRecoverableCDPError(&fakeError{"selector not found"}) {
		t.Fatal("business parsing error should not be recoverable")
	}
}

type fakeError struct {
	message string
}

func (e *fakeError) Error() string {
	return e.message
}

func writeJSON(t *testing.T, w http.ResponseWriter, value any) {
	t.Helper()
	w.Header().Set("Content-Type", "application/json")
	if err := json.NewEncoder(w).Encode(value); err != nil {
		t.Fatalf("write json: %v", err)
	}
}
