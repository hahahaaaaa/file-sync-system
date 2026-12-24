package uaa

import (
	"context"
	"errors"
	"fmt"
	"net/http"
	"net/http/httptest"
	"net/url"
	"strings"
	"testing"
	"time"

	"github.com/playwright-community/playwright-go"

	"file-sync-system/crawler-worker-go/internal/model"
	htmltext "file-sync-system/crawler-worker-go/internal/text"
	"file-sync-system/crawler-worker-go/internal/timeutil"
	"file-sync-system/crawler-worker-go/internal/verification"
)

func TestBuildListURLsFetchAllStartsAtFirstPage(t *testing.T) {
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
	if len(urls) != 1 || urls[0] != "https://www.uaa.com/novel/load?orderType=2&size=20&page=1" {
		t.Fatalf("unexpected urls: %#v", urls)
	}
}

func TestParseListTotalPage(t *testing.T) {
	adapter := New()
	body := []byte(`{"result":"success","code":0,"model":{"currentPage":1,"totalCount":33632,"totalPage":1682,"pageSize":20}}`)
	total, err := adapter.ParseListTotalPage(body)
	if err != nil {
		t.Fatalf("parse total page: %v", err)
	}
	if total != 1682 {
		t.Fatalf("unexpected total page: %d", total)
	}
}

