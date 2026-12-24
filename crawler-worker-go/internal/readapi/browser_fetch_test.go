package readapi

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func TestBrowserFetchRequestDecode(t *testing.T) {
	raw := `{"url":"https://example.com/a","cookie":"a=1; b=2","timeout":20,"profile":"p1"}`
	var body browserFetchRequest
	if err := json.Unmarshal([]byte(raw), &body); err != nil {
		t.Fatalf("decode: %v", err)
	}
	if body.URL != "https://example.com/a" || body.Cookie != "a=1; b=2" ||
		body.Timeout != 20 || body.Profile != "p1" {
		t.Fatalf("字段解析错误: %#v", body)
	}
}

func TestValidateBrowserFetchURL(t *testing.T) {
	allowed := []string{
		"https://example.com/a",
		"http://example.com:8080/x?q=1",
		"https://8.8.8.8/",
		"http://172.32.0.1/", // 172.32 不属于 172.16-31 内网段
	}
	blocked := []string{
		"",
		"ftp://example.com",
		"file:///etc/passwd",
		"http://127.0.0.1",
		"http://10.1.2.3",
		"http://172.16.0.1",
		"http://172.31.255.255",
		"http://192.168.1.1",
		"http://169.254.169.254",
		"http://100.100.100.200",
		"http://localhost",
		"http://a.localhost",
		"http://[::1]",
		"http://0.0.0.0",
		"https://metadata.google.internal",
	}
	for _, raw := range allowed {
		if err := validateBrowserFetchURL(raw); err != nil {
			t.Errorf("应放行 %q，实际被拦截: %v", raw, err)
		}
	}
	for _, raw := range blocked {
		if err := validateBrowserFetchURL(raw); err == nil {
			t.Errorf("应拦截 %q，实际放行", raw)
		}
	}
}

func TestBrowserProxyHostNoCredentials(t *testing.T) {
	cases := map[string]string{
		"http://user:secret@192.168.1.9:10808": "192.168.1.9:10808",
		"socks5://u:p@proxy.example.com:1080":  "proxy.example.com:1080",
		"10.0.0.5:8080":                        "10.0.0.5:8080",
		"  ":                                   "",
		"":                                     "",
	}
	for in, want := range cases {
		got := browserProxyHost(in)
		if got != want {
			t.Errorf("browserProxyHost(%q)=%q, 期望 %q", in, got, want)
		}
		if strings.Contains(got, "secret") || strings.Contains(got, "pass") || strings.Contains(got, ":p@") {
			t.Errorf("摘要里泄露了账号密码: %q", got)
		}
	}
}

func TestBrowserFetchQueueBound(t *testing.T) {
	if cap(browserFetchRunSlot) != 1 {
		t.Fatalf("全局并发容量应为 1，实际 %d", cap(browserFetchRunSlot))
	}
	if cap(browserFetchTickets) != 1+browserFetchMaxQueue {
		t.Fatalf("运行+排队名额应为 %d，实际 %d", 1+browserFetchMaxQueue, cap(browserFetchTickets))
	}
}

func TestAcquireBrowserFetchSlotCapacityOne(t *testing.T) {
	ctx := context.Background()
	release, ok := acquireBrowserFetchSlot(ctx, 20*time.Millisecond)
	if !ok {
		t.Fatal("首个请求应获得运行槽")
	}
	defer release()
	// 容量 1：第二个请求无法并行拿到运行槽，排队超时后返回 false。
	if _, ok := acquireBrowserFetchSlot(ctx, 20*time.Millisecond); ok {
		t.Fatal("并发容量应为 1，第二个请求不应并行获得运行槽")
	}
}

func TestHandleBrowserFetchRejectsNonPost(t *testing.T) {
	srv := &Server{}
	req := httptest.NewRequest(http.MethodGet, "/internal/browser/fetch", nil)
	rec := httptest.NewRecorder()
	srv.handleBrowserFetch(rec, req)
	assertBrowserFetchError(t, rec, http.StatusMethodNotAllowed, "BLOCKED")
}

func TestHandleBrowserFetchBlocksInternalURL(t *testing.T) {
	srv := &Server{}
	body := `{"url":"http://127.0.0.1:8080/","profile":"p1"}`
	req := httptest.NewRequest(http.MethodPost, "/internal/browser/fetch", strings.NewReader(body))
	rec := httptest.NewRecorder()
	srv.handleBrowserFetch(rec, req)
	assertBrowserFetchError(t, rec, http.StatusBadRequest, "BLOCKED")
}

func TestHandleBrowserFetchRequiresProfile(t *testing.T) {
	// profile 为空时在查找 Profile 之前即失败，不触发任何网络/浏览器调用。
	srv := &Server{}
	body := `{"url":"https://example.com/page"}`
	req := httptest.NewRequest(http.MethodPost, "/internal/browser/fetch", strings.NewReader(body))
	rec := httptest.NewRecorder()
	srv.handleBrowserFetch(rec, req)
	assertBrowserFetchError(t, rec, http.StatusConflict, "PROFILE_UNAVAILABLE")
}

func assertBrowserFetchError(t *testing.T, rec *httptest.ResponseRecorder, wantStatus int, wantCode string) {
	t.Helper()
	if rec.Code != wantStatus {
		t.Fatalf("状态码应为 %d，实际 %d，body=%s", wantStatus, rec.Code, rec.Body.String())
	}
	var resp map[string]any
	if err := json.Unmarshal(rec.Body.Bytes(), &resp); err != nil {
		t.Fatalf("响应不是合法 JSON: %v", err)
	}
	if resp["ok"] != false {
		t.Fatalf("失败响应 ok 应为 false，实际 %#v", resp["ok"])
	}
	if resp["error"] != wantCode {
		t.Fatalf("错误码应为 %q，实际 %#v", wantCode, resp["error"])
	}
}
