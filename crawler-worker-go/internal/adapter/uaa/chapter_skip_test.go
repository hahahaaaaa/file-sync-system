package uaa

import (
	"context"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync/atomic"
	"testing"
	"time"

	"file-sync-system/crawler-worker-go/internal/model"
)

// 回归：2026-12-02 生产事故——额度用尽后界面仍显示「已处理 第N章」，让人误以为
// 系统在没有会员额度时还在抓会员章节。
//
// 真相：正文一条都没取（DB 里没有新章节、额度流水为 0），只是跳过分支复用了
// ChapterProgress，界面把它渲染成「已处理」。以下用例锁定修复后的行为契约。

// buildQuotaStub 构造一个 UAA 接口桩：目录 3 章（1 免费 + 2 会员），只允许免费章被请求。
func buildQuotaStub(t *testing.T, memberChapterRequested *int32) *httptest.Server {
	t.Helper()
	return httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		switch r.URL.Path {
		case uaaAPIIntroPath:
			_, _ = w.Write([]byte(`{"result":"success","code":0,"model":{"id":"n1","title":"书","authors":"作者"}}`))
		case uaaAPICatalogPath:
			_, _ = w.Write([]byte(`{"result":"success","code":0,"model":{"menus":[
				{"id":"c1","title":"免费章","sort":1,"type":1,"member":0,"limit":"游客"},
				{"id":"c2","title":"会员章A","sort":2,"type":1,"member":1,"limit":"VIP"},
				{"id":"c3","title":"会员章B","sort":3,"type":1,"member":1,"limit":"VIP"}
			]}}`))
		case uaaAPIChapterPath:
			id := r.URL.Query().Get("id")
			// 会员章在额度耗尽时不该被请求正文；这里计数并返回一段无害正文，
			// 不制造 478（否则会走 478 换号分支，干扰额度场景的断言）。
			if id != "c1" {
				atomic.AddInt32(memberChapterRequested, 1)
				_, _ = w.Write([]byte(`{"result":"success","code":0,"model":{"id":"` + id + `","title":"会员章","lines":["不该被取到"]}}`))
				return
			}
			body := strings.Repeat("正文内容足够长用于通过占位判定阈值避免被当成占位章节处理", 20)
			_, _ = w.Write([]byte(`{"result":"success","code":0,"model":{"id":"c1","title":"免费章","lines":["` + body + `"]}}`))
		default:
			_, _ = w.Write([]byte(`{"result":"success","code":0,"model":null}`))
		}
	}))
}

type skipEvent struct {
	reason string
	chapter string
}

// 额度耗尽时停在第一章缺失正文处，后面的章节不能上报进度。
func TestMemberQuotaExhaustedPausesAtFirstPendingChapter(t *testing.T) {
	var memberChapterRequested int32
	server := buildQuotaStub(t, &memberChapterRequested)
	defer server.Close()

	client := &uaaAPIClient{
		base: server.URL, bootstrap: server.URL, httpClient: server.Client(),
		userID: "1001", viewID: "1001", usedViewIDs: map[string]bool{}, poolHarvested: true,
	}
	request := map[string]any{
		"_uaa_account":                   model.AccountItem{ID: 1, Label: "免费号", LoginName: "free", Password: "p"},
		"_uaa_free_accounts":             []model.AccountItem{{ID: 1, Label: "免费号", LoginName: "free", Password: "p"}},
		"_uaa_member_accounts":           []model.AccountItem{{ID: 2, Label: "会员号", LoginName: "member", Password: "p", Member: true}},
		"_uaa_content_read_delay":        time.Duration(0),
		"_uaa_content_read_delay_jitter": time.Duration(0),
	}
	var progressTitles []string
	options := ParseDetailOptions{
		ChapterSkipped: func(_ model.DetailRef, _ string, _, _, _ int, title, reason string) {
			t.Errorf("额度暂停不应发跳过事件: %s %s", title, reason)
		},
		SaveChapter: func(parent model.Article, chapter model.Chapter) error { return nil },
		ReserveChapter: func(context.Context) error {
			if current, ok := request["_uaa_account"].(model.AccountItem); ok && current.Member {
				return ErrDailyQuotaExhausted
			}
			return nil
		},
		ChapterProgress: func(_ model.DetailRef, _ string, _, _, _ int, title string) {
			progressTitles = append(progressTitles, title)
		},
	}

	articles, err := (&Adapter{}).ParseDetailAPI(context.Background(),
		model.DetailRef{SiteCode: "uaa", SourceID: "n1"}, client, request, options)
	if err != nil {
		t.Fatalf("混合书应先把免费章采完再暂停，不应整本失败: %v", err)
	}
	if len(articles) == 0 {
		t.Fatal("应返回整本结果（免费章已入库）")
	}
	if message := TakeMemberQuotaPause(request); !strings.Contains(message, "1/3") || !strings.Contains(message, "第 2 章《会员章A》") {
		t.Fatalf("暂停位置不正确: %s", message)
	}
	if len(progressTitles) != 2 || progressTitles[0] != "" || progressTitles[1] != "免费章" {
		t.Fatalf("只应报告初始进度和第一章: %v", progressTitles)
	}
	// 会员章额度用尽后不该再发正文请求。
	if atomic.LoadInt32(&memberChapterRequested) != 0 {
		t.Fatalf("会员章被请求了 %d 次", memberChapterRequested)
	}
}

