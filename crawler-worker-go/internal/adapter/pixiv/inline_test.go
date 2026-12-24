package pixiv

import (
	"context"
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync/atomic"
	"testing"
)

func TestInlineImageOrderCacheAndFallback(t *testing.T) {
	var downloads, pages atomic.Int32
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/ajax/novel/123":
			fmt.Fprintf(w, `{"error":false,"body":{"content":"前[uploadedimage:4][pixivimage:5-2]中[pixivimage:5][uploadedimage:4]后","textEmbeddedImages":{"4":{"urls":{"original":"http://%s/a.jpg"}}}}}`, r.Host)
		case "/ajax/illust/5/pages":
			pages.Add(1)
			fmt.Fprintf(w, `{"error":false,"body":[{"urls":{"regular":"http://%s/b.jpg"}},{"urls":{"original":"http://%s/c.jpg"}}]}`, r.Host, r.Host)
		case "/a.jpg", "/b.jpg", "/c.jpg":
			downloads.Add(1)
			if r.Header.Get("Referer") != BaseURL+"/" || r.Header.Get("Cookie") != "" {
				t.Error("图片请求应带 Referer，不能透传会话")
			}
			if r.URL.Path == "/c.jpg" {
				w.WriteHeader(http.StatusForbidden)
				return
			}
			w.Header().Set("Content-Type", "image/jpeg")
			w.Write([]byte{0xff, 0xd8, 0xff, 0xe0, 0, 16, 'J', 'F', 'I', 'F', 0, 1, 0xff, 0xd9})
		default:
			http.NotFound(w, r)
		}
	}))
	defer server.Close()
	overrideBaseURL(t, server.URL)
	raw, chapter, err := RestoreImages(context.Background(), "123", map[string]any{"_http_cookie": "PHPSESSID=test"})
	if err != nil || !strings.Contains(raw, "[uploadedimage:4]") || len(chapter.Images) != 4 ||
		downloads.Load() != 3 || pages.Load() != 1 || chapter.ContentText != "前\n[插图]\n\n[插图]\n中\n[插图]\n\n[插图]\n后" {
		t.Fatalf("chapter=%+v err=%v downloads=%d pages=%d", chapter, err, downloads.Load(), pages.Load())
	}
	for i, name := range []string{"a", "c", "b", "a"} {
		img := chapter.Images[i]
		if img.Order != i+1 || img.SourceURL != server.URL+"/"+name+".jpg" || (img.Base64 == "") != (name == "c") {
			t.Fatalf("unexpected image: %+v", img)
		}
	}
}

func TestUnresolvedInlineImagePreservesOriginalChapter(t *testing.T) {
	raw := "前[uploadedimage:8]后"
	got, images := inlineImages(context.Background(), &httpSession{}, novelDetail{Content: raw})
	if got != raw || len(images) != 0 {
		t.Fatalf("got %q %+v", got, images)
	}
}
