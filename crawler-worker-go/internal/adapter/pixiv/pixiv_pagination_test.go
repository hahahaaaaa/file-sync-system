package pixiv

import (
	"context"
	"fmt"
	"strings"
	"testing"

	"file-sync-system/crawler-worker-go/internal/model"
)

// 构造 Pixiv 接口的标准外壳：{"error":false,"message":"","body": ...}。
func pixivEnvelope(body string) []byte {
	return []byte(`{"error":false,"message":"","body":` + body + `}`)
}

func newListBody(startID, count int, lastID string) []byte {
	items := make([]string, 0, count)
	for index := 0; index < count; index++ {
		id := startID - index
		items = append(items, fmt.Sprintf(
			`{"id":"%d","title":"作品%d","language":"zh-cn","xRestrict":1,"userName":"作者","seriesId":"0"}`,
			id, id))
	}
	return pixivEnvelope(fmt.Sprintf(`{"novels":[%s],"lastId":"%s"}`, strings.Join(items, ","), lastID))
}

func seriesBody(orders []int) []byte {
	items := make([]string, 0, len(orders))
	for _, order := range orders {
		items = append(items, fmt.Sprintf(
			`{"id":"%d","title":"第%d章","series":{"contentOrder":%d,"id":"16691229"}}`,
			900000+order, order, order))
	}
	return pixivEnvelope(fmt.Sprintf(`{"page":{"seriesContents":[%s]}}`, strings.Join(items, ",")))
}

func TestParseNovelListReadsLastId(t *testing.T) {
	items, lastPage, lastID, err := parseNovelList(newListBody(100, 2, "99"))
	if err != nil {
		t.Fatalf("parse: %v", err)
	}
	if len(items) != 2 || items[0].ID != "100" || items[1].ID != "99" {
		t.Fatalf("unexpected items: %#v", items)
	}
	if lastPage != 1 || lastID != "99" {
		t.Fatalf("unexpected cursor lastPage=%d lastId=%q", lastPage, lastID)
	}
}

func TestNewListPageBudget(t *testing.T) {
	cases := []struct {
		name    string
		request map[string]any
		want    int
	}{
		{"显式 maxPages", map[string]any{"scope": map[string]any{"maxPages": float64(5)}}, 5},
		{"未设置", map[string]any{"scope": map[string]any{}}, 1},
		{"maxPages=0 即全部", map[string]any{"scope": map[string]any{"maxPages": float64(0)}}, MaxNewPages},
		{"fetchAllListPages", map[string]any{"options": map[string]any{"fetchAllListPages": true}}, MaxNewPages},
		{"超出上限", map[string]any{"scope": map[string]any{"maxPages": float64(999)}}, MaxNewPages},
	}
	for _, c := range cases {
		if got := newListPageBudget(c.request); got != c.want {
			t.Fatalf("%s: got %d want %d", c.name, got, c.want)
		}
	}
}

// 「最近更新」按 lastId 串行翻页：第二页用第一页返回的 lastId，拿不到新游标就停。
func TestCollectNewListItemsFollowsCursor(t *testing.T) {
	requested := make([]string, 0, 3)
	fetch := func(target string) ([]byte, error) {
		requested = append(requested, target)
		switch {
		case strings.Contains(target, "lastId=0&"):
			return newListBody(100, 20, "81"), nil
		case strings.Contains(target, "lastId=81&"):
			return newListBody(80, 5, ""), nil
		default:
			t.Fatalf("unexpected page request: %s", target)
			return nil, nil
		}
	}
	items, err := (&Adapter{}).collectNewListItems(context.Background(), 20, 5, 0, fetch)
	if err != nil {
		t.Fatalf("unexpected error: %v", err)
	}
	if len(items) != 25 {
		t.Fatalf("expected 25 items from 2 pages, got %d", len(items))
	}
	if len(requested) != 2 {
		t.Fatalf("expected 2 requests (cursor empty on last page), got %d: %#v", len(requested), requested)
	}
}

