//go:build manual

package sis001

import (
	"fmt"
	"strings"
	"testing"

	"file-sync-system/crawler-worker-go/internal/model"
)

// 章节边界诊断：逐段打印是否被判为边界，方便针对真实页面调规则。
// 运行：go test ./internal/adapter/sis001 -tags manual -run TestManualBoundaryDump -v
func TestManualBoundaryDump(t *testing.T) {
	cases := []struct{ file, tid string }{
		{"thread-10267664.html", "10267664"},
		{"thread-3139846.html", "3139846"},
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
		if err != nil || len(articles) == 0 {
			t.Fatalf("parse %s: %v", c.tid, err)
		}
		paras := strings.Split(articles[0].ContentText, "\n\n")
		fmt.Printf("\n===== %s 段落数=%d =====\n", c.tid, len(paras))
		shown := 0
		for i, p := range paras {
			text := strings.TrimSpace(p)
			precise := adapter.IsPreciseChapterBoundary(text)
			loose := adapter.IsChapterBoundary(text)
			if !precise && !loose {
				if shown < 6 {
					fmt.Printf("  [%03d] body   %q\n", i, truncRunes(text, 60))
					shown++
				}
				continue
			}
			fmt.Printf("  [%03d] BOUND  precise=%v loose=%v %q\n", i, precise, loose, truncRunes(text, 60))
		}
	}
}
