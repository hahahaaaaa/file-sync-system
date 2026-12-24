package uaa

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"testing"
	"time"

	"file-sync-system/crawler-worker-go/internal/model"
)

// 需求（2026-12-09 问题 2）：采集/重试任务正式抓取前要先判
//   ① 这一章是不是会员章；② 会员账户今天还有没有额度。
// 不能「按账户顺序硬抓 → 额度用完跳过这一章 → 换下一个号抓下一章」。
//
// 本用例锁定：剩余额度为 0 的会员号在选号阶段就被跳过，不会对它发 reserve/正文请求，
// 会员章直接由下一个还有额度的会员号取到。

func newMemberChapterStub(t *testing.T, chapterIDs []string) (*httptest.Server, *int32) {
	t.Helper()
	var calls int32
	menus := make([]map[string]any, 0, len(chapterIDs))
	for index, id := range chapterIDs {
		menus = append(menus, map[string]any{
			"id": id, "title": "会员章", "sort": index + 1, "type": 1, "member": 1, "limit": "VIP",
		})
	}
	catalog, _ := json.Marshal(map[string]any{"menus": menus})
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		switch r.URL.Path {
		case uaaAPIIntroPath:
			_, _ = w.Write([]byte(`{"result":"success","code":0,"model":{"id":"n1","title":"书","authors":"作者"}}`))
		case uaaAPICatalogPath:
			_, _ = w.Write([]byte(`{"result":"success","code":0,"model":` + string(catalog) + `}`))
		case uaaAPIChapterPath:
			calls++
			body := strings.Repeat("正文内容足够长用于通过占位判定阈值避免被当成占位章节处理", 20)
			payload, _ := json.Marshal(map[string]any{
				"result": "success", "code": 0,
				"model": map[string]any{"id": r.URL.Query().Get("id"), "title": "章", "lines": []string{body}},
			})
			_, _ = w.Write(payload)
		default:
			_, _ = w.Write([]byte(`{"result":"success","code":0,"model":null}`))
		}
	}))
	return server, &calls
}

func TestExhaustedMemberAccountSkippedBeforeFetch(t *testing.T) {
	server, chapterCalls := newMemberChapterStub(t, []string{"c1"})
	defer server.Close()

	// A 今天额度已用尽（limit 5 / remaining 0），B 还剩 2 章。
	exhausted := model.AccountItem{ID: 1, Label: "会员A", LoginName: "memberA", Password: "p", Member: true,
		DailyChapterLimit: 5, TodayRemaining: 0, TodayUsed: 5}
	available := model.AccountItem{ID: 2, Label: "会员B", LoginName: "memberB", Password: "p", Member: true,
		DailyChapterLimit: 5, TodayRemaining: 2, TodayUsed: 3}
	client := &uaaAPIClient{
		base: server.URL, bootstrap: server.URL, httpClient: server.Client(),
		userID: "1001", viewID: "1001", usedViewIDs: map[string]bool{}, poolHarvested: true,
		token: "token-A", loginName: "memberA",
	}
	request := map[string]any{
		"_uaa_account":                   exhausted,
		"_uaa_account_id":                int64(1),
		"_uaa_member_accounts":           []model.AccountItem{exhausted, available},
		"_uaa_content_read_delay":        time.Duration(0),
		"_uaa_content_read_delay_jitter": time.Duration(0),
	}
	uaaSharedToken.mu.Lock()
	uaaSharedToken.entries["memberB"] = tokenEntry{token: "token-B", userID: "1002"}
	uaaSharedToken.mu.Unlock()
	defer func() {
		uaaSharedToken.mu.Lock()
		delete(uaaSharedToken.entries, "memberB")
		uaaSharedToken.mu.Unlock()
	}()

	var reservedAccounts []int64
	options := ParseDetailOptions{
		SaveChapter: func(parent model.Article, chapter model.Chapter) error { return nil },
		ReserveChapter: func(context.Context) error {
			account, _ := request["_uaa_account"].(model.AccountItem)
			reservedAccounts = append(reservedAccounts, account.ID)
			return nil
		},
	}

	articles, err := (&Adapter{}).ParseDetailAPI(context.Background(),
		model.DetailRef{SiteCode: "uaa", SourceID: "n1"}, client, request, options)
	if err != nil {
		t.Fatalf("不应失败: %v", err)
	}
	if len(articles) == 0 {
		t.Fatal("应返回整本结果")
	}
	if len(reservedAccounts) != 1 || reservedAccounts[0] != available.ID {
		t.Fatalf("只应对还有额度的会员B 发 reserve，实际 %v", reservedAccounts)
	}
	if *chapterCalls != 1 {
		t.Fatalf("会员章只应请求一次，实际 %d 次", *chapterCalls)
	}
	// 用掉 1 章后本地快照要同步扣减：后续章节的预筛才不会继续认为 B 还有 2 章。
	for _, item := range request["_uaa_member_accounts"].([]model.AccountItem) {
		if item.ID == available.ID && item.TodayRemaining != 1 {
			t.Fatalf("成功后应本地扣减剩余额度，实际 remaining=%d", item.TodayRemaining)
		}
	}
}

