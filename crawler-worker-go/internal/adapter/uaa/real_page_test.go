package uaa

import (
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"file-sync-system/crawler-worker-go/internal/model"
	htmltext "file-sync-system/crawler-worker-go/internal/text"
	"file-sync-system/crawler-worker-go/internal/timeutil"
)

func TestRealPageListExtractsDetailRefs(t *testing.T) {
	adapter := New()
	rawHTML := readUAARealPage(t, "列表.html")

	refs, err := adapter.ExtractDetailRefs(rawHTML, "https://www.uaa.com/novel/list?page=1", time.Date(2026, 6, 2, 23, 0, 0, 0, timeutil.ShanghaiLocation))
	if err != nil {
		t.Fatalf("extract detail refs: %v", err)
	}
	if len(refs) < 5 {
		t.Fatalf("expected real list page refs, got %d", len(refs))
	}
	ref := findDetailRef(refs, "1251394822464475136")
	if ref == nil {
		t.Fatalf("missing expected recommendation ref in %#v", refs)
	}
	if ref.SiteCode != SiteCode || ref.SourceURL != "https://www.uaa.com/novel/intro?id=1251394822464475136" || ref.Title == "" {
		t.Fatalf("unexpected ref: %#v", ref)
	}
}

func TestRealPageDetailExtractsMetadataAndChapterRefs(t *testing.T) {
	adapter := New()
	rawHTML := readUAARealPage(t, "章节.html")
	currentURL := "https://www.uaa.com/novel/intro?id=1259314689872105472"

	ref, ok, err := adapter.DetailRefFromHTML(rawHTML, currentURL)
	if err != nil {
		t.Fatalf("detail ref from html: %v", err)
	}
	if !ok {
		t.Fatal("expected detail ref")
	}
	if ref.SourceID != "1259314689872105472" || ref.Title != "魔淫之要" || ref.Author != "鹰魔" || ref.Category != "奇幻" {
		t.Fatalf("unexpected detail ref: %#v", ref)
	}
	if ref.Intro == "" || len(ref.Tags) < 3 {
		t.Fatalf("missing intro or tags: %#v", ref)
	}

	chapterRefs, err := adapter.ExtractChapterRefs(rawHTML, currentURL)
	if err != nil {
		t.Fatalf("extract chapter refs: %v", err)
	}
	if len(chapterRefs) != 7 {
		t.Fatalf("unexpected chapter count: %d", len(chapterRefs))
	}
	if chapterRefs[0].ID != "1259314689888882688" || chapterRefs[0].URL != "https://www.uaa.com/novel/chapter?id=1259314689888882688" {
		t.Fatalf("unexpected first chapter ref: %#v", chapterRefs[0])
	}

	articles, err := adapter.ParseDetailHTML(ref, rawHTML, ParseDetailOptions{
		ParseChapter: func(chapterRef ChapterRef, chapterNo int, novelTitle, author string) (model.Chapter, error) {
			content := "章节正文样本 " + chapterRef.ID
			return model.Chapter{
				SourceID:    chapterRef.ID,
				ChapterNo:   chapterNo,
				Title:       chapterRef.Title,
				ContentText: content,
				ContentHash: htmltext.ContentHash(chapterRef.Title, author, content),
				SourceURL:   chapterRef.URL,
			}, nil
		},
	})
	if err != nil {
		t.Fatalf("parse detail html: %v", err)
	}
	if len(articles) != 1 {
		t.Fatalf("unexpected article count: %d", len(articles))
	}
	article := articles[0]
	if article.Title != "魔淫之要" || article.Author != "鹰魔" || len(article.Chapters) != 7 {
		t.Fatalf("unexpected article: %#v", article)
	}
	if article.Metadata["chapterTotal"] != 7 {
		t.Fatalf("unexpected metadata: %#v", article.Metadata)
	}
}

func TestRealPageChapterParsesContent(t *testing.T) {
	adapter := New()
	rawHTML := readUAARealPage(t, "正文内容.html")
	chapterRef := ChapterRef{
		ID:    "1259314689943408640",
		URL:   "https://www.uaa.com/novel/chapter?id=1259314689943408640",
		Title: "第1章 千鹤-自尊与灌肠",
	}

	chapter, err := adapter.ParseChapterHTML(chapterRef, rawHTML, 2, "魔淫之要", "鹰魔")
	if err != nil {
		t.Fatalf("parse chapter html: %v", err)
	}
	if chapter.SourceID != chapterRef.ID || chapter.Title == "" || chapter.SourceURL != chapterRef.URL {
		t.Fatalf("unexpected chapter: %#v", chapter)
	}
	if htmltext.WordCount(chapter.ContentText) < 1000 {
		t.Fatalf("chapter content too short: %d", htmltext.WordCount(chapter.ContentText))
	}
	if chapter.ContentHash == "" || chapter.ContentHash != htmltext.ContentHash(chapter.Title, "鹰魔", chapter.ContentText) {
		t.Fatalf("unstable content hash: %s", chapter.ContentHash)
	}
	if strings.Contains(chapter.ContentText, "会员登录") || strings.Contains(chapter.ContentText, "举报原因") {
		t.Fatalf("chapter content includes page chrome: %q", chapter.ContentText)
	}
}

func readUAARealPage(t *testing.T, name string) string {
	t.Helper()
	path := filepath.Join("..", "..", "..", "..", ".tmp", "真实页面", "uaa", name)
	data, err := os.ReadFile(path)
	if err != nil {
		// 真实页面留档不进版本库，缺失时跳过，避免在干净检出上必然失败。
		t.Skipf("real page fixture missing: %s", path)
	}
	return string(data)
}

func findDetailRef(refs []model.DetailRef, sourceID string) *model.DetailRef {
	for i := range refs {
		if refs[i].SourceID == sourceID {
			return &refs[i]
		}
	}
	return nil
}
