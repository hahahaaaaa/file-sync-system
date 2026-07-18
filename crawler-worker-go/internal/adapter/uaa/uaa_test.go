package uaa

import (
	"context"
	"errors"
	"testing"
	"time"

	"file-sync-system/crawler-worker-go/internal/model"
	"file-sync-system/crawler-worker-go/internal/timeutil"
	"file-sync-system/crawler-worker-go/internal/verification"
)

func TestBuildListURLsFetchAllUsesFirstPageOnly(t *testing.T) {
	adapter := New()
	urls, err := adapter.BuildListURLs(map[string]any{
		"taskType": "crawl_list",
		"scope": map[string]any{
			"startUrl": "https://www.uaa.com/novel/list?sort=2",
			"maxPages": 0,
			"filters":  map[string]any{},
		},
		"options": map[string]any{"fetchAllListPages": true},
	})
	if err != nil {
		t.Fatalf("build list urls: %v", err)
	}
	if len(urls) != 1 || urls[0] != "https://www.uaa.com/novel/list?sort=2&page=1" {
		t.Fatalf("unexpected urls: %#v", urls)
	}
}

func TestBuildListURLsFixedMaxPagesExpandsPages(t *testing.T) {
	adapter := New()
	urls, err := adapter.BuildListURLs(map[string]any{
		"taskType": "crawl_list",
		"scope": map[string]any{
			"startUrl": "https://www.uaa.com/novel/list",
			"maxPages": 3,
			"filters":  map[string]any{"tag": "都市"},
		},
		"options": map[string]any{},
	})
	if err != nil {
		t.Fatalf("build list urls: %v", err)
	}
	if len(urls) != 3 {
		t.Fatalf("unexpected url count: %d", len(urls))
	}
	if urls[2] != "https://www.uaa.com/novel/list?tag=%E9%83%BD%E5%B8%82&page=3" {
		t.Fatalf("unexpected last url: %s", urls[2])
	}
}

func TestNextListPageURLUsesNextButtonAndPreservesFilters(t *testing.T) {
	adapter := New()
	html := `
		<div class="arrow_box">
		  <a title="下一页" href="/novel/list?tag=x&sort=2&page=2">下一页</a>
		  <a class="item" href="/novel/list?tag=x&sort=2&page=573">573</a>
		</div>
	`
	nextURL, err := adapter.NextListPageURL(html, "https://www.uaa.com/novel/list?tag=x&sort=2&page=1")
	if err != nil {
		t.Fatalf("next list page: %v", err)
	}
	maxPage, err := adapter.MaxListPageNo(html)
	if err != nil {
		t.Fatalf("max list page: %v", err)
	}
	if nextURL != "https://www.uaa.com/novel/list?tag=x&sort=2&page=2" {
		t.Fatalf("unexpected next url: %s", nextURL)
	}
	if maxPage != 573 {
		t.Fatalf("unexpected max page: %d", maxPage)
	}
}

func TestExtractDetailRefsReadsUpdateStateAndRelativeTime(t *testing.T) {
	adapter := New()
	base := time.Date(2026, 5, 7, 16, 0, 0, 0, timeutil.ShanghaiLocation)
	html := `
		<li class="novel_li_2">
		  <div class="novel_item_2">
		    <div class="cover_box_2">
		      <div class="state">连载中</div>
		      <a href="/novel/intro?id=1240995806325116928">封面</a>
		    </div>
		    <div class="brief_box_2">
		      <div class="title"><a href="/novel/intro?id=1240995806325116928">小说标题</a></div>
		      <div class="info_box">作者：<a href="/novel/list?author=a">作者A</a></div>
		      <div class="info_box">题材：<a href="/novel/list?category=c">都市</a></div>
		      <div class="info_box">标签：<a href="/novel/list?tag=t">标签A</a></div>
		      <div class="update_state_box">最新： <span class="update_desc">第62章</span>（21分钟前）</div>
		    </div>
		  </div>
		</li>
	`
	refs, err := adapter.ExtractDetailRefs(html, "https://www.uaa.com/novel/list?page=1", base)
	if err != nil {
		t.Fatalf("extract detail refs: %v", err)
	}
	if len(refs) != 1 {
		t.Fatalf("unexpected ref count: %d", len(refs))
	}
	ref := refs[0]
	if ref.SourceID != "1240995806325116928" || ref.Title != "小说标题" || ref.Author != "作者A" || ref.Category != "都市" || ref.Status != "连载中" {
		t.Fatalf("unexpected ref: %#v", ref)
	}
	if len(ref.Tags) != 1 || ref.Tags[0] != "标签A" {
		t.Fatalf("unexpected tags: %#v", ref.Tags)
	}
	if ref.SourceLatestChapterTitle != "第62章" || ref.SourceUpdatedText != "21分钟前" {
		t.Fatalf("unexpected update fields: %#v", ref)
	}
	if ref.SourceUpdatedAt != "2026-05-07T15:39+08:00" {
		t.Fatalf("unexpected updated at: %s", ref.SourceUpdatedAt)
	}
}

