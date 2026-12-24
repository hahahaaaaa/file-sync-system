package uaa

import (
	"context"
	"errors"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync/atomic"
	"testing"
	"time"

	"file-sync-system/crawler-worker-go/internal/model"
)

// 回归：2026-12-02 生产事故——会员号额度用尽后任务被暂停，提示「所有 UAA 账号今日额度已用尽」，
// 实际免费账户还有额度却从未被尝试。
//
// 根因：换号只在「当前账号所属的池」里挑，会员池试完就放弃。
// 2026-12-09 更新：会员章额度用尽要**暂停任务**（不再逐章跳过、继续下一本），
// 但暂停前已经入库的免费章必须保留，不能被回滚或丢弃。
func TestMemberQuotaExhaustedKeepsSavedFreeChapterThenPauses(t *testing.T) {
	var chapterCalls int32
	var resumed atomic.Bool
	var request map[string]any
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		switch r.URL.Path {
		case uaaAPIIntroPath:
			_, _ = w.Write([]byte(`{"result":"success","code":0,"model":{"id":"n1","title":"书","authors":"作者"}}`))
		case uaaAPICatalogPath:
			// 两章：第一章免费（member=0），第二章会员（member=1）
			_, _ = w.Write([]byte(`{"result":"success","code":0,"model":{"menus":[
				{"id":"c1","title":"免费章","sort":1,"type":1,"member":0,"limit":"游客"},
				{"id":"c2","title":"会员章","sort":2,"type":1,"member":1,"limit":"VIP"}
			]}}`))
		case uaaAPIChapterPath:
			atomic.AddInt32(&chapterCalls, 1)
			if resumed.Load() {
				if r.URL.Query().Get("id") != "c2" {
					t.Error("恢复时重复请求了已有正文的章节")
				}
				body := strings.Repeat("会员章节补采正文内容", 80)
				_, _ = w.Write([]byte(`{"result":"success","code":0,"model":{"id":"c2","title":"会员章","lines":["` + body + `"]}}`))
				return
			}
			t.Logf("chapter request id=%q account=%v", r.URL.Query().Get("id"), request["_uaa_account_label"])
			if r.URL.Query().Get("id") == "c2" {
				// 会员章：会员号额度已用尽时根本不该发请求（配额在 reserve 阶段就被拦下）；
				// 万一漏了，这里也返回 478 让测试暴露问题。
				t.Errorf("会员章不该被请求（会员号已无额度、免费号无权限）")
				_, _ = w.Write([]byte(`{"result":"fail","code":478,"msg":"请输入验证码","model":null}`))
				return
			}
			body := strings.Repeat("正文内容足够长用于通过占位判定阈值避免被当成占位章节处理", 20)
			_, _ = w.Write([]byte(`{"result":"success","code":0,"model":{"id":"c1","title":"免费章","lines":["` + body + `"]}}`))
		default:
			t.Errorf("unexpected path: %s", r.URL.Path)
			_, _ = w.Write([]byte(`{"result":"success","code":0,"model":null}`))
		}
	}))
	defer server.Close()

	// userID/viewID 必须显式设置：否则 nextPoolViewID 会去评论区采集 viewId 池，
	// 那个请求会让测试失真（还会因 mock 未覆盖慢慢重试）。
	newTestClient := func() *uaaAPIClient {
		return &uaaAPIClient{
			base: server.URL, bootstrap: server.URL, httpClient: server.Client(),
			userID: "1001", viewID: "1001", usedViewIDs: map[string]bool{}, poolHarvested: true,
		}
	}
	client := newTestClient()
	// 会员池里还有一个会员号（真实场景：后端返回了它，但今天额度已用完）。
	memberAccount := model.AccountItem{ID: 2, Label: "会员号", LoginName: "member", Password: "p", Member: true}
	request = map[string]any{
		"_uaa_account": model.AccountItem{ID: 1, Label: "免费号", LoginName: "free", Password: "p", Member: false},
		"_uaa_free_accounts":   []model.AccountItem{{ID: 1, Label: "免费号", LoginName: "free", Password: "p"}},
		"_uaa_member_accounts": []model.AccountItem{memberAccount},
		// 测试里不要触发 1 秒章节节流与抖动，否则用例要跑半分钟。
		"_uaa_content_read_delay":        time.Duration(0),
		"_uaa_content_read_delay_jitter": time.Duration(0),
	}
	options := ParseDetailOptions{}
	saved := 0
	options.SaveChapter = func(parent model.Article, chapter model.Chapter) error {
		saved++
		return nil
	}
	// 关键：会员号的额度预留返回「今日已用尽」，免费号正常放行。
	options.ReserveChapter = func(ctx context.Context) error {
		if current, ok := request["_uaa_account"].(model.AccountItem); ok && current.Member {
			return ErrDailyQuotaExhausted
		}
		return nil
	}

	articles, err := (&Adapter{}).ParseDetailAPI(context.Background(),
		model.DetailRef{SiteCode: "uaa", SourceID: "n1"}, client, request, options)
	// 会员章额度用尽时：本书先把免费章采完并正常入库，再留下「暂停任务」标记，
	// 由 pipeline 停任务（不再进入下一本）。
	if err != nil {
		t.Fatalf("混合书不应整本失败: %v", err)
	}
	if len(articles) == 0 {
		t.Fatal("应该返回整本结果")
	}
	if saved == 0 {
		t.Fatal("免费章应该被保存下来")
	}
	if atomic.LoadInt32(&chapterCalls) == 0 {
		t.Fatal("免费章应该真的请求过 UAA")
	}
	if message := TakeMemberQuotaPause(request); message == "" {
		t.Fatal("会员章因额度没采到时必须留下暂停标记")
	}
	if _, ok := articles[0].Metadata["uaaMemberChaptersSkipped"]; ok {
		t.Fatal("待补采的会员章节不能计为跳过")
	}

	// 次日重新领取任务，目录未变化，已有正文集合只含第一章。
	resumed.Store(true)
	client = newTestClient()
	request = map[string]any{
		"_uaa_account":                   memberAccount,
		"_uaa_member_accounts":           []model.AccountItem{memberAccount},
		"_uaa_content_read_delay":        time.Duration(0),
		"_uaa_content_read_delay_jitter": time.Duration(0),
	}
	options.ReadyChapters = func(string, string, string) map[string]bool { return map[string]bool{"c1": true} }
	options.ReserveChapter = func(context.Context) error { return nil }
	before := atomic.LoadInt32(&chapterCalls)
	saved = 0
	_, err = (&Adapter{}).ParseDetailAPI(context.Background(),
		model.DetailRef{SiteCode: "uaa", SourceID: "n1"}, client, request, options)
	if err != nil || saved != 1 || atomic.LoadInt32(&chapterCalls)-before != 1 || TakeMemberQuotaPause(request) != "" {
		t.Fatalf("恢复后应只补采一个会员章，saved=%d err=%v", saved, err)
	}
}

