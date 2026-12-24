package readapi

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"file-sync-system/crawler-worker-go/internal/adapter/uaa"
	"file-sync-system/crawler-worker-go/internal/backend"
	"file-sync-system/crawler-worker-go/internal/config"
)

func TestCaptchaReportedForAffectedAccount(t *testing.T) {
	reported := make(chan backend.UsageReport, 1)
	api := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		var report backend.UsageReport
		if err := json.NewDecoder(r.Body).Decode(&report); err != nil {
			t.Error(err)
		}
		reported <- report
		_, _ = w.Write([]byte(`{"success":true}`))
	}))
	defer api.Close()
	cfg := config.Config{BackendBaseURL: api.URL}
	s := New(cfg, backend.New(cfg))
	s.reportCaptcha(context.Background(), uaa.ReadAccount{ID: 42}, uaa.ErrCaptchaSubmitRequired)
	select {
	case got := <-reported:
		if got.AccountID != 42 || got.Outcome != "VERIFICATION_REQUIRED" || got.ErrorCode != "478" {
			t.Fatalf("incorrect 478 report: %+v", got)
		}
	default:
		t.Fatal("missing captcha report")
	}
	w := httptest.NewRecorder()
	s.writeAllAccountsFailed(w, uaa.ErrCaptchaSubmitRequired, true)
	if !strings.Contains(w.Body.String(), "478") {
		t.Fatal(w.Body.String())
	}
}

func TestReadRequestParsesProxyFields(t *testing.T) {
	raw := `{"novelId":"16751392","accountId":3,"proxy":"http://user:pass@proxy.example.com:10808","proxySource":"SITE"}`
	var body readRequest
	if err := json.Unmarshal([]byte(raw), &body); err != nil {
		t.Fatalf("decode: %v", err)
	}
	if body.Proxy == "" || body.ProxySource != "SITE" {
		t.Fatalf("代理字段未解析: %#v", body)
	}
}

func TestProxyLabelNeverLeaksCredentials(t *testing.T) {
	label := proxyLabel("http://user:secret@proxy.example.com:10808")
	if label != "proxy.example.com:10808" {
		t.Fatalf("日志只允许 host:port，实际 %q", label)
	}
	if strings.Contains(label, "secret") || strings.Contains(label, "user") {
		t.Fatal("日志里不允许出现代理账号密码")
	}
	if got := proxyLabel("  "); got != "direct" {
		t.Fatalf("空代理应显示 direct，实际 %q", got)
	}
}

func TestClientKeyIncludesProxy(t *testing.T) {
	// ReadClient 的 Transport 在创建时固定：换了代理必须换缓存键，否则仍走旧出口。
	a := clientKey(3, "http://p1:10808")
	b := clientKey(3, "http://p2:10808")
	c := clientKey(3, "")
	if a == b {
		t.Fatal("不同代理不能共用同一个 client 缓存")
	}
	if a == c {
		t.Fatal("直连与走代理不能共用同一个 client 缓存")
	}
}

func TestDirectSource(t *testing.T) {
	if got := directSource(""); got != "DIRECT" {
		t.Fatalf("空代理应为 DIRECT，实际 %q", got)
	}
	if got := directSource("http://p:10808"); got != "SITE" {
		t.Fatalf("有代理但缺来源时应回退 SITE，实际 %q", got)
	}
}
