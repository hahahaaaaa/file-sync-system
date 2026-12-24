package pixiv

import (
	"context"
	"encoding/base64"
	"net/http"
	"net/http/httptest"
	"testing"
)

// downloadPixivCover 必须真的把图片字节取回来并算出 base64 / mime / size / hash，
// 采集时才能把封面一起入库（不再依赖书库首次展示的懒回填）。
func TestDownloadPixivCover(t *testing.T) {
	jpeg := []byte{0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10, 'J', 'F', 'I', 'F', 0x00, 0x01, 0xFF, 0xD9}
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "image/jpeg")
		_, _ = w.Write(jpeg)
	}))
	defer server.Close()

	session := &httpSession{request: map[string]any{}}
	cover, err := downloadPixivCover(context.Background(), session, server.URL+"/cover.jpg")
	if err != nil {
		t.Fatalf("downloadPixivCover() error = %v", err)
	}
	decoded, err := base64.StdEncoding.DecodeString(cover.Base64)
	if err != nil {
		t.Fatalf("base64 decode error = %v", err)
	}
	if len(decoded) != len(jpeg) {
		t.Fatalf("decoded size = %d, want %d", len(decoded), len(jpeg))
	}
	if cover.MimeType != "image/jpeg" {
		t.Fatalf("mime = %q, want image/jpeg", cover.MimeType)
	}
	if cover.SizeBytes != len(jpeg) {
		t.Fatalf("size = %d, want %d", cover.SizeBytes, len(jpeg))
	}
	if cover.Hash == "" {
		t.Fatal("hash should not be empty")
	}
}