func TestCollectNewListItemsStopsAtPageBudget(t *testing.T) {
	fetches := 0
	fetch := func(target string) ([]byte, error) {
		fetches++
		return newListBody(1000-fetches*20, 20, fmt.Sprintf("%d", 1000-fetches*20-19)), nil
	}
	items, err := (&Adapter{}).collectNewListItems(context.Background(), 20, 3, 0, fetch)
	if err != nil {
		t.Fatalf("unexpected error: %v", err)
	}
	if fetches != 3 || len(items) != 60 {
		t.Fatalf("expected 3 pages / 60 items, got fetches=%d items=%d", fetches, len(items))
	}
}

// 首页抓取失败不能再被吞成「成功但没有内容」，必须把错误交给 pipeline 判失败。
func TestCollectNewListItemsFirstPageError(t *testing.T) {
	fetch := func(target string) ([]byte, error) {
		return nil, fmt.Errorf("proxy connect refused")
	}
	items, err := (&Adapter{}).collectNewListItems(context.Background(), 20, 5, 0, fetch)
	if err == nil {
		t.Fatalf("expected error for first page failure, got items=%d", len(items))
	}
	if items != nil {
		t.Fatalf("expected nil items on first page failure, got %d", len(items))
	}
}

// 系列目录按 last_order 游标翻页：接口倒序返回，用当前页最小 order 继续，不足一页即完整。
func TestFetchSeriesItemsPaginatesByLastOrder(t *testing.T) {
	orders := make([]int, 0, 30)
	for order := 230; order > 200; order-- {
		orders = append(orders, order)
	}
	next := make([]int, 0, 30)
	for order := 200; order > 170; order-- {
		next = append(next, order)
	}
	tail := []int{170, 169, 168}

	requested := make([]string, 0, 3)
	fetch := func(target string) ([]byte, error) {
		requested = append(requested, target)
		switch {
		case strings.Contains(target, "last_order=0&"):
			return seriesBody(orders), nil
		case strings.Contains(target, "last_order=201&"):
			return seriesBody(next), nil
		case strings.Contains(target, "last_order=171&"):
			return seriesBody(tail), nil
		default:
			t.Fatalf("unexpected series request: %s", target)
			return nil, nil
		}
	}
	items, complete, err := (&Adapter{}).fetchSeriesItems(context.Background(), "16691229", 30, 0, fetch)
	if err != nil {
		t.Fatalf("fetch series: %v", err)
	}
	if !complete {
		t.Fatal("expected complete catalog")
	}
	if len(items) != 63 {
		t.Fatalf("expected 63 chapters, got %d", len(items))
	}
	if items[len(items)-1].Order != 168 {
		t.Fatalf("expected oldest chapter last, got order=%d", items[len(items)-1].Order)
	}
	if len(requested) != 3 {
		t.Fatalf("expected 3 requests, got %d: %#v", len(requested), requested)
	}
}

func TestFetchSeriesItemsStopsWithoutProgress(t *testing.T) {
	fetch := func(target string) ([]byte, error) {
		// 接口异常地一直返回同一页：不能死循环。
		return seriesBody([]int{5, 4, 3}), nil
	}
	items, complete, err := (&Adapter{}).fetchSeriesItems(context.Background(), "1", 3, 0, fetch)
	if err != nil {
		t.Fatalf("fetch series: %v", err)
	}
	if len(items) != 3 || !complete {
		t.Fatalf("expected 3 unique chapters and stop, got %d complete=%v", len(items), complete)
	}
}

func TestMergeChapterRefsDedupesAndSorts(t *testing.T) {
	catalog := []model.DetailRef{
		{SourceID: "300", ChapterNo: 3, SourceURL: showURL("300")},
		{SourceID: "100", ChapterNo: 1, SourceURL: showURL("100")},
		{SourceID: "200", ChapterNo: 2, SourceURL: showURL("200")},
	}
	listPage := []model.DetailRef{
		{SourceID: "300", ChapterNo: 3}, // 与目录重复，保留目录那条
		{SourceID: "400", ChapterNo: 4},
	}
	merged := mergeChapterRefs(catalog, listPage)
	if len(merged) != 4 {
		t.Fatalf("expected 4 unique chapters, got %d: %#v", len(merged), merged)
	}
	wantOrder := []string{"100", "200", "300", "400"}
	for index, want := range wantOrder {
		if merged[index].SourceID != want {
			t.Fatalf("chapter %d => %s, want %s", index, merged[index].SourceID, want)
		}
	}
	if merged[2].SourceURL == "" {
		t.Fatal("catalog entry should keep its source url")
	}
}