func TestListPageURLsExpandsEveryPage(t *testing.T) {
	base, err := url.Parse("https://www.uaa.com/novel/load?tag=x&size=20&orderType=1")
	if err != nil {
		t.Fatal(err)
	}
	urls := listPageURLs(base, 1, 3)
	if len(urls) != 3 {
		t.Fatalf("unexpected url count: %d", len(urls))
	}
	if urls[0] != "https://www.uaa.com/novel/load?tag=x&size=20&orderType=1&page=1" {
		t.Fatalf("unexpected first url: %s", urls[0])
	}
	if urls[2] != "https://www.uaa.com/novel/load?tag=x&size=20&orderType=1&page=3" {
		t.Fatalf("unexpected last url: %s", urls[2])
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
	if urls[2] != "https://www.uaa.com/novel/load?tag=%E9%83%BD%E5%B8%82&size=20&orderType=1&page=3" {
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

func TestExtractDetailRefsParsesCnlcardList(t *testing.T) {
	adapter := New()
	base := time.Date(2026, 10, 19, 10, 0, 0, 0, timeutil.ShanghaiLocation)
	html := `
		<a class="cn-lcard" href="/novel/intro?id=1309304703380754432" data-title="新书标题" data-tags="标签A|标签B">
		  <div class="cn-lcard__cv">
		    <img src="https://cdn.example.com/cover.webp" alt="封面">
		    <span class="cn-st cn-st--done">已完结</span>
		  </div>
		  <div class="cn-lcard__in">
		    <h3 class="cn-lcard__t" title="新书标题">新书标题</h3>
		    <div class="cn-lcard__byname">作者甲 著</div>
		    <span class="cn-lcard__catlink">都市</span>
		    <p class="cn-lcard__d">这是一段简介。</p>
		    <div class="cn-lcard__foot">最新：<b class="cn-lcard__ch">第9章</b><span class="cn-lcard__ft">（2小时前）</span></div>
		    <div class="cn-lcard__tags"><span>标签A</span><span>标签B</span></div>
		  </div>
		</a>
	`
	refs, err := adapter.ExtractDetailRefs(html, "https://www.uaa.com/novel/list?page=1", base)
	if err != nil {
		t.Fatalf("extract detail refs: %v", err)
	}
	if len(refs) != 1 {
		t.Fatalf("unexpected ref count: %d", len(refs))
	}
	ref := refs[0]
	if ref.SourceID != "1309304703380754432" || ref.Title != "新书标题" || ref.Author != "作者甲" || ref.Category != "都市" || ref.Status != "已完结" {
		t.Fatalf("unexpected ref: %#v", ref)
	}
	if ref.Intro != "这是一段简介。" || ref.SourceURL != "https://www.uaa.com/novel/intro?id=1309304703380754432" {
		t.Fatalf("unexpected intro/source url: %#v", ref)
	}
	if len(ref.Tags) != 2 || ref.Tags[0] != "标签A" || ref.Tags[1] != "标签B" {
		t.Fatalf("unexpected tags: %#v", ref.Tags)
	}
	if ref.SourceLatestChapterTitle != "第9章" || ref.SourceUpdatedText != "2小时前" || ref.SourceUpdatedAt != "2026-10-19T08:00+08:00" {
		t.Fatalf("unexpected update fields: %#v", ref)
	}
}

func TestParseDetailUsesMobileSelectorsAndToc(t *testing.T) {
	adapter := New()
	ref := model.DetailRef{SiteCode: SiteCode, SourceID: "novel-1", SourceURL: "https://www.uaa.com/novel/intro?id=novel-1"}
	parsedRefs := make([]ChapterRef, 0)
	articles, err := adapter.ParseDetailHTML(ref, `
		<html><body>
		  <h1 class="nd-t1">移动端书名</h1>
		  <a class="nd-author__lk" href="/novel/list?author=a">作者乙</a>
		  <div class="nd-meta"><a class="nd-meta__lk" href="/novel/list?category=c">奇幻</a></div>
		  <div class="nd-synopsis">移动端简介。</div>
		  <div class="nd-cover"><img src="/covers/novel-1.webp"></div>
		  <div class="nd-tagline"><a class="nd-pill" href="/novel/list?tag=t1">#标签一<em>3</em></a></div>
		  <span class="nd-tag nd-tag--done">已完结</span>
		  <div id="ndcBody">
		    <a class="ndc-row" href="/novel/chapter?id=chapter-1" title="第1章">第1章 1234字·游客</a>
		  </div>
		</body></html>
	`, ParseDetailOptions{
		ParseChapter: func(chapterRef ChapterRef, chapterNo int, novelTitle, author string) (model.Chapter, error) {
			parsedRefs = append(parsedRefs, chapterRef)
			return model.Chapter{SourceID: chapterRef.ID, ChapterNo: chapterNo, Title: chapterRef.Title, ContentText: "正文", SourceURL: chapterRef.URL}, nil
		},
	})
	if err != nil {
		t.Fatalf("parse detail: %v", err)
	}
	if len(articles) != 1 {
		t.Fatalf("unexpected article count: %d", len(articles))
	}
	article := articles[0]
	if article.Title != "移动端书名" || article.Author != "作者乙" || article.Category != "奇幻" || article.Intro != "移动端简介。" {
		t.Fatalf("unexpected article metadata: %#v", article)
	}
	if article.Status != "已完结" || article.CoverURL != "https://www.uaa.com/covers/novel-1.webp" {
		t.Fatalf("unexpected status/cover: %#v", article)
	}
	if len(article.Tags) != 1 || article.Tags[0] != "标签一" {
		t.Fatalf("unexpected tags: %#v", article.Tags)
	}
	if len(parsedRefs) != 1 || parsedRefs[0].Title != "第1章" || parsedRefs[0].ID != "chapter-1" {
		t.Fatalf("unexpected chapter refs: %#v", parsedRefs)
	}
}

func TestParseChapterUsesReaderBodyParagraphsAndFiltersJunk(t *testing.T) {
	adapter := New()
	chapterRef := ChapterRef{ID: "chapter-2", URL: "https://www.uaa.com/novel/chapter?id=chapter-2", Title: "第2章"}
	chapter, err := adapter.ParseChapterHTML(chapterRef, `
		<html><body>
		  <h1 class="reader-chap">第2章 标题</h1>
		  <div class="reader-body">
		    <p>第一段正文。</p>
		    <p>以下正文内容已隐藏，立即登录后查看。</p>
		    <p>第二段正文。</p>
		  </div>
		</body></html>
	`, 2, "书名", "作者")
	if err != nil {
		t.Fatalf("parse chapter: %v", err)
	}
	if chapter.Title != "第2章 标题" {
		t.Fatalf("unexpected chapter title: %s", chapter.Title)
	}
	if chapter.ContentText != "第一段正文。\n第二段正文。" {
		t.Fatalf("unexpected content text: %q", chapter.ContentText)
	}
	if strings.Contains(chapter.ContentHTML, "以下正文内容已隐藏") || !strings.Contains(chapter.ContentHTML, "第一段正文。") {
		t.Fatalf("unexpected content html: %q", chapter.ContentHTML)
	}
	if chapter.ContentHash != htmltext.ContentHash("第2章 标题", "作者", chapter.ContentText) {
		t.Fatalf("unstable content hash: %s", chapter.ContentHash)
	}
}

func TestExtractChapterRefsUsesNdcBodyTitleAttribute(t *testing.T) {
	adapter := New()
	refs, err := adapter.ExtractChapterRefs(`
		<div id="ndcBody">
		  <a class="ndc-row" href="/novel/chapter?id=chapter-1" title="第1章">第1章
		    <span>9448字 · 33%肉 · 游客 · NEW</span>
		  </a>
		</div>
	`, "https://www.uaa.com/novel/intro?id=novel-1")
	if err != nil {
		t.Fatalf("extract chapter refs: %v", err)
	}
	if len(refs) != 1 || refs[0].Title != "第1章" {
		t.Fatalf("unexpected refs: %#v", refs)
	}
}

func TestParseListJSONMapsNovelLoadFields(t *testing.T) {
	adapter := New()
	base := time.Date(2026, 10, 19, 10, 0, 0, 0, timeutil.ShanghaiLocation)
	refs, err := adapter.ParseListJSON([]byte(`{
		"result": "success",
		"model": {"data": [
			{
				"id": 1309316206523715584,
				"title": "书A",
				"authors": "作者A",
				"categories": "都市,玄幻",
				"tags": "标签1,标签2",
				"brief": "简介A",
				"finished": 1,
				"updateTimeFormat": "2小时前",
				"latestUpdate": "第9章"
			},
			{
				"id": "1309308933655105536",
				"title": "书B",
				"authors": "作者B",
				"categories": "同人",
				"tags": "标签3",
				"brief": "简介B",
				"finished": 0,
				"onlineTimeFormat": "3天前",
				"latestUpdate": "第1章"
			}
		]}
	}`), base)
	if err != nil {
		t.Fatalf("parse list json: %v", err)
	}
	if len(refs) != 2 {
		t.Fatalf("unexpected ref count: %d", len(refs))
	}
	first := refs[0]
	if first.SourceID != "1309316206523715584" || first.Title != "书A" || first.Author != "作者A" {
		t.Fatalf("unexpected first ref: %#v", first)
	}
	if first.Category != "都市" || first.Status != "已完结" || first.Intro != "简介A" {
		t.Fatalf("unexpected first metadata: %#v", first)
	}
	if len(first.Tags) != 2 || first.Tags[0] != "标签1" || first.Tags[1] != "标签2" {
		t.Fatalf("unexpected first tags: %#v", first.Tags)
	}
	if first.SourceUpdatedText != "2小时前" || first.SourceUpdatedAt != "2026-10-19T08:00+08:00" || first.SourceLatestChapterTitle != "第9章" {
		t.Fatalf("unexpected first update fields: %#v", first)
	}
	if first.SourceURL != "https://www.uaa.com/novel/intro?id=1309316206523715584" {
		t.Fatalf("unexpected first source url: %s", first.SourceURL)
	}
	if refs[1].SourceID != "1309308933655105536" || refs[1].Status != "连载中" || refs[1].SourceUpdatedText != "3天前" {
		t.Fatalf("unexpected second ref: %#v", refs[1])
	}
}

func TestUAAAPIListQueryForcesLatestUpdateOrder(t *testing.T) {
	base, err := url.Parse("https://www.uaa.com/novel/load?keyword=abc&tag=都市&size=40&orderType=1&page=3")
	if err != nil {
		t.Fatal(err)
	}
	query := uaaAPIListQuery(base, 0)
	if query.Get("orderType") != "2" {
		t.Fatalf("unexpected orderType: %s", query.Get("orderType"))
	}
	if query.Get("page") != "3" || query.Get("size") != "40" {
		t.Fatalf("unexpected paging: %s", query.Encode())
	}
	if query.Get("keyword") != "abc" || query.Get("category") != "都市" {
		t.Fatalf("unexpected filters: %s", query.Encode())
	}
	if query.Get("tag") != "" {
		t.Fatalf("tag should be mapped to category: %s", query.Encode())
	}
}

func TestUAAAPIListQueryDefaultsPageAndSkipsNumericCategory(t *testing.T) {
	base, err := url.Parse("https://www.uaa.com/novel/load?category=10")
	if err != nil {
		t.Fatal(err)
	}
	query := uaaAPIListQuery(base, 1)
	if query.Get("page") != "1" || query.Get("size") != "20" {
		t.Fatalf("unexpected defaults: %s", query.Encode())
	}
	if query.Get("orderType") != "2" {
		t.Fatalf("unexpected orderType: %s", query.Get("orderType"))
	}
	if query.Get("category") != "" {
		t.Fatalf("numeric category should be skipped: %s", query.Encode())
	}
}

func TestSearchNovelsHitsAppSearchAndDecodesList(t *testing.T) {
	var gotPath, gotQuery, gotToken string
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		gotPath = r.URL.Path
		gotQuery = r.URL.RawQuery
		gotToken = r.Header.Get("token")
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{"result":"success","code":0,"model":{
			"currentPage":2,"totalCount":41,"totalPage":3,"pageSize":20,
			"data":[{"id":1309316206523715584,"title":"书A","authors":"作者A","categories":"都市","finished":0,"updateTimeFormat":"2小时前","latestUpdate":"第9章"}]
		}}`))
	}))
	defer server.Close()

	client := &uaaAPIClient{base: server.URL, token: "token-1", httpClient: server.Client()}
	base, err := url.Parse("https://www.uaa.com/novel/load?tag=都市&size=20")
	if err != nil {
		t.Fatal(err)
	}
	result, err := client.searchNovels(context.Background(), uaaAPIListQuery(base, 2))
	if err != nil {
		t.Fatalf("search novels: %v", err)
	}
	if gotPath != uaaAPISearchPath {
		t.Fatalf("unexpected path: %s", gotPath)
	}
	if gotToken != "token-1" {
		t.Fatalf("unexpected token header: %s", gotToken)
	}
	sent, err := url.ParseQuery(gotQuery)
	if err != nil {
		t.Fatal(err)
	}
	if sent.Get("orderType") != "2" || sent.Get("page") != "2" || sent.Get("category") != "都市" {
		t.Fatalf("unexpected query: %s", gotQuery)
	}
	if result.TotalPage != 3 || result.CurrentPage != 2 || len(result.Data) != 1 {
		t.Fatalf("unexpected list page: %#v", result)
	}

	fetchedAt := time.Date(2026, 10, 19, 10, 0, 0, 0, timeutil.ShanghaiLocation)
	refs := New().parseListItems(result.Data, fetchedAt)
	if len(refs) != 1 {
		t.Fatalf("unexpected ref count: %d", len(refs))
	}
	ref := refs[0]
	if ref.SourceID != "1309316206523715584" || ref.Title != "书A" || ref.Author != "作者A" {
		t.Fatalf("unexpected ref: %#v", ref)
	}
	if ref.Category != "都市" || ref.Status != "连载中" {
		t.Fatalf("unexpected ref metadata: %#v", ref)
	}
	if ref.SourceUpdatedText != "2小时前" || ref.SourceUpdatedAt != "2026-10-19T08:00+08:00" {
		t.Fatalf("unexpected ref update fields: %#v", ref)
	}
	if ref.SourceURL != "https://www.uaa.com/novel/intro?id=1309316206523715584" {
		t.Fatalf("unexpected ref url: %s", ref.SourceURL)
	}
}

func TestDiscoverListFromAPIUsesRequestedPage(t *testing.T) {
	var gotQuery string
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		gotQuery = r.URL.RawQuery
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{"result":"success","code":0,"model":{"currentPage":4,"totalPage":9,"pageSize":20,"data":[
			{"id":"novel-1","title":"书A","authors":"作者A","categories":"都市","finished":1,"updateTimeFormat":"1小时前"},
			{"id":"novel-1","title":"书A-新","authors":"作者A","categories":"都市","finished":1,"updateTimeFormat":"30分钟前"}
		]}}`))
	}))
	defer server.Close()

	client := &uaaAPIClient{base: server.URL, httpClient: server.Client()}
	refs, err := New().discoverListFromAPI(context.Background(), client, "https://www.uaa.com/novel/load?page=4&size=20")
	if err != nil {
		t.Fatalf("discover list from api: %v", err)
	}
	sent, err := url.ParseQuery(gotQuery)
	if err != nil {
		t.Fatal(err)
	}
	if sent.Get("page") != "4" || sent.Get("orderType") != "2" {
		t.Fatalf("unexpected query: %s", gotQuery)
	}
	if len(refs) != 1 {
		t.Fatalf("duplicate ids should collapse: %#v", refs)
	}
	if refs[0].Title != "书A-新" || refs[0].SourceUpdatedText != "30分钟前" {
		t.Fatalf("unexpected ref: %#v", refs[0])
	}
}