func TestQuotaFailureRetriesSameChapterWithNextAccount(t *testing.T) {
	server, chapterCalls := newMemberChapterStub(t, []string{"c1", "c2"})
	defer server.Close()

	// 两个号池快照都「还有额度」，但后端 reserve 对 A 返回用尽（快照过期/并发）。
	accountA := model.AccountItem{ID: 1, Label: "会员A", LoginName: "memberA", Password: "p", Member: true,
		DailyChapterLimit: 5, TodayRemaining: 1}
	accountB := model.AccountItem{ID: 2, Label: "会员B", LoginName: "memberB", Password: "p", Member: true,
		DailyChapterLimit: 5, TodayRemaining: 3}
	client := &uaaAPIClient{
		base: server.URL, bootstrap: server.URL, httpClient: server.Client(),
		userID: "1001", viewID: "1001", usedViewIDs: map[string]bool{}, poolHarvested: true,
		token: "token-A", loginName: "memberA",
	}
	request := map[string]any{
		"_uaa_account":                   accountA,
		"_uaa_account_id":                int64(1),
		"_uaa_member_accounts":           []model.AccountItem{accountA, accountB},
		"_uaa_content_read_delay":        time.Duration(0),
		"_uaa_content_read_delay_jitter": time.Duration(0),
	}
	uaaSharedToken.mu.Lock()
	uaaSharedToken.entries["memberB"] = tokenEntry{token: "token-B", userID: "1002"}
	uaaSharedToken.mu.Unlock()
	defer func() {
		uaaSharedToken.mu.Lock()
		delete(uaaSharedToken.entries, "memberB")
		uaaSharedToken.mu.Unlock()
	}()

	var mu sync.Mutex
	reservedBy := map[int64]int{}
	var saved []string
	var skipped []string
	options := ParseDetailOptions{
		SaveChapter: func(parent model.Article, chapter model.Chapter) error {
			mu.Lock()
			saved = append(saved, chapter.SourceID)
			mu.Unlock()
			return nil
		},
		ChapterSkipped: func(_ model.DetailRef, _ string, _, _, _ int, title, reason string) {
			mu.Lock()
			skipped = append(skipped, title+"|"+reason)
			mu.Unlock()
		},
		ReserveChapter: func(context.Context) error {
			account, _ := request["_uaa_account"].(model.AccountItem)
			mu.Lock()
			reservedBy[account.ID]++
			mu.Unlock()
			if account.ID == accountA.ID {
				return ErrDailyQuotaExhausted
			}
			return nil
		},
	}

	if _, err := (&Adapter{}).ParseDetailAPI(context.Background(),
		model.DetailRef{SiteCode: "uaa", SourceID: "n1"}, client, request, options); err != nil {
		t.Fatalf("额度问题不应让整本失败: %v", err)
	}
	// 关键：A 额度用尽后必须换 B 重试**本章**，两章都要入库，不能跳过 c1。
	if len(saved) != 2 || saved[0] != "c1" || saved[1] != "c2" {
		t.Fatalf("两章都应由会员B 入库，实际 saved=%v skipped=%v", saved, skipped)
	}
	if len(skipped) != 0 {
		t.Fatalf("不应跳过任何章节，实际 %v", skipped)
	}
	if *chapterCalls != 2 {
		t.Fatalf("每章只应成功请求一次，实际 %d 次", *chapterCalls)
	}
	mu.Lock()
	defer mu.Unlock()
	if reservedBy[accountA.ID] != 1 {
		t.Fatalf("A 只应在第 1 章被 reserve 一次，实际 %d 次", reservedBy[accountA.ID])
	}
	if reservedBy[accountB.ID] != 2 {
		t.Fatalf("B 应在本章重试与下一章各 reserve 一次，实际 %d 次", reservedBy[accountB.ID])
	}
}

func TestAllAccountsExhaustedPausesBeforeChapterLoop(t *testing.T) {
	server, chapterCalls := newMemberChapterStub(t, []string{"c1", "c2"})
	defer server.Close()

	accountA := model.AccountItem{ID: 1, Label: "会员A", LoginName: "memberA", Password: "p", Member: true,
		DailyChapterLimit: 5, TodayRemaining: 0}
	accountB := model.AccountItem{ID: 2, Label: "会员B", LoginName: "memberB", Password: "p", Member: true,
		DailyChapterLimit: 5, TodayRemaining: 0}
	client := &uaaAPIClient{
		base: server.URL, bootstrap: server.URL, httpClient: server.Client(),
		userID: "1001", viewID: "1001", usedViewIDs: map[string]bool{}, poolHarvested: true,
		token: "token-A", loginName: "memberA",
	}
	request := map[string]any{
		"_uaa_account":                   accountA,
		"_uaa_account_id":                int64(1),
		"_uaa_member_accounts":           []model.AccountItem{accountA, accountB},
		"_uaa_content_read_delay":        time.Duration(0),
		"_uaa_content_read_delay_jitter": time.Duration(0),
	}
	reserveCalled := false
	options := ParseDetailOptions{
		SaveChapter:    func(parent model.Article, chapter model.Chapter) error { return nil },
		ReserveChapter: func(context.Context) error { reserveCalled = true; return nil },
	}

	_, err := (&Adapter{}).ParseDetailAPI(context.Background(),
		model.DetailRef{SiteCode: "uaa", SourceID: "n1"}, client, request, options)
	if !errors.Is(err, ErrDailyQuotaExhausted) {
		t.Fatalf("所有账户无额度时应返回额度错误让任务暂停，实际: %v", err)
	}
	if reserveCalled {
		t.Fatal("预判阶段不该再发 reserve")
	}
	if *chapterCalls != 0 {
		t.Fatalf("不应请求任何章节正文，实际 %d 次", *chapterCalls)
	}
}

