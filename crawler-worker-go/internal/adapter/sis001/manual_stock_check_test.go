//go:build manual

package sis001

import (
	"fmt"
	"testing"

	"file-sync-system/crawler-worker-go/internal/model"
)

// 存量清理样本自检：把计划 §2.6/§2.7 里点名的帖子跑一遍解析链路。
// 运行：go test ./internal/adapter/sis001 -tags manual -run TestManualStockSamples -v
func TestManualStockSamples(t *testing.T) {
	cases := []struct{ file, tid string }{
		{"thread-10910939-1-1.html", "10910939"},
		{"thread-10267664.html", "10267664"},
		{"thread-3139846.html", "3139846"},
		{"thread-2553338.html", "2553338"},
	}
	for _, c := range cases {
		adapter := New()
		raw := readManual(t, c.file)
		ref := model.DetailRef{
			SiteCode: SiteCode, SourceID: c.tid,
			SourceURL: "https://sis001.com/forum/thread-" + c.tid + "-1-1.html",
			ForumID:   "334", ForumName: "长篇收藏区",
		}
		articles, err := adapter.ParseSingleDetailHTML(ref, raw, []string{ref.SourceURL})
		if err != nil {
			t.Fatalf("parse %s: %v", c.tid, err)
		}
		if len(articles) == 0 {
			t.Fatalf("%s: no article", c.tid)
		}
		a := articles[0]
		fmt.Printf("\n== %s title=%q author=%q words=%d chapters=%d\n", c.tid, a.Title, a.Author, a.WordCount, len(a.Chapters))
		for i, ch := range a.Chapters {
			if i >= 12 {
				fmt.Printf("  ... 共 %d 章\n", len(a.Chapters))
				break
			}
			fmt.Printf("  ch%d no=%d title=%q chars=%d\n", i+1, ch.ChapterNo, ch.Title, len([]rune(ch.ContentText)))
		}
	}
}
