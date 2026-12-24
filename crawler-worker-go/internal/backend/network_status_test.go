package backend

import (
	"context"
	"net/http"
	"net/http/httptest"
	"sync"
	"sync/atomic"
	"testing"

	"file-sync-system/crawler-worker-go/internal/config"
)

// 回归：2026-12-02——worker 每轮都打印
//   network status unavailable taskId=7 err=GET /api/offline/network/status returned 500:
//   {"success":false,"message":"系统繁忙，请稍后重试","errorCode":"500"}
//
// 根因：后端 OfflineController 类级映射写成 @RequestMapping("/api/offline")，
// 而应用 context-path 已是 /api，真实路径是 /api/api/offline/network/status；
// 正常路径 404 后被 GlobalExceptionHandler 兜底成 500 + 「系统繁忙」。
//
// worker 只调这一个 offline 接口（file-watch / transfer 它不调用），
// 因此只需让它们兼容；策略是探测候选路径并缓存命中的那个。
//
// newTestClient 构造指向测试服务器的 client（baseURL 模拟生产的 .../api）。
func newTestClient(serverURL string, httpClient *http.Client) *Client {
	client := New(config.Config{BackendBaseURL: serverURL + "/api", ConsumerName: "worker-1"})
	client.httpClient = httpClient
	return client
}

// 后端前缀已修正：首选路径即可用，不应再探测第二个候选。
func TestNetworkOnlineUsesPrimaryPath(t *testing.T) {
	var fallbackHits int32
	mux := http.NewServeMux()
	mux.HandleFunc("/api/offline/network/status", func(w http.ResponseWriter, r *http.Request) {
		_, _ = w.Write([]byte(`{"success":true,"data":{"online":true}}`))
	})
	mux.HandleFunc("/api/api/offline/network/status", func(w http.ResponseWriter, r *http.Request) {
		atomic.AddInt32(&fallbackHits, 1)
		_, _ = w.Write([]byte(`{"success":true,"data":{"online":false}}`))
	})
	server := httptest.NewServer(mux)
	defer server.Close()

	client := newTestClient(server.URL, server.Client())
	online, err := client.NetworkOnline(context.Background())
	if err != nil {
		t.Fatalf("不应报错: %v", err)
	}
	if !online {
		t.Fatal("应读到 online=true")
	}
	if atomic.LoadInt32(&fallbackHits) != 0 {
		t.Fatalf("首选路径可用时不应探测兼容路径，实际 %d 次", fallbackHits)
	}
	if got := client.networkStatusPath(); got != "/offline/network/status" {
		t.Fatalf("应缓存首选路径，实际 %q", got)
	}
}

// 当前线上（双前缀）后端：首选路径 500 系统繁忙 → 自动换到兼容路径并缓存。
func TestNetworkOnlineFallsBackOnDoublePrefixBackend(t *testing.T) {
	var primaryHits, fallbackHits int32
	mux := http.NewServeMux()
	mux.HandleFunc("/api/offline/network/status", func(w http.ResponseWriter, r *http.Request) {
		atomic.AddInt32(&primaryHits, 1)
		w.WriteHeader(http.StatusInternalServerError)
		_, _ = w.Write([]byte(`{"success":false,"message":"系统繁忙，请稍后重试","data":null,"errorCode":"500"}`))
	})
	mux.HandleFunc("/api/api/offline/network/status", func(w http.ResponseWriter, r *http.Request) {
		atomic.AddInt32(&fallbackHits, 1)
		_, _ = w.Write([]byte(`{"success":true,"data":{"online":true}}`))
	})
	server := httptest.NewServer(mux)
	defer server.Close()

	client := newTestClient(server.URL, server.Client())
	online, err := client.NetworkOnline(context.Background())
	if err != nil {
		t.Fatalf("兼容路径可用时不应报错: %v", err)
	}
	if !online {
		t.Fatal("应读到 online=true")
	}
	if got := client.networkStatusPath(); got != "/api/offline/network/status" {
		t.Fatalf("应缓存兼容路径，实际 %q", got)
	}
	if atomic.LoadInt32(&primaryHits) != 1 || atomic.LoadInt32(&fallbackHits) != 1 {
		t.Fatalf("首次应各试一次，实际 primary=%d fallback=%d", primaryHits, fallbackHits)
	}

	// 关键：第二轮必须只打缓存路径，不能再撞一次 500。
	if _, err := client.NetworkOnline(context.Background()); err != nil {
		t.Fatalf("第二轮不应报错: %v", err)
	}
	if got := atomic.LoadInt32(&primaryHits); got != 1 {
		t.Fatalf("第二轮不应再访问注定失败的路径，主路径被访问 %d 次", got)
	}
	if got := atomic.LoadInt32(&fallbackHits); got != 2 {
		t.Fatalf("第二轮应直接用缓存路径，兼容路径被访问 %d 次", got)
	}
}

