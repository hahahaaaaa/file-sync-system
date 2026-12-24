package sis001

import (
	"context"
	"fmt"
	"strings"
	"testing"

	"file-sync-system/crawler-worker-go/internal/model"
)

// 详情页翻页的“纯评论页提前收工”用例。
// 背景：文学作者区/原创人生区大量帖子正文只在首楼，后面十几页全是读者回复
// （thread-11857890 共 13 页，只有第 1 页有正文），worker 原来一路翻到 maxpage，
// 日志里全是 parts=0 的空页，纯属白抓。

func pagerFloorHTML(uid, author, postID, body string) string {
	return `<table><tr><td class="postauthor"><a href="space-uid-` + uid + `.html">` + author + `</a></td>` +
		`<td><div id="postmessage_` + postID + `">` + body + `</div></td></tr></table>`
}

func pagerPageHTML(pageNo, maxPage int, floors string) string {
	next := ""
	if pageNo < maxPage {
		next = fmt.Sprintf(`<div class="pg"><a class="nxt" href="thread-200-%d-1.html">下一页</a></div>`, pageNo+1)
	}
	return `<html><head><title>【评论页测试】第1章 - 文学作者区 - SiS001! Board</title></head><body>` +
		`<div id="thread_subject">【评论页测试】第1章</div><div id="postlist">` + floors + `</div>` + next + `</body></html>`
}

// pagerCommentPageHTML 造一页只有读者短回复的页面（3 个楼层，够 minDetailPostsPerPage）。
func pagerCommentPageHTML(pageNo, maxPage int) string {
	floors := ""
	for index := 0; index < 3; index++ {
		uid := fmt.Sprintf("%d", 900+index)
		floors += pagerFloorHTML(uid, "读者"+uid, fmt.Sprintf("%d%02d", pageNo, index), "谢谢楼主分享，坐等更新。")
	}
	return pagerPageHTML(pageNo, maxPage, floors)
}

func TestThreadPageHasContentSeparatesCommentAndStoryPages(t *testing.T) {
	adapter := New()
	storyBody := strings.Repeat("他把门推开，走廊里的灯忽明忽暗，远处传来潮水的声音。", 120)

	authorPage := pagerPageHTML(1, 3, pagerFloorHTML("1", "楼主", "1", storyBody))
	if ok, author := adapter.threadPageHasContent(authorPage, ""); !ok || author != "楼主" {
		t.Fatalf("author page should have content: ok=%v author=%q", ok, author)
	}

	commentPage := pagerCommentPageHTML(2, 3)
	if ok, _ := adapter.threadPageHasContent(commentPage, "楼主"); ok {
		t.Fatal("comment-only page should not have content")
	}
	// 列表页给的作者名带元信息尾巴时，也要能认出楼主楼层。
	shortAuthorFloor := pagerPageHTML(2, 3, pagerFloorHTML("1", "楼主", "2", "第十二章 夜航\n\n船灯次第亮起。"))
	if ok, _ := adapter.threadPageHasContent(shortAuthorFloor, "楼主 文学作者 积分 88"); !ok {
		t.Fatal("author name with metadata suffix should still match the thread author")
	}

	// 长篇收藏区的“接力正文”：楼主只在 1 楼，后续章节由别的会员分楼补完，不能当评论页跳过。
	relayFloor := pagerFloorHTML("555", "接力会员", "2", "第2章 归途\n\n"+storyBody)
	relayPage := pagerPageHTML(2, 3, relayFloor)
	if ok, _ := adapter.threadPageHasContent(relayPage, "楼主"); !ok {
		t.Fatal("relay story page should keep paging")
	}
}