func TestChapterRotatesViewIDOnCaptchaRequired(t *testing.T) {
	var views []string
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case uaaAPICommentsPath:
			w.Header().Set("Content-Type", "application/json")
			_, _ = w.Write([]byte(`{"result":"success","code":0,"model":{"totalPage":1,"data":[{"memberId":"123456789012345678"}]}}`))
			return
		case uaaAPIChapterPath:
			views = append(views, r.URL.Query().Get("viewId"))
			if r.Header.Get("token") != "token-1" {
				t.Errorf("missing token header")
			}
			if len(views) == 1 {
				_, _ = w.Write([]byte(`{"result":"fail","code":478,"msg":"请输入验证码","model":{"lines":["占位"]}}`))
				return
			}
			_, _ = w.Write([]byte(`{"result":"success","code":0,"model":{"id":"c1","lines":["正文一","正文二"]}}`))
		default:
			t.Errorf("unexpected path: %s", r.URL.Path)
		}
	}))
	defer server.Close()

	client := &uaaAPIClient{
		base: server.URL, token: "token-1", userID: "106823197985", viewID: "106823197985",
		usedViewIDs: map[string]bool{}, viewIDNovels: []string{"n1"}, httpClient: server.Client(),
	}
	chapter, err := client.chapter(context.Background(), "c1")
	if err != nil {
		t.Fatalf("chapter: %v", err)
	}
	if len(views) != 2 || views[0] != "106823197985" || views[1] != "123456789012345678" {
		t.Fatalf("view id should rotate to harvested member: %#v", views)
	}
	if len(chapter.Lines) != 2 || chapter.Lines[0] != "正文一" {
		t.Fatalf("unexpected chapter: %#v", chapter)
	}
}

