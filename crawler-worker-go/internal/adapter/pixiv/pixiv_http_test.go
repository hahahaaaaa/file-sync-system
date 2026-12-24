package pixiv

import (
	"context"
	"errors"
	"net/http"
	"net/http/httptest"
	"testing"

	"file-sync-system/crawler-worker-go/internal/httpx"
)

// 作品/系列被删除时接口返回 404（body 是 {"error":true,"body":[]}），
// 必须映射成 ErrNotFound，让调用方按「跳过」处理而不是把任务判失败。
func TestHTTPGetMaps404ToNotFound(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusNotFound)
		_, _ = w.Write([]byte(`{"error":true,"message":"","body":[]}`))
	}))
	defer server.Close()

	session := &httpSession{fetcher: &httpx.Fetcher{UserAgent: "test"}}
	if _, err := session.get(context.Background(), server.URL); !errors.Is(err, ErrNotFound) {
		t.Fatalf("expected ErrNotFound, got %v", err)
	}
}
