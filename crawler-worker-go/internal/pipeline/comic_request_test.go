package pipeline

import "testing"

func TestComicOnlyChapterIDsTrimsAndSkipsBlank(t *testing.T) {
	request := map[string]any{
		"options": map[string]any{
			"comicChapterIds": []any{" 1001 ", "", "1002", nil},
		},
	}
	ids := comicOnlyChapterIDs(request)
	if len(ids) != 2 || ids[0] != "1001" || ids[1] != "1002" {
		t.Fatalf("comicOnlyChapterIDs() = %v, want [1001 1002]", ids)
	}
	if got := comicOnlyChapterIDs(map[string]any{}); got != nil {
		t.Fatalf("没有白名单时应返回 nil（= 全量抓话），实际 %v", got)
	}
	if got := comicOnlyChapterIDs(map[string]any{"options": map[string]any{"comicChapterIds": []any{}}}); len(got) != 0 {
		t.Fatalf("空白名单应返回空切片，实际 %v", got)
	}
}

func TestComicRequestWithIDOverridesScopeAndOptions(t *testing.T) {
	clientCache := new(int)
	request := map[string]any{
		"site":        "uaa",
		"taskType":    "crawl_list",
		"contentType": "comic",
		"scope": map[string]any{
			"startUrl": "https://www.uaa.com",
			"maxPages": 2,
		},
		"options": map[string]any{
			"uaaApiOnly": true,
			"comicId":    "",
			"_client":    clientCache,
		},
	}

	cloned := comicRequestWithID(request, "1126286141063041024")

	scope, _ := cloned["scope"].(map[string]any)
	if got := scope["startUrl"]; got != "https://www.uaa.com/comic/1126286141063041024" {
		t.Fatalf("scope.startUrl = %v, want comic url", got)
	}
	if got := scope["maxPages"]; got != 2 {
		t.Fatalf("scope.maxPages = %v, want 2（列表页上限要原样保留）", got)
	}
	options, _ := cloned["options"].(map[string]any)
	if got := options["comicId"]; got != "1126286141063041024" {
		t.Fatalf("options.comicId = %v, want comic id", got)
	}
	if options["_client"] != clientCache {
		t.Fatalf("API 客户端缓存必须复用，不能为每本漫画重建")
	}

	// 原请求不能被污染：列表里第一本的作品 ID 不能覆盖后续每一本。
	originalScope, _ := request["scope"].(map[string]any)
	if got := originalScope["startUrl"]; got != "https://www.uaa.com" {
		t.Fatalf("原始请求被改写: scope.startUrl = %v", got)
	}
	originalOptions, _ := request["options"].(map[string]any)
	if got := originalOptions["comicId"]; got != "" {
		t.Fatalf("原始请求被改写: options.comicId = %v", got)
	}
}