// 会员额度用尽后只在首个会员章尝试一次 reserve，立即留下暂停标记，
// 不能一章章撞到书尾（旧实现在额度耗尽后仍在逐章试 reserve）。
func TestMemberQuotaExhaustedStopsReserveCalls(t *testing.T) {
	var memberChapterRequested int32
	server := buildQuotaStub(t, &memberChapterRequested)
	defer server.Close()

	client := &uaaAPIClient{
		base: server.URL, bootstrap: server.URL, httpClient: server.Client(),
		userID: "1001", viewID: "1001", usedViewIDs: map[string]bool{}, poolHarvested: true,
	}
	request := map[string]any{
		"_uaa_account":                   model.AccountItem{ID: 1, Label: "免费号", LoginName: "free", Password: "p"},
		"_uaa_free_accounts":             []model.AccountItem{{ID: 1, Label: "免费号", LoginName: "free", Password: "p"}},
		"_uaa_member_accounts":           []model.AccountItem{{ID: 2, Label: "会员号", LoginName: "member", Password: "p", Member: true}},
		"_uaa_content_read_delay":        time.Duration(0),
		"_uaa_content_read_delay_jitter": time.Duration(0),
	}
	var memberReserveCalls int32
	options := ParseDetailOptions{
		SaveChapter: func(parent model.Article, chapter model.Chapter) error { return nil },
		ReserveChapter: func(context.Context) error {
			if current, ok := request["_uaa_account"].(model.AccountItem); ok && current.Member {
				atomic.AddInt32(&memberReserveCalls, 1)
				return ErrDailyQuotaExhausted
			}
			return nil
		},
	}

	_, err := (&Adapter{}).ParseDetailAPI(context.Background(),
		model.DetailRef{SiteCode: "uaa", SourceID: "n1"}, client, request, options)
	if err != nil {
		t.Fatalf("不应整本失败: %v", err)
	}
	if message := TakeMemberQuotaPause(request); message == "" {
		t.Fatal("应留下暂停标记")
	}
	// 第二个会员章尚未开始。
	if got := atomic.LoadInt32(&memberReserveCalls); got != 1 {
		t.Fatalf("会员额度用尽后不应再逐章 reserve，实际调用 %d 次（期望 1 次）", got)
	}
	if got := atomic.LoadInt32(&memberChapterRequested); got != 0 {
		t.Fatalf("会员章不应被请求，实际 %d 次", got)
	}
}

// 回归：2026-12-02 线上实测——会员池有 2 个号（小号3、小号5），
// 两个号今日额度都已用尽，但 worker 始终只用小号3逐章撞 reserve，
// 每章打印 quota_account，从不切到小号5、也从不进入整批跳过。
//
// 根因：切号条件只判断 `!current.Member`。当前号仍被标记为会员（只是额度用尽），
// 所以不会换号；而 pruneMemberAccounts 已经把该号从池里移除，导致池里剩下的号
// 永远选不到。
func TestSecondMemberAccountIsUsedAfterFirstExhausted(t *testing.T) {
	memberA := model.AccountItem{ID: 3, Label: "小号3", LoginName: "a", Password: "p", Member: true}
	memberB := model.AccountItem{ID: 5, Label: "小号5", LoginName: "b", Password: "p", Member: true}
	request := map[string]any{
		"_uaa_account":         memberA,
		"_uaa_account_id":      int64(3),
		"_uaa_member_accounts": []model.AccountItem{memberA, memberB},
	}

	// 第一个号耗尽后：标记 + prune，池里只剩小号5。
	markAccountQuotaExhausted(request, nil)

	usable := memberAccountsUsable(request)
	if len(usable) != 1 || usable[0].ID != 5 {
		t.Fatalf("耗尽小号3 后可用会员池应只剩小号5，实际 %+v", usable)
	}
	// 关键：当前账号仍「看起来是会员」，但已耗尽，必须允许切号。
	// 这正是线上每章重复撞小号3 的根因——切号条件只看 !current.Member。
	current := request["_uaa_account"].(model.AccountItem)
	needsSwitch := !current.Member || isAccountExhausted(request, current.ID) || current.CaptchaRequired
	if !needsSwitch {
		t.Fatal("当前会员号已耗尽时必须切换，否则会逐章重复撞同一个号")
	}

	// 两个号都耗尽后，会员池判空 → 应进入整批跳过。
	markAccountQuotaExhausted(map[string]any{}, nil) // 空 request 不应 panic
	request["_uaa_account"] = memberB
	request["_uaa_account_id"] = int64(5)
	markAccountQuotaExhausted(request, nil)
	if got := memberAccountsUsable(request); len(got) != 0 {
		t.Fatalf("两个会员号都耗尽后池应为空，实际 %+v", got)
	}
}