func TestShouldRefreshExistingLatestChapterWhenIncrementalEnabled(t *testing.T) {
	adapter := New()
	ref := model.DetailRef{
		SourceUpdatedAt:          "2026-05-07T15:39+08:00",
		SourceLatestChapterTitle: "第62章",
	}
	request := map[string]any{
		"taskType": "crawl_list",
		"options":  map[string]any{"skipUnchangedByListUpdatedAt": true},
	}
	if !adapter.ShouldRefreshExistingChapter(request, ref, ChapterRef{ID: "chapter-62", Title: "第62章"}) {
		t.Fatal("expected latest chapter refresh")
	}
	if adapter.ShouldRefreshExistingChapter(request, ref, ChapterRef{ID: "chapter-61", Title: "第61章"}) {
		t.Fatal("unexpected older chapter refresh")
	}
}

func TestExtractChapterRefsPrefersRealChapterTitle(t *testing.T) {
	adapter := New()
	refs, err := adapter.ExtractChapterRefs(`
		<a href="/novel/chapter?id=chapter-1">开始阅读</a>
		<a href="/novel/chapter?id=chapter-1">第一章</a>
		<a href="/novel/chapter?id=chapter-2">第二章</a>
	`, "https://www.uaa.com/novel/intro?id=novel-1")
	if err != nil {
		t.Fatalf("extract chapter refs: %v", err)
	}
	if len(refs) != 2 {
		t.Fatalf("unexpected chapter count: %d", len(refs))
	}
	if refs[0].Title != "第一章" || refs[1].URL != "https://www.uaa.com/novel/chapter?id=chapter-2" {
		t.Fatalf("unexpected refs: %#v", refs)
	}
}

func TestParseDetailReturnsParentArticleWithChaptersWithoutIncrementalHook(t *testing.T) {
	adapter := New()
	ref := model.DetailRef{SiteCode: SiteCode, SourceID: "novel-1", SourceURL: "https://www.uaa.com/novel/intro?id=novel-1", Title: "小说标题"}
	articles, err := adapter.ParseDetailHTML(ref, detailHTMLWithoutCover(), ParseDetailOptions{
		ParseChapter: func(chapterRef ChapterRef, chapterNo int, novelTitle, author string) (model.Chapter, error) {
			return model.Chapter{
				SourceID:    chapterRef.ID,
				ChapterNo:   chapterNo,
				Title:       chapterRef.Title,
				ContentText: chapterRef.Title + " 正文",
				ContentHTML: "<p>" + chapterRef.Title + " 正文</p>",
				SourceURL:   chapterRef.URL,
			}, nil
		},
	})
	if err != nil {
		t.Fatalf("parse detail: %v", err)
	}
	if len(articles) != 1 {
		t.Fatalf("unexpected article count: %d", len(articles))
	}
	article := articles[0]
	if article.SourceID != "novel-1" || article.Title != "小说标题" {
		t.Fatalf("unexpected article: %#v", article)
	}
	if len(article.Chapters) != 2 || article.Chapters[0].Title != "第一章" || article.Chapters[1].Title != "第二章" {
		t.Fatalf("unexpected chapters: %#v", article.Chapters)
	}
}

