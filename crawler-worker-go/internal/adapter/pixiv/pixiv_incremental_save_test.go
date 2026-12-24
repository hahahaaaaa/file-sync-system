package pixiv

import (
	"context"
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"net/url"
	"strings"
	"sync"
	"testing"

	"file-sync-system/crawler-worker-go/internal/model"
)

func TestPixivAgeRestrictionDoesNotSetPornRate(t *testing.T) {
	for _, rating := range []int{0, 1, 2} {
		details := []novelDetail{{ID: "123", XRestrict: rating}}
		book := buildPixivArticle(context.Background(), nil, model.DetailRef{}, "", true, details, false)
		data, err := json.Marshal(book)
		if err != nil || book.Metadata["xRestrict"] != rating || len(book.Chapters) != 1 || strings.Contains(string(data), "pornRate") {
			t.Fatalf("unexpected Pixiv metadata for xRestrict=%d: %s (%v)", rating, data, err)
		}
	}
}

// pixiv 必须「抓一章、存一章」：每抓完一章立刻调用 _save_chapter 落库，
// 不能整本抓完再统一保存；封面只随首章上传一次。
func TestParseDetailSavesEachChapterAsSoonAsItIsFetched(t *testing.T) {
	var mu sync.Mutex
	var fetched []string
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if strings.Contains(r.URL.Path, "series_content") {
			endpoint := "http://" + r.Host
			w.Header().Set("Content-Type", "application/json")
			_, _ = fmt.Fprintf(w, `{"error":false,"body":{"page":{"seriesContents":[{"id":"101","title":"第一话","series":{"contentOrder":1}},{"id":"102","title":"第二话","series":{"contentOrder":2}}]},"thumbnails":{"novel":[{"id":"101","url":"%s/cover.jpg"},{"id":"102","url":"%s/cover.jpg"}]}}}`,
				endpoint, endpoint)
			return
		}
		if strings.HasSuffix(r.URL.Path, ".jpg") {
			w.Header().Set("Content-Type", "image/jpeg")
			_, _ = w.Write([]byte{0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10, 'J', 'F', 'I', 'F', 0x00, 0x01, 0xFF, 0xD9})
			return
		}
		id := r.URL.Query().Get("id")
		mu.Lock()
		fetched = append(fetched, id)
		fetchedCount := len(fetched)
		mu.Unlock()
		w.Header().Set("Content-Type", "application/json")
		_, _ = fmt.Fprintf(w, `{"error":false,"body":{"id":"%s","title":"第 %s 话","userName":"作者","content":"正文 %s","description":"正常简介","coverUrl":"http://%s/cover.jpg","xRestrict":0}}`,
			id, id, id, r.Host)
		if fetchedCount < 0 {
			t.Fatal("unreachable")
		}
	}))
	defer server.Close()
	overrideBaseURL(t, server.URL)

	ref := model.DetailRef{
		SiteCode:    SiteCode,
		SourceID:    "series-1",
		SourceURL:   seriesURL("1"),
		ChapterRefs: []model.DetailRef{{SourceID: "101", ChapterNo: 1}, {SourceID: "102", ChapterNo: 2}},
		SeriesKey:   "1",
	}

	var order []string
	var coverBytes []int
	request := map[string]any{
		"_http_cookie": "PHPSESSID=test",
		"_save_chapter": func(article model.Article, chapter model.Chapter) error {
			mu.Lock()
			defer mu.Unlock()
			order = append(order, chapter.SourceID)
		if article.WordCount != 0 {
			t.Errorf("逐章保存不应上报首章字数作为全书字数: %d", article.WordCount)
		}
			coverBytes = append(coverBytes, len(article.CoverBase64))
			if len(fetched) == 0 {
				t.Error("保存章节时必须已经抓取过章节详情")
			}
			return nil
		},
	}

	articles, err := New().ParseDetail(context.Background(), nil, ref, request)
	if err != nil {
		t.Fatalf("ParseDetail() error = %v", err)
	}
	if strings.Join(order, ",") != "101,102" {
		t.Fatalf("应按序逐章保存，实际 saved=%v", order)
	}
	if len(coverBytes) != 2 || coverBytes[0] == 0 || coverBytes[1] != 0 {
		t.Fatalf("封面只能随首章上传一次，实际封面长度=%v", coverBytes)
	}
	if len(articles) != 1 || len(articles[0].Chapters) != 0 {
		t.Fatalf("逐章落库后不应再返回整本正文，实际 %#v", articles)
	}
}

func TestSeriesSkipsReadyBeforeRequestAndPreservesPosition(t *testing.T) {
	var fetched []string
	var mu sync.Mutex
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		id := strings.TrimPrefix(r.URL.Path, "/ajax/novel/")
		if id == "101" || id == "102" {
			mu.Lock()
			fetched = append(fetched, id)
			mu.Unlock()
			_, _ = fmt.Fprintf(w, `{"error":false,"body":{"id":"%s","title":"新章节","userName":"作者","content":"正文"}}`, id)
			return
		}
		http.NotFound(w, r)
	}))
	defer server.Close()
	overrideBaseURL(t, server.URL)
	ref := model.DetailRef{SiteCode: SiteCode, SourceID: "series-1", Title: "系列",
		ChapterRefs: []model.DetailRef{{SourceID: "101"}, {SourceID: "102"}}}
	ready := map[string]bool{"101": true}
	var saved []model.Chapter
	request := map[string]any{
		"_http_cookie":    "PHPSESSID=test",
		"_ready_chapters": func(string, string, string) map[string]bool { return ready },
		"_save_chapter": func(_ model.Article, chapter model.Chapter) error {
			saved = append(saved, chapter)
			return nil
		},
	}
	if _, err := New().ParseDetail(context.Background(), nil, ref, request); err != nil {
		t.Fatal(err)
	}
	ready["102"] = true
	if articles, err := New().ParseDetail(context.Background(), nil, ref, request); err != nil || len(articles) != 0 {
		t.Fatalf("全命中不应产生空书: %v %v", articles, err)
	}
	mu.Lock()
	defer mu.Unlock()
	if strings.Join(fetched, ",") != "102" || len(saved) != 1 || saved[0].ChapterNo != 2 {
		t.Fatalf("fetched=%v saved=%v", fetched, saved)
	}
}