func TestChapterRotatesViewIDOnCode3AndCode1(t *testing.T) {
	var views []string
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case uaaAPICommentsPath:
			w.Header().Set("Content-Type", "application/json")
			_, _ = w.Write([]byte(`{"result":"success","code":0,"model":{"totalPage":1,"data":[{"memberId":"111"},{"memberId":"222"}]}}`))
			return
		case uaaAPIChapterPath:
			views = append(views, r.URL.Query().Get("viewId"))
			switch len(views) {
			case 1:
				_, _ = w.Write([]byte(`{"result":"fail","code":3,"model":{"lines":["占位"]}}`))
			case 2:
				// 非会员/已过期 id：code=1 但 msg 为空，属于 viewId 问题，应换下一个 id。
				_, _ = w.Write([]byte(`{"result":"fail","code":1,"model":{"lines":["占位"]}}`))
			default:
				_, _ = w.Write([]byte(`{"result":"success","code":0,"model":{"id":"c1","lines":["正文"]}}`))
			}
		default:
			t.Errorf("unexpected path: %s", r.URL.Path)
		}
	}))
	defer server.Close()

	client := &uaaAPIClient{
		base: server.URL, token: "token-1", userID: "u1", viewID: "u1",
		usedViewIDs: map[string]bool{}, viewIDNovels: []string{"n1"}, httpClient: server.Client(),
	}
	if _, err := client.chapter(context.Background(), "c1"); err != nil {
		t.Fatalf("chapter: %v", err)
	}
	if len(views) != 3 || views[0] != "u1" || views[1] != "111" || views[2] != "222" {
		t.Fatalf("unexpected view id rotation: %#v", views)
	}
}