func TestWaitBeforeChapterReadSupportsZeroDelay(t *testing.T) {
	start := time.Now()
	err := waitBeforeChapterRead(context.Background(), map[string]any{
		"_uaa_content_read_delay":        0 * time.Second,
		"_uaa_content_read_delay_jitter": 0 * time.Second,
	})
	if err != nil {
		t.Fatalf("wait before chapter read: %v", err)
	}
	if elapsed := time.Since(start); elapsed > 100*time.Millisecond {
		t.Fatalf("zero delay waited too long: %s", elapsed)
	}
}

func TestWaitBeforeChapterReadStopsWhenContextCancelled(t *testing.T) {
	ctx, cancel := context.WithCancel(context.Background())
	cancel()
	err := waitBeforeChapterRead(ctx, map[string]any{
		"_uaa_content_read_delay":        time.Minute,
		"_uaa_content_read_delay_jitter": 0 * time.Second,
	})
	if !errors.Is(err, context.Canceled) {
		t.Fatalf("expected context canceled, got %v", err)
	}
}

func TestCheckCancelledUsesRequestCallback(t *testing.T) {
	err := checkCancelled(context.Background(), map[string]any{
		"_cancel_check": func(context.Context) error {
			return context.Canceled
		},
	})
	if !errors.Is(err, context.Canceled) {
		t.Fatalf("expected context canceled, got %v", err)
	}
}

func TestParseDetailRejectsVerificationHTML(t *testing.T) {
	adapter := New()
	ref := model.DetailRef{SiteCode: SiteCode, SourceID: "novel-1", SourceURL: "https://www.uaa.com/novel/intro?id=novel-1", Title: "小说标题"}
	_, err := adapter.ParseDetailHTML(ref, `
		<html><body>
		  <h1>Just a moment...</h1>
		  <script src="/cdn-cgi/challenge-platform/h/b/orchestrate/jsch/v1"></script>
		</body></html>
	`, ParseDetailOptions{})
	if !verification.IsRequiredError(err) {
		t.Fatalf("expected verification error, got %v", err)
	}
}

func TestParseDetailSavesChaptersUnderParentArticleWithIncrementalHook(t *testing.T) {
	adapter := New()
	ref := model.DetailRef{SiteCode: SiteCode, SourceID: "novel-1", SourceURL: "https://www.uaa.com/novel/intro?id=novel-1", Title: "小说标题"}
	saveCalls := make([]model.Chapter, 0)
	articles, err := adapter.ParseDetailHTML(ref, detailHTMLWithoutCover(), ParseDetailOptions{
		SaveChapter: func(article model.Article, chapter model.Chapter) error {
			if article.SourceID != "novel-1" || article.Title != "小说标题" {
				t.Fatalf("unexpected parent article: %#v", article)
			}
			saveCalls = append(saveCalls, chapter)
			return nil
		},
		ParseChapter: func(chapterRef ChapterRef, chapterNo int, novelTitle, author string) (model.Chapter, error) {
			return model.Chapter{SourceID: chapterRef.ID, ChapterNo: chapterNo, Title: chapterRef.Title, ContentText: chapterRef.Title + " 正文", SourceURL: chapterRef.URL}, nil
		},
	})
	if err != nil {
		t.Fatalf("parse detail: %v", err)
	}
	if len(saveCalls) != 2 || saveCalls[0].Title != "第一章" || saveCalls[1].Title != "第二章" {
		t.Fatalf("unexpected save calls: %#v", saveCalls)
	}
	if len(articles) != 1 || len(articles[0].Chapters) != 0 {
		t.Fatalf("unexpected articles: %#v", articles)
	}
	if articles[0].Metadata["chaptersSavedIncrementally"] != true {
		t.Fatalf("missing incremental metadata: %#v", articles[0].Metadata)
	}
}

