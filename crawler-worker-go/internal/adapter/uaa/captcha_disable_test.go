package uaa

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"sync/atomic"
	"testing"
	"time"

	"file-sync-system/crawler-worker-go/internal/model"
)

// 需求：单账户触发 478 时，只停止该账户在账号池的调度，剩余采集用其他账户继续。
// 这里验证适配器层：撞 478 的账号被剔除，本章换号重试成功，其余章节继续。

func TestCaptchaOnOneAccountFallsBackToAnother(t *testing.T) {
	var freeCalls, memberCalls int32
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case uaaAPIIntroPath:
			_, _ = w.Write([]byte(`{"result":"success","code":0,"model":{"id":"n1","title":"书","authors":"作者"}}`))
		case uaaAPICatalogPath:
			_, _ = w.Write([]byte(`{"result":"success","code":0,"model":{"menus":[
				{"id":"c1","title":"会员章","sort":1,"type":1,"member":1,"limit":"VIP"}
			]}}`))
		case uaaAPIChapterPath:
			// 会员号 A 撞 478，会员号 B 正常返回正文
			switch r.Header.Get("token") {
			case "token-A":
				atomic.AddInt32(&memberCalls, 1)
				_, _ = w.Write([]byte(`{"result":"fail","code":478,"msg":"请输入验证码","model":null}`))
			case "token-B":
				atomic.AddInt32(&freeCalls, 1)
				lines := make([]string, 0, 30)
				for i := 0; i < 30; i++ {
					lines = append(lines, "正文内容足够长用于通过占位判定阈值避免被当成占位章节处理")
				}
				payload, _ := json.Marshal(map[string]any{
					"result": "success", "code": 0,
					"model": map[string]any{"id": "c1", "title": "会员章", "lines": lines},
				})
				_, _ = w.Write(payload)
			}
		}
	}))
	defer server.Close()

	client := &uaaAPIClient{
		base: server.URL, bootstrap: server.URL, httpClient: server.Client(),
		userID: "1001", viewID: "1001", usedViewIDs: map[string]bool{}, poolHarvested: true,
		token: "token-A", loginName: "memberA",
	}
	accountA := model.AccountItem{ID: 1, Label: "会员A", LoginName: "memberA", Password: "p", Member: true}
	accountB := model.AccountItem{ID: 2, Label: "会员B", LoginName: "memberB", Password: "p", Member: true}
	request := map[string]any{
		"_uaa_account":         accountA,
		"_uaa_account_id":      int64(1),
		"_uaa_account_label":   "会员A",
		"_uaa_member_accounts": []model.AccountItem{accountA, accountB},
		"_uaa_free_accounts":   []model.AccountItem{},
		// 测试里不要触发 1 秒章节节流与抖动，否则用例要跑半分钟。
		"_uaa_content_read_delay":        time.Duration(0),
		"_uaa_content_read_delay_jitter": time.Duration(0),
	}
	options := ParseDetailOptions{}
	saved := 0
	options.SaveChapter = func(parent model.Article, chapter model.Chapter) error { saved++; return nil }

	// 换号后 switchAccount 会清空 token 并重新登录；这里让共享 token 命中 B，
	// 避免测试真的走登录接口。B 的登录结果通过 loginPath 下发 token-B。
	uaaSharedToken.mu.Lock()
	uaaSharedToken.entries["memberB"] = tokenEntry{token: "token-B", userID: "1002"}
	uaaSharedToken.mu.Unlock()
	defer func() {
		uaaSharedToken.mu.Lock()
		delete(uaaSharedToken.entries, "memberB")
		uaaSharedToken.mu.Unlock()
	}()

	if _, err := (&Adapter{}).ParseDetailAPI(context.Background(),
		model.DetailRef{SiteCode: "uaa", SourceID: "n1"}, client, request, options); err != nil {
		t.Fatalf("单账号 478 不应让整本失败: %v", err)
	}
	if saved == 0 {
		t.Fatal("换号后应该采到正文")
	}
	if atomic.LoadInt32(&memberCalls) == 0 {
		t.Fatal("会员号 A 应该真的被请求过并撞 478")
	}
	if atomic.LoadInt32(&freeCalls) == 0 {
		t.Fatal("撞 478 后应该换到会员号 B 继续采集")
	}
	// A 必须已从候选池剔除
	for _, item := range request["_uaa_member_accounts"].([]model.AccountItem) {
		if item.ID == accountA.ID {
			t.Fatal("撞 478 的账号应从候选池剔除")
		}
	}
}