// fakePagerFetch 用内存页面模拟“帖子第 N 页”，并记录实际抓了哪些页。
func fakePagerFetch(t *testing.T, maxPage int, fetched *[]string) func(context.Context, string) (string, error) {
	t.Helper()
	return func(_ context.Context, rawURL string) (string, error) {
		*fetched = append(*fetched, rawURL)
		pageNo := 1
		if match := threadPageRe.FindStringSubmatch(rawURL); match != nil {
			pageNo = atoi(match[2])
		}
		if pageNo < 1 || pageNo > maxPage {
			return `<html><body>提示信息 未定义操作，请返回。</body></html>`, nil
		}
		if pageNo == 1 {
			return pagerPageHTML(1, maxPage,
				pagerFloorHTML("1", "楼主", "1", strings.Repeat("第一页正文内容。", 200))), nil
		}
		return pagerCommentPageHTML(pageNo, maxPage), nil
	}
}

func TestCrawlThreadPagesStopsAfterCommentPages(t *testing.T) {
	const maxPage = 13
	adapter := New()
	ref := model.DetailRef{
		SiteCode: SiteCode, SourceID: "200",
		SourceURL: "https://sis001.com/forum/thread-200-1-1.html",
		Title:     "【评论页测试】第1章", ForumID: "322", ForumName: "文学作者区",
	}
	fetched := make([]string, 0, maxPage)
	pages, err := adapter.crawlThreadPages(context.Background(), ref, map[string]any{}, fakePagerFetch(t, maxPage, &fetched))
	if err != nil {
		t.Fatalf("crawl pages: %v", err)
	}
	// 默认容忍 2 页 = 抓到连续第 2 个评论页时收工：第 1 页正文 + 第 2 页评论页，共 3 次请求。
	if len(fetched) != 3 {
		t.Fatalf("expected 3 fetches (1 content + 2 comment pages), got %d: %#v", len(fetched), fetched)
	}
	if len(pages) != 2 {
		t.Fatalf("expected 2 kept pages, got %d", len(pages))
	}
	articles, err := adapter.ParseSingleDetailPages(ref, pages)
	if err != nil {
		t.Fatalf("parse: %v", err)
	}
	if len(articles) != 1 {
		t.Fatalf("unexpected articles: %d", len(articles))
	}
	if strings.Contains(articles[0].ContentText, "坐等更新") {
		t.Fatalf("comment leaked into content")
	}
	if !strings.Contains(articles[0].ContentText, "第一页正文内容") {
		t.Fatal("author content missing")
	}
}

func TestCrawlThreadPagesRespectsCommentPageLimitOption(t *testing.T) {
	const maxPage = 13
	adapter := New()
	ref := model.DetailRef{
		SiteCode: SiteCode, SourceID: "200",
		SourceURL: "https://sis001.com/forum/thread-200-1-1.html",
		Title:     "【评论页测试】第1章", ForumID: "322", ForumName: "文学作者区",
	}

	// limit=1：遇到第一页纯评论页立刻停。
	fetchedOne := make([]string, 0, maxPage)
	pages, err := adapter.crawlThreadPages(context.Background(), ref,
		map[string]any{"options": map[string]any{"detailCommentPageLimit": 1}}, fakePagerFetch(t, maxPage, &fetchedOne))
	if err != nil {
		t.Fatalf("crawl pages: %v", err)
	}
	if len(fetchedOne) != 2 || len(pages) != 1 {
		t.Fatalf("limit=1 expected 2 fetches / 1 page, got %d / %d", len(fetchedOne), len(pages))
	}

	// limit=0：关闭提前收工，翻到底。
	fetchedAll := make([]string, 0, maxPage)
	pages, err = adapter.crawlThreadPages(context.Background(), ref,
		map[string]any{"options": map[string]any{"detailCommentPageLimit": 0}}, fakePagerFetch(t, maxPage, &fetchedAll))
	if err != nil {
		t.Fatalf("crawl pages: %v", err)
	}
	if len(fetchedAll) != maxPage || len(pages) != maxPage {
		t.Fatalf("limit=0 expected %d fetches, got %d / %d", maxPage, len(fetchedAll), len(pages))
	}
}

