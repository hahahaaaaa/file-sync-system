package uaa

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"sync"
	"testing"
	"time"

	"file-sync-system/crawler-worker-go/internal/model"
)

// 需求：单账号撞 478 时，**只重试触发的那一章**，换号成功后继续往下采，
// 不整本重来（前面的章节不该被重复请求）。
//
// 场景：3 章，会员号 A 在「第 2 章」撞 478；会员号 B 正常。
// 期望：c1/c2/c3 全部入库；c1 只请求 1 次（证明没整本重来）；c2 请求 2 次（A 失败 + B 成功）；
// c3 在 c2 之后继续采；A 被剔除。

func TestCaptchaRetriesOnlyTheFailingChapter(t *testing.T) {
	var mu sync.Mutex
	callsByChapter := map[string]int{}
	record := func(chapter string) {
		mu.Lock()
		callsByChapter[chapter]++
		mu.Unlock()
	}
	callsOf := func(chapter string) int {
		mu.Lock()
		defer mu.Unlock()
		return callsByChapter[chapter]
	}

	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case uaaAPIIntroPath:
			_, _ = w.Write([]byte(`{"result":"success","code":0,"model":{"id":"n1","title":"书","authors":"作者"}}`))
		case uaaAPICatalogPath:
			_, _ = w.Write([]byte(`{"result":"success","code":0,"model":{"menus":[
				{"id":"c1","title":"会员章1","sort":1,"type":1,"member":1,"limit":"VIP"},
				{"id":"c2","title":"会员章2","sort":2,"type":1,"member":1,"limit":"VIP"},
				{"id":"c3","title":"会员章3","sort":3,"type":1,"member":1,"limit":"VIP"}
			]}}`))
		case uaaAPIChapterPath:
			chapter := r.URL.Query().Get("id")
			record(chapter)
			// 会员号 A 只在第 2 章撞 478，其余章节正常
			if r.Header.Get("token") == "token-A" && chapter == "c2" {
				_, _ = w.Write([]byte(`{"result":"fail","code":478,"msg":"请输入验证码","model":null}`))
				return
			}
			lines := make([]string, 0, 30)
			for i := 0; i < 30; i++ {
				lines = append(lines, "正文内容足够长用于通过占位判定阈值避免被当成占位章节处理")
			}
			payload, _ := json.Marshal(map[string]any{
				"result": "success", "code": 0,
				"model": map[string]any{"id": chapter, "title": "章", "lines": lines},
			})
			_, _ = w.Write(payload)
		}
	}))
	defer server.Close()

	accountA := model.AccountItem{ID: 1, Label: "会员A", LoginName: "memberA", Password: "p", Member: true}
	accountB := model.AccountItem{ID: 2, Label: "会员B", LoginName: "memberB", Password: "p", Member: true}
	client := &uaaAPIClient{
		base: server.URL, bootstrap: server.URL, httpClient: server.Client(),
		userID: "1001", viewID: "1001", usedViewIDs: map[string]bool{}, poolHarvested: true,
		token: "token-A", loginName: "memberA",
	}
	request := map[string]any{
		"_uaa_account":                   accountA,
		"_uaa_account_id":                int64(1),
		"_uaa_account_label":             "会员A",
		"_uaa_member_accounts":           []model.AccountItem{accountA, accountB},
		"_uaa_free_accounts":             []model.AccountItem{},
		"_uaa_content_read_delay":        time.Duration(0),
		"_uaa_content_read_delay_jitter": time.Duration(0),
	}
	options := ParseDetailOptions{}
	var savedChapters []string
	options.SaveChapter = func(parent model.Article, chapter model.Chapter) error {
		savedChapters = append(savedChapters, chapter.SourceID)
		return nil
	}

	// B 的登录结果由共享 token 直接给出，避免测试真的走登录接口
	uaaSharedToken.mu.Lock()
	uaaSharedToken.entries["memberB"] = tokenEntry{token: "token-B", userID: "1002"}
	uaaSharedToken.mu.Unlock()
	defer func() {
		uaaSharedToken.mu.Lock()
		delete(uaaSharedToken.entries, "memberB")
		uaaSharedToken.mu.Unlock()
	}()

	articles, err := (&Adapter{}).ParseDetailAPI(context.Background(),
		model.DetailRef{SiteCode: "uaa", SourceID: "n1"}, client, request, options)
	if err != nil {
		t.Fatalf("单章 478 不应让整本失败: %v", err)
	}
	if len(articles) == 0 {
		t.Fatal("应返回整本结果")
	}

	if len(savedChapters) != 3 {
		t.Fatalf("三章都应入库，实际: %v", savedChapters)
	}
	// c1 只请求一次：证明没有整本重来
	if n := callsOf("c1"); n != 1 {
		t.Fatalf("c1 不应被重复请求（说明整本重来了），实际请求 %d 次", n)
	}
	// c2 请求两次：第一次 A 撞 478，第二次 B 成功
	if n := callsOf("c2"); n != 2 {
		t.Fatalf("c2 应换号重试一次（共 2 次），实际 %d 次", n)
	}
	// c3 在 c2 之后继续采，且只请求一次
	if n := callsOf("c3"); n != 1 {
		t.Fatalf("c3 应继续采集且只请求一次，实际 %d 次", n)
	}
	// A 必须已从候选池剔除
	for _, item := range request["_uaa_member_accounts"].([]model.AccountItem) {
		if item.ID == accountA.ID {
			t.Fatal("撞 478 的账号 A 应从候选池剔除")
		}
	}
}