func TestChapterReloginsWhenTokenRejected(t *testing.T) {
	resetSharedUAAToken()
	var views []string
	loginCalls := 0
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		switch r.URL.Path {
		case uaaAPILoginPath:
			loginCalls++
			_, _ = w.Write([]byte(`{"result":"success","code":0,"model":{"id":"u1","token":"token-2"}}`))
		case uaaAPIChapterPath:
			views = append(views, r.URL.Query().Get("viewId"))
			if r.Header.Get("token") != "token-2" {
				_, _ = w.Write([]byte(`{"result":"fail","code":1,"msg":"请先登录","model":{"lines":["占位"]}}`))
				return
			}
			_, _ = w.Write([]byte(`{"result":"success","code":0,"model":{"id":"c1","lines":["正文一"]}}`))
		default:
			t.Errorf("unexpected path: %s", r.URL.Path)
		}
	}))
	defer server.Close()

	client := &uaaAPIClient{
		base: server.URL, bootstrap: server.URL, token: "token-1", userID: "u1", viewID: "view-9",
		loginName: "user", password: "pass", usedViewIDs: map[string]bool{}, httpClient: server.Client(),
	}
	chapter, err := client.chapter(context.Background(), "c1")
	if err != nil {
		t.Fatalf("chapter should recover after relogin: %v", err)
	}
	if loginCalls != 1 {
		t.Fatalf("expected one relogin, got %d", loginCalls)
	}
	if len(views) != 2 || views[0] != "view-9" || views[1] != "view-9" {
		t.Fatalf("relogin should retry same viewId without rotating: %#v", views)
	}
	if client.token != "token-2" || client.viewID != "view-9" {
		t.Fatalf("unexpected client state: token=%s viewID=%s", client.token, client.viewID)
	}
	if len(chapter.Lines) != 1 || chapter.Lines[0] != "正文一" {
		t.Fatalf("unexpected chapter: %#v", chapter)
	}
}

func TestChapterDoesNotRotateViewIDWhenLoginRequired(t *testing.T) {
	views := make([]string, 0)
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case uaaAPIChapterPath:
			views = append(views, r.URL.Query().Get("viewId"))
			_, _ = w.Write([]byte(`{"result":"fail","code":1,"msg":"请先登录","model":{"lines":["占位"]}}`))
		default:
			t.Errorf("unexpected path: %s", r.URL.Path)
		}
	}))
	defer server.Close()

	client := &uaaAPIClient{
		base: server.URL, token: "token-1", userID: "u1", viewID: "u1",
		usedViewIDs: map[string]bool{}, viewIDPool: []string{"p1", "p2"}, httpClient: server.Client(),
	}
	_, err := client.chapter(context.Background(), "c1")
	if err == nil || !strings.Contains(err.Error(), "请先登录") {
		t.Fatalf("expected login required error, got %v", err)
	}
	if len(views) != 1 {
		t.Fatalf("login error must not burn viewId pool: %#v", views)
	}
}

func TestGetModelReloginsWhenTokenRejected(t *testing.T) {
	resetSharedUAAToken()
	loginCalls := 0
	introCalls := 0
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		switch r.URL.Path {
		case uaaAPILoginPath:
			loginCalls++
			_, _ = w.Write([]byte(`{"result":"success","code":0,"model":{"id":"u1","token":"token-2"}}`))
		case uaaAPIIntroPath:
			introCalls++
			if r.Header.Get("token") != "token-2" {
				_, _ = w.Write([]byte(`{"result":"fail","code":1,"msg":"请先登录"}`))
				return
			}
			_, _ = w.Write([]byte(`{"result":"success","code":0,"model":{"id":"n1","title":"书A"}}`))
		default:
			t.Errorf("unexpected path: %s", r.URL.Path)
		}
	}))
	defer server.Close()

	client := &uaaAPIClient{
		base: server.URL, bootstrap: server.URL, token: "token-1", userID: "u1", viewID: "view-9",
		loginName: "user", password: "pass", usedViewIDs: map[string]bool{}, httpClient: server.Client(),
	}
	intro, err := client.intro(context.Background(), "n1")
	if err != nil {
		t.Fatalf("intro should recover after relogin: %v", err)
	}
	if loginCalls != 1 || introCalls != 2 {
		t.Fatalf("unexpected calls: login=%d intro=%d", loginCalls, introCalls)
	}
	if intro.Title != "书A" || client.token != "token-2" || client.viewID != "view-9" {
		t.Fatalf("unexpected result: intro=%#v token=%s viewID=%s", intro, client.token, client.viewID)
	}
}

func TestSharedTokenAcrossClientsAvoidsLoginThrash(t *testing.T) {
	resetSharedUAAToken()
	loginCalls := 0
	validToken := ""
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		switch r.URL.Path {
		case uaaAPILoginPath:
			loginCalls++
			validToken = fmt.Sprintf("token-%d", loginCalls)
			_, _ = fmt.Fprintf(w, `{"result":"success","code":0,"model":{"id":"u1","token":%q}}`, validToken)
		case uaaAPIChapterPath:
			if r.Header.Get("token") != validToken {
				_, _ = w.Write([]byte(`{"result":"fail","code":1,"msg":"请先登录"}`))
				return
			}
			_, _ = w.Write([]byte(`{"result":"success","code":0,"model":{"id":"c1","lines":["正文"]}}`))
		default:
			t.Errorf("unexpected path: %s", r.URL.Path)
		}
	}))
	defer server.Close()

	newClient := func() *uaaAPIClient {
		return &uaaAPIClient{
			base: server.URL, bootstrap: server.URL, loginName: "user", password: "pass",
			usedViewIDs: map[string]bool{}, viewID: "view-1", httpClient: server.Client(),
		}
	}
	clientA, clientB := newClient(), newClient()
	if err := clientA.loginShared(context.Background()); err != nil {
		t.Fatalf("client A login: %v", err)
	}
	if err := clientB.loginShared(context.Background()); err != nil {
		t.Fatalf("client B login: %v", err)
	}
	if loginCalls != 1 || clientB.token != "token-1" {
		t.Fatalf("second client should reuse shared token: calls=%d token=%s", loginCalls, clientB.token)
	}

	if _, err := clientA.chapter(context.Background(), "c1"); err != nil {
		t.Fatalf("client A chapter: %v", err)
	}
	// 模拟同账号在别处登录，把当前 token 顶掉。
	validToken = "token-external"
	if _, err := clientA.chapter(context.Background(), "c1"); err != nil {
		t.Fatalf("client A should relogin: %v", err)
	}
	if loginCalls != 2 {
		t.Fatalf("client A should login once more: %d", loginCalls)
	}
	if _, err := clientB.chapter(context.Background(), "c1"); err != nil {
		t.Fatalf("client B should adopt refreshed token: %v", err)
	}
	if loginCalls != 2 || clientB.token != "token-2" {
		t.Fatalf("client B must not login again: calls=%d token=%s", loginCalls, clientB.token)
	}
}