// 评论页夹在两章中间时不能截断：第 1、2 页是评论，第 3 页楼主接着发章节，必须继续翻。
func TestCrawlThreadPagesKeepsPagingWhenAuthorPostsLater(t *testing.T) {
	const maxPage = 6
	adapter := New()
	ref := model.DetailRef{
		SiteCode: SiteCode, SourceID: "200",
		SourceURL: "https://sis001.com/forum/thread-200-1-1.html",
		Title:     "【评论页测试】第1章", ForumID: "322", ForumName: "文学作者区",
	}
	fetched := make([]string, 0, maxPage)
	fetch := func(_ context.Context, rawURL string) (string, error) {
		fetched = append(fetched, rawURL)
		pageNo := 1
		if match := threadPageRe.FindStringSubmatch(rawURL); match != nil {
			pageNo = atoi(match[2])
		}
		body := strings.Repeat("这一页是楼主续写的正文内容。", 200)
		switch pageNo {
		case 1:
			return pagerPageHTML(1, maxPage, pagerFloorHTML("1", "楼主", "1", body)), nil
		case 2:
			return pagerCommentPageHTML(2, maxPage), nil
		case 3:
			return pagerPageHTML(3, maxPage, pagerFloorHTML("1", "楼主", "3", body)), nil
		default:
			return pagerCommentPageHTML(pageNo, maxPage), nil
		}
	}
	pages, err := adapter.crawlThreadPages(context.Background(), ref, map[string]any{}, fetch)
	if err != nil {
		t.Fatalf("crawl pages: %v", err)
	}
	// 第 1 页正文、第 2 页评论（streak=1）、第 3 页楼主楼层把 streak 清零、第 4/5 页评论后停。
	if len(fetched) != 5 {
		t.Fatalf("should keep paging after a single comment page, fetches=%d: %#v", len(fetched), fetched)
	}
	if len(pages) != 4 {
		t.Fatalf("expected 4 kept pages, got %d", len(pages))
	}
}

// 参数来源：任务 options 覆盖站点参数，站点参数覆盖默认值；空串 / 非数字不能把默认值打成 0。
func TestDetailCommentPageLimitPrecedence(t *testing.T) {
	adapter := New()
	cases := []struct {
		name    string
		request map[string]any
		want    int
	}{
		{"默认值", map[string]any{}, defaultDetailCommentPageLimit},
		{"任务 options", map[string]any{"options": map[string]any{"detailCommentPageLimit": 1}}, 1},
		{"站点参数", map[string]any{"_site_options": map[string]any{"detailCommentPageLimit": 0}}, 0},
		{"任务覆盖站点", map[string]any{
			"options":       map[string]any{"detailCommentPageLimit": 3},
			"_site_options": map[string]any{"detailCommentPageLimit": 1},
		}, 3},
		{"站点参数 JSON 数字", map[string]any{"_site_options": map[string]any{"detailCommentPageLimit": float64(4)}}, 4},
		{"站点参数字符串", map[string]any{"_site_options": map[string]any{"detailCommentPageLimit": " 5 "}}, 5},
		{"任务空串回退站点", map[string]any{
			"options":       map[string]any{"detailCommentPageLimit": ""},
			"_site_options": map[string]any{"detailCommentPageLimit": 1},
		}, 1},
		{"任务负数回退默认", map[string]any{"options": map[string]any{"detailCommentPageLimit": -1}}, defaultDetailCommentPageLimit},
		{"非数字回退默认", map[string]any{"options": map[string]any{"detailCommentPageLimit": "abc"}}, defaultDetailCommentPageLimit},
	}
	for _, tc := range cases {
		if got := adapter.DetailCommentPageLimit(tc.request); got != tc.want {
			t.Fatalf("%s: got %d, want %d", tc.name, got, tc.want)
		}
	}
}