func TestParseDetailSkipsExistingChaptersAndSavesOnlyNewChapters(t *testing.T) {
	adapter := New()
	ref := model.DetailRef{SiteCode: SiteCode, SourceID: "novel-1", SourceURL: "https://www.uaa.com/novel/intro?id=novel-1", Title: "小说标题"}
	parsedIDs := make([]string, 0)
	saveCalls := make([]model.Chapter, 0)
	articles, err := adapter.ParseDetailHTML(ref, detailHTMLWithoutCover(), ParseDetailOptions{
		ArticleSummary: func(siteCode, sourceID string) (ArticleSummary, error) {
			return ArticleSummary{
				Exists:      true,
				SourceID:    "novel-1",
				WordCount:   100,
				ContentHash: "old-hash",
				Chapters:    []ExistingChapter{{SourceID: "chapter-1", Title: "第一章"}},
			}, nil
		},
		SaveChapter: func(article model.Article, chapter model.Chapter) error {
			saveCalls = append(saveCalls, chapter)
			return nil
		},
		ParseChapter: func(chapterRef ChapterRef, chapterNo int, novelTitle, author string) (model.Chapter, error) {
			parsedIDs = append(parsedIDs, chapterRef.ID)
			return model.Chapter{SourceID: chapterRef.ID, ChapterNo: chapterNo, Title: chapterRef.Title, ContentText: chapterRef.Title + " 正文", SourceURL: chapterRef.URL}, nil
		},
	})
	if err != nil {
		t.Fatalf("parse detail: %v", err)
	}
	if len(parsedIDs) != 1 || parsedIDs[0] != "chapter-2" {
		t.Fatalf("unexpected parsed ids: %#v", parsedIDs)
	}
	if len(saveCalls) != 1 || saveCalls[0].SourceID != "chapter-2" {
		t.Fatalf("unexpected save calls: %#v", saveCalls)
	}
	if len(articles) != 1 || articles[0].WordCount != 105 || len(articles[0].Chapters) != 0 {
		t.Fatalf("unexpected articles: %#v", articles)
	}
}

func TestParseDetailUpdatesMissingCoverWhenAllChaptersExist(t *testing.T) {
	adapter := New()
	ref := model.DetailRef{SiteCode: SiteCode, SourceID: "novel-1", SourceURL: "https://www.uaa.com/novel/intro?id=novel-1", Title: "小说标题"}
	articles, err := adapter.ParseDetailHTML(ref, `
		<html><body>
		  <h1>小说标题</h1>
		  <div class="cover_box"><img src="/covers/novel-1.jpg" /></div>
		  <a href="/novel/chapter?id=chapter-1">第一章</a>
		  <a href="/novel/chapter?id=chapter-2">第二章</a>
		</body></html>
	`, ParseDetailOptions{
		ArticleSummary: func(siteCode, sourceID string) (ArticleSummary, error) {
			return ArticleSummary{
				Exists:         true,
				SourceID:       "novel-1",
				WordCount:      100,
				ContentHash:    "old-hash",
				HasCoverBase64: false,
				Chapters: []ExistingChapter{
					{SourceID: "chapter-1", Title: "第一章"},
					{SourceID: "chapter-2", Title: "第二章"},
				},
			}, nil
		},
		SaveChapter: func(article model.Article, chapter model.Chapter) error {
			t.Fatal("no new chapter should be saved")
			return nil
		},
		DownloadCover: func(coverURL string) (CoverData, error) {
			if coverURL != "https://www.uaa.com/covers/novel-1.jpg" {
				t.Fatalf("unexpected cover url: %s", coverURL)
			}
			return CoverData{Base64: "ZmFrZQ==", MimeType: "image/jpeg", SizeBytes: 4, Hash: "cover-hash"}, nil
		},
		ParseChapter: func(chapterRef ChapterRef, chapterNo int, novelTitle, author string) (model.Chapter, error) {
			t.Fatal("existing chapters should not be reparsed")
			return model.Chapter{}, nil
		},
	})
	if err != nil {
		t.Fatalf("parse detail: %v", err)
	}
	if len(articles) != 1 {
		t.Fatalf("unexpected article count: %d", len(articles))
	}
	if articles[0].CoverBase64 != "ZmFrZQ==" || articles[0].CoverURL != "https://www.uaa.com/covers/novel-1.jpg" || articles[0].WordCount != 100 {
		t.Fatalf("unexpected article: %#v", articles[0])
	}
}

func detailHTMLWithoutCover() string {
	return `
		<html>
		  <body>
		    <h1>小说标题</h1>
		    <a href="/novel/list?author=a">作者A</a>
		    <a href="/novel/chapter?id=chapter-1">第一章</a>
		    <a href="/novel/chapter?id=chapter-2">第二章</a>
		  </body>
		</html>
	`
}