func TestGuestModeFiltersMemberChaptersAndSkipsLogin(t *testing.T) {
	resetSharedUAAToken()
	var gotToken string
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		switch r.URL.Path {
		case uaaAPILoginPath:
			t.Errorf("guest mode must not login")
			_, _ = w.Write([]byte(`{"result":"success","code":0,"model":{"id":"u1","token":"token-1"}}`))
		case "/console/app/startup":
			_, _ = w.Write([]byte(`{"result":"success","code":0,"model":{"apiEndpointList":[]}}`))
		case uaaAPICatalogPath:
			_, _ = w.Write([]byte(`{"result":"success","code":0,"model":{"chapterCount":3,"menus":[
				{"id":"g1","type":1,"title":"免费章1","member":0,"vip":0,"price":0,"limit":"游客","sort":1,"pornRate":0.25},
				{"id":"m1","type":1,"title":"会员章2","member":1,"vip":0,"price":0,"limit":"注册会员","sort":2},
				{"id":"g3","type":1,"title":"免费章3","member":0,"vip":0,"price":0,"limit":"游客","sort":3}
			]}}`))
		case uaaAPIChapterPath:
			gotToken = r.Header.Get("token")
			_, _ = w.Write([]byte(`{"result":"success","code":0,"model":{"id":"g1","title":"免费章1","lines":["正文一","正文二"],"pornRate":0.273693}}`))
		default:
			t.Errorf("unexpected path: %s", r.URL.Path)
		}
	}))
	defer server.Close()

	request := map[string]any{
		"_uaa_api_enabled":     true,
		"_uaa_member_chapters": false,
		"_uaa_api_bootstrap":   server.URL,
	}
	client, err := newUAAClient(context.Background(), request)
	if err != nil {
		t.Fatalf("guest client: %v", err)
	}
	if client == nil || !client.guestOnly || client.token != "" {
		t.Fatalf("unexpected guest client: %#v", client)
	}
	refs, err := client.chapters(context.Background(), "n1")
	if err != nil {
		t.Fatalf("chapters: %v", err)
	}
	if len(refs) != 2 || refs[0].ID != "g1" || refs[1].ID != "g3" {
		t.Fatalf("member chapter should be filtered: %#v", refs)
	}
	if refs[0].PornRate != 0.25 {
		t.Fatalf("chapter ref should carry pornRate: %#v", refs[0])
	}
	chapter, err := client.chapter(context.Background(), "g1")
	if err != nil {
		t.Fatalf("guest chapter: %v", err)
	}
	if gotToken != "" {
		t.Fatalf("guest request must not carry token: %q", gotToken)
	}
	if len(chapter.Lines) != 2 || chapter.Lines[0] != "正文一" {
		t.Fatalf("unexpected chapter: %#v", chapter)
	}
	if chapter.PornRate != 0.273693 {
		t.Fatalf("chapter response should keep raw pornRate, got %v", chapter.PornRate)
	}
}

func TestBuildAPIChapterConvertsPornRateToPercent(t *testing.T) {
	chapter := buildAPIChapter(
		uaaAPIChapterRef{ID: "c1", PornRate: 0.008712},
		uaaAPIChapter{ID: "c1", Lines: []string{"正文"}},
		1, "",
	)
	if chapter.PornRate != 0.87 {
		t.Fatalf("unexpected ref pornRate: %v", chapter.PornRate)
	}
	fromData := buildAPIChapter(
		uaaAPIChapterRef{ID: "c2"},
		uaaAPIChapter{ID: "c2", Lines: []string{"正文"}, PornRate: 0.273693},
		2, "",
	)
	if fromData.PornRate != 27.37 {
		t.Fatalf("unexpected data pornRate: %v", fromData.PornRate)
	}
}

func TestGuestModeRotatesRandomViewIDEveryTenChapters(t *testing.T) {
	views := make([]string, 0)
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		views = append(views, r.URL.Query().Get("viewId"))
		_, _ = w.Write([]byte(`{"result":"success","code":0,"model":{"id":"g1","lines":["正文"]}}`))
	}))
	defer server.Close()

	client := &uaaAPIClient{
		base: server.URL, guestOnly: true, viewID: "1111111111111111",
		usedViewIDs: map[string]bool{}, httpClient: server.Client(),
	}
	for i := 0; i < uaaAPIGuestViewIDChapterLimit; i++ {
		if _, err := client.chapter(context.Background(), "g1"); err != nil {
			t.Fatalf("chapter %d: %v", i+1, err)
		}
	}
	if len(views) != uaaAPIGuestViewIDChapterLimit || views[0] != "1111111111111111" {
		t.Fatalf("unexpected first batch views: %#v", views)
	}
	if _, err := client.chapter(context.Background(), "g1"); err != nil {
		t.Fatalf("chapter after rotation: %v", err)
	}
	rotated := views[uaaAPIGuestViewIDChapterLimit]
	if rotated == "1111111111111111" || len(rotated) != 16 {
		t.Fatalf("guest viewId should rotate to a 16-digit id, got %q", rotated)
	}
}