// 后端将来修好前缀：缓存路径失效时（返回「无端点」）应重新探测，切回首选路径。
func TestNetworkOnlineRediscoversWhenCachedPathDisappears(t *testing.T) {
	// 阶段一：只有兼容路径存在（当前线上双前缀后端）。
	compatOnly := true
	mux := http.NewServeMux()
	mux.HandleFunc("/api/offline/network/status", func(w http.ResponseWriter, r *http.Request) {
		if compatOnly {
			w.WriteHeader(http.StatusInternalServerError)
			_, _ = w.Write([]byte(`{"success":false,"message":"系统繁忙，请稍后重试"}`))
			return
		}
		_, _ = w.Write([]byte(`{"success":true,"data":{"online":true}}`))
	})
	mux.HandleFunc("/api/api/offline/network/status", func(w http.ResponseWriter, r *http.Request) {
		if !compatOnly {
			// 后端修好后兼容路径被删除：模拟 404。
			w.WriteHeader(http.StatusNotFound)
			_, _ = w.Write([]byte(`{"success":false,"message":"Not Found"}`))
			return
		}
		_, _ = w.Write([]byte(`{"success":true,"data":{"online":true}}`))
	})
	server := httptest.NewServer(mux)
	defer server.Close()

	client := newTestClient(server.URL, server.Client())
	if _, err := client.NetworkOnline(context.Background()); err != nil {
		t.Fatalf("首次不应报错: %v", err)
	}
	if got := client.networkStatusPath(); got != "/api/offline/network/status" {
		t.Fatalf("首次应缓存兼容路径，实际 %q", got)
	}

	// 阶段二：后端修正前缀（首选可用、兼容路径消失）。
	compatOnly = false
	online, err := client.NetworkOnline(context.Background())
	if err != nil {
		t.Fatalf("后端修正后不应报错: %v", err)
	}
	if !online {
		t.Fatal("应读到 online=true")
	}
	if got := client.networkStatusPath(); got != "/offline/network/status" {
		t.Fatalf("缓存失效后应重新探测并切回首选路径，实际 %q", got)
	}
}

// 两个候选都不可用：返回错误，但调用方按约定当作「在线」不暂停任务。
func TestNetworkOnlineReturnsErrorWhenAllPathsFail(t *testing.T) {
	mux := http.NewServeMux()
	mux.HandleFunc("/", func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusInternalServerError)
		_, _ = w.Write([]byte(`{"success":false,"message":"系统繁忙，请稍后重试"}`))
	})
	server := httptest.NewServer(mux)
	defer server.Close()

	client := newTestClient(server.URL, server.Client())
	online, err := client.NetworkOnline(context.Background())
	if err == nil {
		t.Fatal("两个路径都失败时应返回 error")
	}
	if !online {
		t.Fatal("问不到后端时应保守返回 online=true（不能据此暂停任务）")
	}
}

// 真正的网络错误（非「无端点」）不应触发候选路径轮询，避免多打请求。
func TestNetworkOnlineDoesNotProbeOnTransportError(t *testing.T) {
	var hits int32
	mux := http.NewServeMux()
	mux.HandleFunc("/", func(w http.ResponseWriter, r *http.Request) {
		atomic.AddInt32(&hits, 1)
		hijacker, ok := w.(http.Hijacker)
		if !ok {
			t.Error("需要 hijacker")
			return
		}
		conn, _, err := hijacker.Hijack()
		if err == nil {
			_ = conn.Close()
		}
	})
	server := httptest.NewServer(mux)
	defer server.Close()

	client := newTestClient(server.URL, server.Client())
	_, _ = client.NetworkOnline(context.Background())
	if got := atomic.LoadInt32(&hits); got > 1 {
		t.Fatalf("传输层错误不应触发候选路径轮询，实际请求 %d 次", got)
	}
}

// 并发调用不能出现数据竞争（缓存读写受 RWMutex 保护）。
func TestNetworkOnlineConcurrentSafe(t *testing.T) {
	mux := http.NewServeMux()
	mux.HandleFunc("/api/offline/network/status", func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusInternalServerError)
		_, _ = w.Write([]byte(`{"success":false,"message":"系统繁忙，请稍后重试"}`))
	})
	mux.HandleFunc("/api/api/offline/network/status", func(w http.ResponseWriter, r *http.Request) {
		_, _ = w.Write([]byte(`{"success":true,"data":{"online":true}}`))
	})
	server := httptest.NewServer(mux)
	defer server.Close()

	client := newTestClient(server.URL, server.Client())
	var wg sync.WaitGroup
	for i := 0; i < 8; i++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			for j := 0; j < 20; j++ {
				if _, err := client.NetworkOnline(context.Background()); err != nil {
					t.Errorf("并发调用不应报错: %v", err)
				}
			}
		}()
	}
	wg.Wait()
}

// isNoEndpointError 的判定边界。
func TestIsNoEndpointError(t *testing.T) {
	cases := []struct {
		name string
		err  error
		want bool
	}{
		{"nil", nil, false},
		{"404", &APIError{StatusCode: http.StatusNotFound}, true},
		{"500 系统繁忙", &APIError{StatusCode: 500, Message: "系统繁忙，请稍后重试"}, true},
		{"500 No endpoint", &APIError{StatusCode: 500, Message: "No endpoint GET /api/offline/network/status."}, true},
		{"500 真实异常", &APIError{StatusCode: 500, Message: "NullPointerException"}, false},
		{"400 参数错误", &APIError{StatusCode: 400, Message: "bad request"}, false},
	}
	for _, tc := range cases {
		if got := isNoEndpointError(tc.err); got != tc.want {
			t.Errorf("%s: 期望 %t，实际 %t", tc.name, tc.want, got)
		}
	}
}