// P3：额度用尽标记按 request 隔离——两个任务的 request 互不影响。
func TestExhaustedAccountsAreIsolatedPerRequest(t *testing.T) {
	taskA := map[string]any{"_uaa_member_accounts": []model.AccountItem{{ID: 7, Label: "会员A", Member: true}}}
	taskB := map[string]any{"_uaa_member_accounts": []model.AccountItem{{ID: 7, Label: "会员A", Member: true}}}

	addExhaustedAccount(taskA, 7)

	if !isAccountExhausted(taskA, 7) {
		t.Fatal("任务 A 应记住账号 7 已用尽")
	}
	if isAccountExhausted(taskB, 7) {
		t.Fatal("任务 A 的额度标记不该串到任务 B（旧实现是进程级全局 map）")
	}
	if usable := memberAccountsUsable(taskB); len(usable) != 1 {
		t.Fatalf("任务 B 的会员池应仍可用，实际 %+v", usable)
	}

	// 复位后（换一本书/次日恢复额度）账号重新可用。
	ClearExhaustedAccounts(taskA)
	if isAccountExhausted(taskA, 7) {
		t.Fatal("ClearExhaustedAccounts 后标记应被清除")
	}
}

// 旧实现用全局 map + 无锁读写，多任务并发会 panic。这里做并发冒烟。
func TestExhaustedAccountsConcurrentAccessIsSafe(t *testing.T) {
	const workers = 16
	done := make(chan struct{}, workers)
	for i := 0; i < workers; i++ {
		go func(n int) {
			defer func() { done <- struct{}{} }()
			request := map[string]any{}
			for j := 0; j < 200; j++ {
				addExhaustedAccount(request, int64(j%5))
				_ = memberAccountsUsable(request)
			}
			_ = n
		}(i)
	}
	for i := 0; i < workers; i++ {
		<-done
	}
}

// 没有会员账号与「有会员号但全耗尽」要给不同原因，界面提示口径不同。
func TestNoMemberAccountVsQuotaAllAreDistinguished(t *testing.T) {
	var memberChapterRequested int32
	server := buildQuotaStub(t, &memberChapterRequested)
	defer server.Close()

	client := &uaaAPIClient{
		base: server.URL, bootstrap: server.URL, httpClient: server.Client(),
		userID: "1001", viewID: "1001", usedViewIDs: map[string]bool{}, poolHarvested: true,
	}
	// 场景一：任务只有免费号（没有会员池）。
	request := map[string]any{
		"_uaa_account":                   model.AccountItem{ID: 1, Label: "免费号", LoginName: "free", Password: "p"},
		"_uaa_free_accounts":             []model.AccountItem{{ID: 1, Label: "免费号", LoginName: "free", Password: "p"}},
		"_uaa_content_read_delay":        time.Duration(0),
		"_uaa_content_read_delay_jitter": time.Duration(0),
	}
	var skips []string
	options := ParseDetailOptions{
		SaveChapter: func(parent model.Article, chapter model.Chapter) error { return nil },
		ChapterSkipped: func(_ model.DetailRef, _ string, _, _, _ int, _, reason string) {
			skips = append(skips, reason)
		},
	}
	if _, err := (&Adapter{}).ParseDetailAPI(context.Background(),
		model.DetailRef{SiteCode: "uaa", SourceID: "n1"}, client, request, options); err != nil {
		t.Fatalf("不应失败: %v", err)
	}
	if len(skips) == 0 {
		t.Fatal("应有跳过事件")
	}
	for _, reason := range skips {
		if reason != SkipReasonNoMemberAccount {
			t.Fatalf("没有会员账号时应报 %q，实际 %q", SkipReasonNoMemberAccount, reason)
		}
	}
}