func resetSharedUAAToken() {
	uaaSharedToken = &uaaTokenStore{}
}

func TestGuestModeSkipsMemberOnlyNovelAndChapter(t *testing.T) {
	resetSharedUAAToken()
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		switch r.URL.Path {
		case uaaAPILoginPath:
			t.Errorf("guest mode must not login")
			_, _ = w.Write([]byte(`{"result":"fail","code":1003}`))
		case "/console/app/startup":
			_, _ = w.Write([]byte(`{"result":"success","code":0,"model":{"apiEndpointList":[]}}`))
		case uaaAPIIntroPath:
			_, _ = w.Write([]byte(`{"result":"success","code":0,"model":{"id":"n1","title":"会员书"}}`))
		case uaaAPICatalogPath:
			_, _ = w.Write([]byte(`{"result":"success","code":0,"model":{"chapterCount":1,"menus":[
				{"id":"m1","type":1,"title":"会员章1","member":1,"vip":0,"price":0,"limit":"注册会员","sort":1}
			]}}`))
		case uaaAPIChapterPath:
			_, _ = w.Write([]byte(`{"result":"fail","code":1,"msg":"请先登录","model":{"lines":["占位"]}}`))
		default:
			t.Errorf("unexpected path: %s", r.URL.Path)
		}
	}))
	defer server.Close()

	request := map[string]any{
		"_uaa_api_enabled":     true,
		"_uaa_member_chapters": false,
		"_uaa_api_bootstrap":   server.URL,
	}
	ref := model.DetailRef{SiteCode: SiteCode, SourceID: "n1", SourceURL: BaseURL + "/novel/intro?id=n1"}
	articles, err := New().ParseDetail(context.Background(), nil, ref, request)
	if err != nil {
		t.Fatalf("member-only novel should be skipped, got %v", err)
	}
	if len(articles) != 0 {
		t.Fatalf("unexpected articles: %#v", articles)
	}

	chapterRef := model.DetailRef{SiteCode: SiteCode, SourceID: "m1", SourceURL: BaseURL + "/novel/chapter?id=m1"}
	articles, err = New().ParseDetail(context.Background(), nil, chapterRef, request)
	if err != nil {
		t.Fatalf("member chapter should be skipped, got %v", err)
	}
	if len(articles) != 0 {
		t.Fatalf("unexpected chapter articles: %#v", articles)
	}
}

func TestParseDetailStopsWhenAPILoginFails(t *testing.T) {
	resetSharedUAAToken()
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{"result":"fail","code":1003,"msg":"您的账户已禁用，请联系管理员"}`))
	}))
	defer server.Close()

	request := map[string]any{
		"_uaa_api_enabled":   true,
		"_uaa_api_login":     "user",
		"_uaa_api_password":  "pass",
		"_uaa_api_bootstrap": server.URL,
	}
	ref := model.DetailRef{SiteCode: SiteCode, SourceID: "n1", SourceURL: BaseURL + "/novel/intro?id=n1"}
	_, err := New().ParseDetail(context.Background(), nil, ref, request)
	if err == nil || !IsFatal(err) {
		t.Fatalf("API login failure should be fatal, got %v", err)
	}
	if !strings.Contains(err.Error(), "UAA API 不可用") || !strings.Contains(err.Error(), "已禁用") {
		t.Fatalf("unexpected fatal message: %v", err)
	}
}

func TestChapterFailsAfterViewIDRotationsExhausted(t *testing.T) {
	attempts := 0
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		attempts++
		_, _ = w.Write([]byte(`{"result":"fail","code":478,"msg":"请输入验证码"}`))
	}))
	defer server.Close()

	pool := make([]string, 0, uaaAPIMaxViewIDRotations+2)
	for i := 0; i < uaaAPIMaxViewIDRotations+2; i++ {
		pool = append(pool, fmt.Sprintf("p%d", i))
	}
	client := &uaaAPIClient{
		base: server.URL, token: "token-1", userID: "106823197985", viewID: "106823197985",
		usedViewIDs: map[string]bool{}, viewIDPool: pool, httpClient: server.Client(),
	}
	_, err := client.chapter(context.Background(), "c1")
	if !errors.Is(err, errUAACaptchaRequired) {
		t.Fatalf("unexpected error: %v", err)
	}
	if attempts != uaaAPIMaxViewIDRotations+1 {
		t.Fatalf("unexpected attempts: %d", attempts)
	}
}

func TestGetEnvelopeFailsOverToNextBase(t *testing.T) {
	bad := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusBadGateway)
		_, _ = w.Write([]byte("error code: 522"))
	}))
	defer bad.Close()
	good := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{"result":"success","code":0,"model":{"id":"n1"}}`))
	}))
	defer good.Close()

	client := &uaaAPIClient{base: bad.URL, failovers: []string{good.URL}, httpClient: good.Client()}
	envelope, status, _, err := client.getEnvelope(context.Background(), "/novel/app/novel/intro?id=n1")
	if err != nil || status != 200 || envelope.Code != 0 {
		t.Fatalf("unexpected result: status=%d err=%v envelope=%#v", status, err, envelope)
	}
	if client.base != good.URL {
		t.Fatalf("base should be promoted to good endpoint: %s", client.base)
	}
}