// 没有其他账号可用时：会员章跳过（不算整本失败），免费章才会把错误抛上去。
func TestCaptchaWithNoOtherAccountSkipsMemberChapter(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case uaaAPIIntroPath:
			_, _ = w.Write([]byte(`{"result":"success","code":0,"model":{"id":"n1","title":"书"}}`))
		case uaaAPICatalogPath:
			_, _ = w.Write([]byte(`{"result":"success","code":0,"model":{"menus":[
				{"id":"c1","title":"会员章","sort":1,"type":1,"member":1,"limit":"VIP"}
			]}}`))
		case uaaAPIChapterPath:
			_, _ = w.Write([]byte(`{"result":"fail","code":478,"msg":"请输入验证码","model":null}`))
		}
	}))
	defer server.Close()

	client := &uaaAPIClient{
		base: server.URL, bootstrap: server.URL, httpClient: server.Client(),
		userID: "1001", viewID: "1001", usedViewIDs: map[string]bool{}, poolHarvested: true,
		token: "token-A", loginName: "memberA",
	}
	accountA := model.AccountItem{ID: 1, Label: "会员A", LoginName: "memberA", Password: "p", Member: true}
	request := map[string]any{
		"_uaa_account":         accountA,
		"_uaa_account_id":      int64(1),
		"_uaa_member_accounts": []model.AccountItem{accountA},
		"_uaa_free_accounts":   []model.AccountItem{},
		"_uaa_content_read_delay":        time.Duration(0),
		"_uaa_content_read_delay_jitter": time.Duration(0),
	}
	options := ParseDetailOptions{}
	options.SaveChapter = func(parent model.Article, chapter model.Chapter) error { return nil }

	articles, err := (&Adapter{}).ParseDetailAPI(context.Background(),
		model.DetailRef{SiteCode: "uaa", SourceID: "n1"}, client, request, options)
	if err != nil {
		t.Fatalf("唯一的会员号撞 478 时，整本不应失败（会员章跳过即可）: %v", err)
	}
	if len(articles) == 0 {
		t.Fatal("应返回整本结果")
	}
	if skipped, ok := articles[0].Metadata["uaaMemberChaptersSkipped"].(int); !ok || skipped != 1 {
		t.Fatalf("应记录 1 章会员章被跳过，实际: %v", articles[0].Metadata["uaaMemberChaptersSkipped"])
	}
}

// 目录/简介撞到 478 时不得被当成「需人工提交验证码」：478 只与取正文有关。
func TestCatalog478IsNotTreatedAsCaptchaGate(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == uaaAPICatalogPath {
			_, _ = w.Write([]byte(`{"result":"fail","code":478,"msg":"请输入验证码","model":null}`))
			return
		}
		_, _ = w.Write([]byte(`{"result":"success","code":0,"model":null}`))
	}))
	defer server.Close()

	client := &uaaAPIClient{
		base: server.URL, bootstrap: server.URL, httpClient: server.Client(),
		userID: "1001", viewID: "1001", usedViewIDs: map[string]bool{}, poolHarvested: true,
		token: "t", loginName: "u",
	}
	_, err := client.chapters(context.Background(), "n1")
	if err == nil {
		t.Fatal("目录返回 478 时应报错")
	}
	if IsCaptchaRequired(err) {
		t.Fatalf("目录的 478 不应被当作账号验证码闸门: %v", err)
	}
}
