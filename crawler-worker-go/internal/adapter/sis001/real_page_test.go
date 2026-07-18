package sis001

import (
	"os"
	"path/filepath"
	"strings"
	"testing"

	"file-sync-system/crawler-worker-go/internal/model"
)

func TestRealPageRecommendedForumListExtractsRefs(t *testing.T) {
	adapter := New()
	rawHTML := readSIS001RealPage(t, "322-列表-1.html")

	refs, err := adapter.ExtractDetailRefs(rawHTML, "https://sis001.com/forum/forum-322-1.html", map[string]any{"scope": map[string]any{"filters": map[string]any{}}})
	if err != nil {
		t.Fatalf("extract detail refs: %v", err)
	}
	if len(refs) < 10 {
		t.Fatalf("expected recommended topic refs, got %d", len(refs))
	}
	ref := findSIS001DetailRef(refs, "12476886")
	if ref == nil {
		t.Fatalf("missing expected recommended ref in %#v", refs)
	}
	if ref.SiteCode != SiteCode || ref.ForumID != "322" || ref.ForumName != "文学作者区" || ref.Title == "" {
		t.Fatalf("unexpected ref: %#v", ref)
	}
	if ref.SourceURL != "https://sis001.com/forum/thread-12476886-1-1.html" || ref.SourceUpdatedText == "" || ref.SourceUpdatedAt == "" {
		t.Fatalf("unexpected source fields: %#v", ref)
	}
}

func TestRealPageNormalForumListExtractsRefs(t *testing.T) {
	adapter := New()
	rawHTML := readSIS001RealPage(t, "322-列表-2.htm")

	refs, err := adapter.ExtractDetailRefs(rawHTML, "https://sis001.com/forum/forum-322-2.html", map[string]any{"scope": map[string]any{"filters": map[string]any{}}})
	if err != nil {
		t.Fatalf("extract detail refs: %v", err)
	}
	if len(refs) < 30 {
		t.Fatalf("expected normal topic refs, got %d", len(refs))
	}
	ref := findSIS001DetailRef(refs, "12477229")
	if ref == nil {
		t.Fatalf("missing expected normal ref in %#v", refs)
	}
	if ref.SourceURL != "https://sis001.com/forum/thread-12477229-1-1.html" || ref.Title == "" || ref.SourceUpdatedText != "2026-6-2 22:25" {
		t.Fatalf("unexpected normal ref: %#v", ref)
	}
	if ref.SourceUpdatedAt != "2026-06-02T22:25+08:00" || ref.SourceUpdatedKind != "lastpost" {
		t.Fatalf("unexpected update fields: %#v", ref)
	}

	nextURL, err := adapter.NextForumPageURL(rawHTML, "https://sis001.com/forum/forum-322-2.html")
	if err != nil {
		t.Fatalf("next forum page: %v", err)
	}
	if nextURL != "https://sis001.com/forum/forum-322-3.html" {
		t.Fatalf("unexpected next forum url: %s", nextURL)
	}
}

func TestRealPageSingleThreadParsesContent(t *testing.T) {
	adapter := New()
	rawHTML := readSIS001RealPage(t, "文章内容.htm")
	ref := model.DetailRef{
		SiteCode:  SiteCode,
		SourceID:  "12473729",
		SourceURL: "https://sis001.com/forum/thread-12473729-1-1.html",
		ForumID:   "322",
		ForumName: "文学作者区",
	}

	articles, err := adapter.ParseSingleDetailHTML(ref, rawHTML, []string{ref.SourceURL})
	if err != nil {
		t.Fatalf("parse single detail html: %v", err)
	}
	if len(articles) != 1 {
		t.Fatalf("unexpected article count: %d", len(articles))
	}
	article := articles[0]
	if article.SourceID != ref.SourceID || article.SiteCode != SiteCode || article.Title == "" || article.Author == "" {
		t.Fatalf("unexpected article identity: %#v", article)
	}
	if article.ForumID != "322" || article.Category != "文学作者区" || article.Metadata["sourcePageCount"] != 1 {
		t.Fatalf("unexpected article metadata: %#v", article)
	}
	if article.WordCount < 1000 || article.ContentHash == "" {
		t.Fatalf("unexpected article content summary: wordCount=%d hash=%q", article.WordCount, article.ContentHash)
	}
	for _, forbidden := range []string{"版主提醒", "本帖最近评分记录", "作者的其他主题"} {
		if strings.Contains(article.ContentText, forbidden) {
			t.Fatalf("article content includes forum noise %q", forbidden)
		}
	}
	if len(article.Chapters) > 0 {
		for _, chapter := range article.Chapters {
			if chapter.SourceID == "" || chapter.ContentHash == "" || chapter.ContentText == "" {
				t.Fatalf("unexpected chapter: %#v", chapter)
			}
		}
	}
}

func readSIS001RealPage(t *testing.T, name string) string {
	t.Helper()
	path := filepath.Join("..", "..", "..", "..", "md", "真实页面", "sis001", name)
	data, err := os.ReadFile(path)
	if err != nil {
		t.Fatalf("read real page %s: %v", path, err)
	}
	return string(data)
}

func findSIS001DetailRef(refs []model.DetailRef, sourceID string) *model.DetailRef {
	for i := range refs {
		if refs[i].SourceID == sourceID {
			return &refs[i]
		}
	}
	return nil
}