func TestLoginFailsOverAcrossBases(t *testing.T) {
	bad := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusBadGateway)
	}))
	defer bad.Close()
	good := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path != uaaAPILoginPath {
			t.Errorf("unexpected path: %s", r.URL.Path)
		}
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{"result":"success","code":0,"model":{"id":"u1","token":"token-1"}}`))
	}))
	defer good.Close()

	client := &uaaAPIClient{
		bootstrap: bad.URL, loginName: "user", password: "pass",
		failovers: []string{good.URL}, usedViewIDs: map[string]bool{}, httpClient: good.Client(),
	}
	if err := client.login(context.Background()); err != nil {
		t.Fatalf("login: %v", err)
	}
	if client.token != "token-1" || client.bootstrap != good.URL || client.viewID != "u1" {
		t.Fatalf("unexpected client state: token=%s bootstrap=%s viewID=%s", client.token, client.bootstrap, client.viewID)
	}
}

func TestParseViewIDNovelsDefaultsAndOverride(t *testing.T) {
	if got := parseViewIDNovels(""); len(got) != len(uaaDefaultViewIDNovels) {
		t.Fatalf("expected default novels, got %#v", got)
	}
	if got := parseViewIDNovels(" a ,  b ,,c "); len(got) != 3 || got[0] != "a" || got[2] != "c" {
		t.Fatalf("unexpected override: %#v", got)
	}
	if got := parseViewIDNovels(" , "); len(got) != len(uaaDefaultViewIDNovels) {
		t.Fatalf("blank entries should fall back to defaults: %#v", got)
	}
}

func TestUAAHttpCookieHeaderFiltersDomainsAndPrefersHostCookie(t *testing.T) {
	header, count := uaaCookieHeader([]playwright.Cookie{
		{Name: "token", Value: "host-token", Domain: "www.uaa.com"},
		{Name: "token", Value: "domain-token", Domain: ".uaa.com"},
		{Name: "cf_clearance", Value: "clearance", Domain: ".uaa.com"},
		{Name: "other", Value: "ignored", Domain: "example.com"},
	})
	if count != 2 {
		t.Fatalf("unexpected cookie count: %d", count)
	}
	if !strings.Contains(header, "token=host-token") || !strings.Contains(header, "cf_clearance=clearance") {
		t.Fatalf("unexpected cookie header: %s", header)
	}
	if strings.Contains(header, "domain-token") || strings.Contains(header, "other=") {
		t.Fatalf("cookie header contains filtered values: %s", header)
	}
}

func TestImageContentTypeDetectsWebPFromOctetStream(t *testing.T) {
	body := []byte("RIFF\x24\x00\x00\x00WEBPVP8 ")
	if got := imageContentType("application/octet-stream", body); got != "image/webp" {
		t.Fatalf("unexpected webp content type: %s", got)
	}
	if got := imageContentType("image/jpeg; charset=binary", []byte{0xFF, 0xD8, 0xFF}); got != "image/jpeg" {
		t.Fatalf("unexpected jpeg content type: %s", got)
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

type chapterProgressEvent struct {
	total int
	done  int
	no    int
	title string
}

func TestParseDetailReportsChapterProgressIncludingSkippedExisting(t *testing.T) {
	adapter := New()
	ref := model.DetailRef{SiteCode: SiteCode, SourceID: "novel-1", SourceURL: "https://www.uaa.com/novel/intro?id=novel-1", Title: "小说标题"}
	events := make([]chapterProgressEvent, 0)
	_, err := adapter.ParseDetailHTML(ref, detailHTMLWithoutCover(), ParseDetailOptions{
		ArticleSummary: func(siteCode, sourceID string) (ArticleSummary, error) {
			return ArticleSummary{
				Exists:   true,
				SourceID: "novel-1",
				Chapters: []ExistingChapter{{SourceID: "chapter-1", Title: "第一章"}},
			}, nil
		},
		SaveChapter: func(article model.Article, chapter model.Chapter) error { return nil },
		ParseChapter: func(chapterRef ChapterRef, chapterNo int, novelTitle, author string) (model.Chapter, error) {
			return model.Chapter{SourceID: chapterRef.ID, ChapterNo: chapterNo, Title: chapterRef.Title, ContentText: "正文"}, nil
		},
		ChapterProgress: func(ref model.DetailRef, bookTitle string, total, done, chapterNo int, chapterTitle string) {
			events = append(events, chapterProgressEvent{total: total, done: done, no: chapterNo, title: chapterTitle})
		},
	})
	if err != nil {
		t.Fatalf("parse detail: %v", err)
	}
	if len(events) != 3 {
		t.Fatalf("unexpected progress events: %#v", events)
	}
	if events[0].total != 2 || events[0].done != 0 || events[0].no != 0 {
		t.Fatalf("unexpected start event: %#v", events[0])
	}
	if events[1].total != 2 || events[1].done != 1 || events[1].title != "第一章" {
		t.Fatalf("skipped existing chapter should be reported: %#v", events[1])
	}
	if events[2].total != 2 || events[2].done != 2 || events[2].title != "第二章" {
		t.Fatalf("saved chapter should be reported: %#v", events[2])
	}
}
