//go:build manual

package sis001

import (
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"testing"
	"time"

	"file-sync-system/crawler-worker-go/internal/model"
)

// TestManualAPIWithoutBrowser 验证不经过浏览器、只带 Cookie 的直连 HTTP 能否抓取 SIS001。
// 运行示例：
//
//	SIS_COOKIE="cf_clearance=...; cdb2_sid=..." \
//	SIS_PROXY="http://proxy.example.com:10808" \
//	SIS_UA="Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/146.0.0.0 Safari/537.36" \
//	go test -tags manual -run TestManualAPIWithoutBrowser -v ./internal/adapter/sis001
func TestManualAPIWithoutBrowser(t *testing.T) {
	cookie := os.Getenv("SIS_COOKIE")
	if cookie == "" {
		t.Skip("SIS_COOKIE not set")
	}
	userAgent := os.Getenv("SIS_UA")
	if userAgent == "" {
		userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/146.0.0.0 Safari/537.36"
	}
	transport := &http.Transport{}
	if proxy := os.Getenv("SIS_PROXY"); proxy != "" {
		parsed, err := url.Parse(proxy)
		if err != nil {
			t.Fatalf("parse proxy: %v", err)
		}
		transport.Proxy = http.ProxyURL(parsed)
	}
	client := &http.Client{Timeout: 45 * time.Second, Transport: transport}
	fetch := func(rawURL string) (int, string) {
		req, err := http.NewRequest(http.MethodGet, rawURL, nil)
		if err != nil {
			t.Fatalf("new request: %v", err)
		}
		req.Header.Set("User-Agent", userAgent)
		req.Header.Set("Cookie", cookie)
		req.Header.Set("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
		req.Header.Set("Accept-Language", "zh-CN,zh;q=0.9")
		resp, err := client.Do(req)
		if err != nil {
			t.Fatalf("request %s: %v", rawURL, err)
		}
		defer resp.Body.Close()
		body, err := io.ReadAll(resp.Body)
		if err != nil {
			t.Fatalf("read %s: %v", rawURL, err)
		}
		return resp.StatusCode, string(body)
	}

	code, listHTML := fetch("https://sis001.com/forum/forum-322-1.html")
	fmt.Printf("LIST status=%d bytes=%d\n", code, len(listHTML))
	if code != http.StatusOK {
		t.Fatalf("list page not accessible: status=%d", code)
	}
	adapter := New()
	refs, err := adapter.ExtractDetailRefs(listHTML, "https://sis001.com/forum/forum-322-1.html",
		map[string]any{"scope": map[string]any{"filters": map[string]any{}}})
	if err != nil {
		t.Fatalf("extract refs: %v", err)
	}
	fmt.Printf("LIST refs=%d\n", len(refs))
	if len(refs) == 0 {
		t.Fatalf("no refs parsed from direct HTTP list page")
	}
	for i, ref := range refs {
		if i >= 3 {
			break
		}
		fmt.Printf("  tid=%s author=%q updated=%q title=%q\n", ref.SourceID, ref.Author, ref.SourceUpdatedText, ref.Title)
	}

	for _, fid := range []string{"383", "334"} {
		boardURL := fmt.Sprintf("https://sis001.com/forum/forum-%s-1.html", fid)
		boardCode, boardHTML := fetch(boardURL)
		boardRefs, err := adapter.ExtractDetailRefs(boardHTML, boardURL,
			map[string]any{"scope": map[string]any{"filters": map[string]any{}}})
		if err != nil {
			t.Fatalf("extract board %s: %v", fid, err)
		}
		fmt.Printf("BOARD %s status=%d refs=%d\n", fid, boardCode, len(boardRefs))
	}

	code, threadHTML := fetch("https://sis001.com/forum/thread-12573216-1-1.html")
	fmt.Printf("THREAD status=%d bytes=%d\n", code, len(threadHTML))
	if code != http.StatusOK {
		t.Fatalf("thread page not accessible: status=%d", code)
	}
	ref := model.DetailRef{
		SiteCode: SiteCode, SourceID: "12573216",
		SourceURL: "https://sis001.com/forum/thread-12573216-1-1.html",
		ForumID:   "322", ForumName: "文学作者区",
	}
	articles, err := adapter.ParseSingleDetailHTML(ref, threadHTML, []string{ref.SourceURL})
	if err != nil {
		t.Fatalf("parse detail: %v", err)
	}
	if len(articles) != 1 {
		t.Fatalf("unexpected article count: %d", len(articles))
	}
	article := articles[0]
	fmt.Printf("THREAD title=%q author=%q words=%d chapters=%d\n", article.Title, article.Author, article.WordCount, len(article.Chapters))
	if article.WordCount < 1000 || len(article.Chapters) != 1 {
		t.Fatalf("unexpected parse result: words=%d chapters=%d", article.WordCount, len(article.Chapters))
	}
}