// 没有回调（单测/兜底路径）时保持旧行为：整本返回给 pipeline 统一保存。
func TestParseDetailFallsBackToWholeArticleWithoutSaveHook(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if strings.Contains(r.URL.Path, "series_content") {
			w.Header().Set("Content-Type", "application/json")
			_, _ = w.Write([]byte(`{"error":false,"body":{"page":{"seriesContents":[{"id":"101","title":"第一话","series":{"contentOrder":1}},{"id":"102","title":"第二话","series":{"contentOrder":2}}]}}}`))
			return
		}
		id := r.URL.Query().Get("id")
		w.Header().Set("Content-Type", "application/json")
		_, _ = fmt.Fprintf(w, `{"error":false,"body":{"id":"%s","title":"第 %s 话","userName":"作者","content":"正文 %s","description":"正常简介","xRestrict":0}}`, id, id, id)
	}))
	defer server.Close()
	overrideBaseURL(t, server.URL)

	ref := model.DetailRef{
		SiteCode:    SiteCode,
		SourceID:    "series-1",
		SourceURL:   seriesURL("1"),
		ChapterRefs: []model.DetailRef{{SourceID: "101", ChapterNo: 1}, {SourceID: "102", ChapterNo: 2}},
		SeriesKey:   "1",
	}
	articles, err := New().ParseDetail(context.Background(), nil, ref, map[string]any{"_http_cookie": "PHPSESSID=test"})
	if err != nil {
		t.Fatalf("ParseDetail() error = %v", err)
	}
	if len(articles) != 1 || len(articles[0].Chapters) != 2 {
		t.Fatalf("无 _save_chapter 时应整本返回两章，实际 %#v", articles)
	}
}

// 章节详情没有正式书名（标题只有标点）时整本跳过，不写占位标题进书库。
func TestParseDetailSkipsUntitledNovels(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		id := r.URL.Query().Get("id")
		w.Header().Set("Content-Type", "application/json")
		_, _ = fmt.Fprintf(w, `{"error":false,"body":{"id":"%s","title":". ","userName":"作者","content":"正文","description":"正常简介","xRestrict":0}}`, id)
	}))
	defer server.Close()
	overrideBaseURL(t, server.URL)

	saved := 0
	request := map[string]any{
		"_http_cookie": "PHPSESSID=test",
		"_save_chapter": func(article model.Article, chapter model.Chapter) error {
			saved++
			return nil
		},
	}
	ref := model.DetailRef{
		SiteCode:    SiteCode,
		SourceID:    "101",
		SourceURL:   showURL("101"),
		ChapterRefs: []model.DetailRef{{SourceID: "101", ChapterNo: 1}},
	}
	_, err := New().ParseDetail(context.Background(), nil, ref, request)
	skipErr, ok := err.(*SkipError)
	if !ok {
		t.Fatalf("没有正式书名的作品应返回 SkipError，实际 err=%v", err)
	}
	if skipErr.Reason != "untitled" {
		t.Fatalf("SkipError.Reason 应为 untitled，实际 %q", skipErr.Reason)
	}
	if saved != 0 {
		t.Fatalf("跳过的作品不应落库，实际 saved=%d", saved)
	}
}

// 列表里没有正式书名的作品在第一层过滤就丢掉，不进详情队列。
func TestBuildRefsDropsUntitledItems(t *testing.T) {
	refs, stats := New().buildRefs([]novelItem{
		{ID: "1", Title: ".", Language: "zh-cn", XRestrict: 0},
		{ID: "2", Title: "…", Language: "zh-cn", XRestrict: 0},
		{ID: "3", Title: "《.》", Language: "zh-cn", XRestrict: 0},
		{ID: "4", Title: "正经书名", Language: "zh-cn", XRestrict: 0},
	}, map[string]any{
		// 关掉语种/分级闸门，只验证「没有正式书名」这一层过滤。
		"_site_options": map[string]any{"requireSimplifiedChinese": false, "requireR18": false},
	})
	if len(refs) != 1 || refs[0].SourceID != "4" {
		t.Fatalf("只应保留有正式书名的作品，实际 %#v", refs)
	}
	if stats["untitled"] != 3 {
		t.Fatalf("应统计 3 条 untitled，实际 %#v", stats)
	}
}

func TestHasNovelTitle(t *testing.T) {
	cases := map[string]bool{
		".":         false,
		" ":         false,
		"《》":        false,
		"…":         false,
		"——":        false,
		"??":        false,
		"":          false,
		"无题":        true,
		"《无题》":      true,
		"Chapter 1": true,
		"1":         true,
	}
	for title, want := range cases {
		if got := hasNovelTitle(title); got != want {
			t.Fatalf("hasNovelTitle(%q) = %v, want %v", title, got, want)
		}
	}
}

// overrideBaseURL 把适配器的接口基址临时指向 httptest 服务，测试结束后恢复。
func overrideBaseURL(t *testing.T, base string) {
	t.Helper()
	parsed, err := url.Parse(base)
	if err != nil {
		t.Fatalf("httptest server url 解析失败: %v", err)
	}
	previous := baseURLOverride
	baseURLOverride = strings.TrimSuffix(parsed.String(), "/")
	t.Cleanup(func() { baseURLOverride = previous })
}