// pruneMemberAccounts 去掉用尽的会员号后，会员池立刻为空，选号不会再选中它。
func TestPruneMemberAccountsRemovesExhausted(t *testing.T) {
	request := map[string]any{
		"_uaa_member_accounts": []model.AccountItem{
			{ID: 7, Label: "会员A", Member: true},
			{ID: 8, Label: "会员B", Member: true},
		},
		"_uaa_free_accounts": []model.AccountItem{{ID: 9, Label: "免费C"}},
	}
	pruneMemberAccounts(request, 7)

	members, _ := request["_uaa_member_accounts"].([]model.AccountItem)
	if len(members) != 1 || members[0].ID != 8 {
		t.Fatalf("应只剩会员B，实际: %+v", members)
	}
	got, ok := selectAccount(request, false, nil)
	if !ok || got.ID != 8 {
		t.Fatalf("会员池选号应跳过 A，实际: %+v ok=%t", got, ok)
	}
}

// dailyQuotaPauseMessage 不能谎报「全部账号已用尽」：还有未尝试的免费号时必须说明。
// （该函数在 pipeline 包，见 pipeline_test.go 的 TestAnyNextAccountFallsBackToFreePool）
func TestDailyQuotaErrorStillRecognizable(t *testing.T) {
	if !IsDailyQuotaError(ErrDailyQuotaExhausted) {
		t.Fatal("额度用尽错误应可识别")
	}
	if IsDailyQuotaError(errors.New("other")) {
		t.Fatal("其它错误不应被当成额度用尽")
	}
}