// 需求（2026-12-09 追加）：会员额度全用尽时任务必须暂停，不能「跳过会员章、继续下一本」。
//
// 本书待抓章节全是会员章 + 会员号今天没额度 → 直接返回 ErrMemberQuotaExhausted，
// 一个正文请求都不发（免费号在场也不影响：免费号读不了会员章）。
func TestAllMemberQuotaExhaustedPausesWhenBookIsMemberOnly(t *testing.T) {
	server, chapterCalls := newMemberChapterStub(t, []string{"c1", "c2"})
	defer server.Close()

	exhausted := model.AccountItem{ID: 1, Label: "会员A", LoginName: "memberA", Password: "p", Member: true,
		DailyChapterLimit: 5, TodayRemaining: 0, TodayUsed: 5}
	free := model.AccountItem{ID: 2, Label: "免费号", LoginName: "free", Password: "p"}
	client := &uaaAPIClient{
		base: server.URL, bootstrap: server.URL, httpClient: server.Client(),
		userID: "1001", viewID: "1001", usedViewIDs: map[string]bool{}, poolHarvested: true,
		token: "token-A", loginName: "memberA",
	}
	request := map[string]any{
		"_uaa_account":                   exhausted,
		"_uaa_account_id":                int64(1),
		"_uaa_member_accounts":           []model.AccountItem{exhausted},
		"_uaa_free_accounts":             []model.AccountItem{free},
		"_uaa_content_read_delay":        time.Duration(0),
		"_uaa_content_read_delay_jitter": time.Duration(0),
	}
	reserveCalled := false
	options := ParseDetailOptions{
		SaveChapter:    func(parent model.Article, chapter model.Chapter) error { return nil },
		ReserveChapter: func(context.Context) error { reserveCalled = true; return nil },
	}

	_, err := (&Adapter{}).ParseDetailAPI(context.Background(),
		model.DetailRef{SiteCode: "uaa", SourceID: "n1"}, client, request, options)
	if !errors.Is(err, ErrMemberQuotaExhausted) {
		t.Fatalf("全会员章 + 会员额度用尽应返回 ErrMemberQuotaExhausted，实际: %v", err)
	}
	if reserveCalled {
		t.Fatal("预判阶段不该再发 reserve")
	}
	if *chapterCalls != 0 {
		t.Fatalf("不应请求任何章节正文，实际 %d 次", *chapterCalls)
	}
}

// 暂停标记是「一次性」的：取走即清空，避免上一个任务/上一本书的标记串到下一本。
func TestTakeMemberQuotaPauseReadsAndClears(t *testing.T) {
	request := map[string]any{}
	if got := TakeMemberQuotaPause(request); got != "" {
		t.Fatalf("空 request 不应返回标记，实际 %q", got)
	}
	markMemberQuotaPause(request, uaaAPIChapterRef{Title: "待补章"}, 2, 10)
	message := TakeMemberQuotaPause(request)
	if !strings.Contains(message, "第 3 章《待补章》") {
		t.Fatalf("标记应带上待补采位置，实际 %q", message)
	}
	if got := TakeMemberQuotaPause(request); got != "" {
		t.Fatal("标记只能取到一次，否则会误暂停下一本书")
	}
}

func TestAccountHasQuota(t *testing.T) {
	cases := []struct {
		name    string
		account model.AccountItem
		want    bool
	}{
		{"不限账户", model.AccountItem{ID: 1, DailyChapterLimit: 0, TodayRemaining: 0}, true},
		{"不再返回剩余", model.AccountItem{ID: 1, DailyChapterLimit: 10, TodayRemaining: -1}, true},
		{"还有剩余", model.AccountItem{ID: 1, DailyChapterLimit: 10, TodayRemaining: 3}, true},
		{"已用尽", model.AccountItem{ID: 1, DailyChapterLimit: 10, TodayRemaining: 0}, false},
		{"无 id", model.AccountItem{}, false},
	}
	for _, item := range cases {
		if got := AccountHasQuota(item.account); got != item.want {
			t.Errorf("%s: AccountHasQuota=%t，期望 %t", item.name, got, item.want)
		}
	}
}
