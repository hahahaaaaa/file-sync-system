package uaa

import (
	"strings"
	"testing"

	"file-sync-system/crawler-worker-go/internal/model"
)

func TestLooksLikePlaceholder(t *testing.T) {
	makeLines := func(count int, runes int) []string {
		lines := make([]string, 0, count)
		for i := 0; i < count; i++ {
			lines = append(lines, strings.Repeat("字", runes))
		}
		return lines
	}
	cases := []struct {
		name  string
		lines []string
		want  bool
	}{
		{"empty", nil, true},
		{"15 short lines", makeLines(15, 2), true},
		{"12 lines but long enough", makeLines(12, 20), false},
		{"30 lines", makeLines(30, 1), false},
	}
	for _, c := range cases {
		if got := LooksLikePlaceholder(c.lines); got != c.want {
			t.Fatalf("%s: got %t want %t", c.name, got, c.want)
		}
	}
}

func TestGuestReadAccountExplainsWhyActiveIsUnavailable(t *testing.T) {
	pool := model.AccountPool{Unavailable: []model.AccountUnavailable{
		{ID: 4, Label: "小号4", Status: "ACTIVE", Reason: "GUEST_MODE"},
	}}
	for _, accounts := range [][]model.AccountItem{nil, {{ID: 1}}} {
		pool.Accounts = accounts
		for _, resolve := range []func(model.AccountPool, int64) ([]ReadAccount, error){
			ReadAccountCandidates, ReadChapterAccountCandidates,
		} {
			got, err := resolve(pool, 4)
			if len(got) != 0 || err == nil || !strings.Contains(err.Error(), "游客模式") || strings.Contains(err.Error(), "ACTIVE") {
				t.Fatalf("unexpected guest selection: %v, %v", got, err)
			}
		}
	}
}

func TestReadAccountsSelectsByID(t *testing.T) {
	pool := model.AccountPool{
		Accounts: []model.AccountItem{
			{ID: 1, Label: "A", LoginName: "a", Password: "pa", Priority: 10},
			{ID: 2, Label: "B", LoginName: "b", Password: "pb", Priority: 20},
		},
		Unavailable: []model.AccountUnavailable{{ID: 3, Label: "C", Status: "COOLING"}},
	}

	account, err := ReadAccounts(pool, 2)
	if err != nil || account.LoginName != "b" {
		t.Fatalf("select by id failed: %+v err=%v", account, err)
	}
	if _, err := ReadAccounts(pool, 3); err == nil {
		t.Fatal("unavailable account should fail")
	}
	if _, err := ReadAccounts(pool, 99); err == nil {
		t.Fatal("unknown account should fail")
	}
	account, err = ReadAccounts(pool, 0)
	if err != nil || account.ID != 1 {
		t.Fatalf("auto select should take priority head: %+v err=%v", account, err)
	}
}

// 需求（2026-12-09 问题 1）：在线阅读默认要用「有会员、还有额度」的账户，
// 上一个额度用完后依次用下一个；免费账户保留在列表末尾，仍可用于搜索/目录。
func TestReadAccountCandidatesPreferMemberWithQuota(t *testing.T) {
	pool := model.AccountPool{
		Accounts: []model.AccountItem{
			{ID: 1, Label: "免费A", LoginName: "free-a", Priority: 0},
			{ID: 2, Label: "会员已用尽", LoginName: "vip-dead", Member: true,
				DailyChapterLimit: 10, TodayRemaining: 0, Priority: 1},
			{ID: 3, Label: "会员有额度", LoginName: "vip-ok", Member: true,
				DailyChapterLimit: 10, TodayRemaining: 4, Priority: 2},
			{ID: 4, Label: "待验证码会员", LoginName: "vip-captcha", Member: true,
				DailyChapterLimit: 10, TodayRemaining: 8, CaptchaRequired: true},
			{ID: 5, Label: "免费B", LoginName: "free-b", Priority: 3},
		},
	}

	candidates, err := ReadAccountCandidates(pool, 0)
	if err != nil {
		t.Fatalf("候选账户解析失败: %v", err)
	}
	got := make([]int64, 0, len(candidates))
	for _, item := range candidates {
		got = append(got, item.ID)
	}
	// 会员且有额度(3) → 会员已用尽(2) → 免费(1,5)；待验证码的 4 必须被排除。
	want := []int64{3, 2, 1, 5}
	if len(got) != len(want) {
		t.Fatalf("候选顺序不符，实际 %v 期望 %v", got, want)
	}
	for i := range want {
		if got[i] != want[i] {
			t.Fatalf("候选顺序不符，实际 %v 期望 %v", got, want)
		}
	}
	if candidates[0].TodayRemaining != 4 || !candidates[0].Member {
		t.Fatalf("首个候选应是还有额度的会员号: %+v", candidates[0])
	}

	// 显式指定账户时仍然只返回它自己（尊重页面选择，同时保留额度提示）。
	single, err := ReadAccountCandidates(pool, 2)
	if err != nil || len(single) != 1 || single[0].ID != 2 {
		t.Fatalf("显式选号应只返回该账户: %+v err=%v", single, err)
	}
}

// 取正文时：页面显式选的号排最前，其余号兜底；选中的号今天额度用完时直接换下一个，不报错。
func TestReadChapterAccountCandidatesKeepsExplicitFirstAndFallsBack(t *testing.T) {
	pool := model.AccountPool{
		Accounts: []model.AccountItem{
			{ID: 1, Label: "免费", LoginName: "free", Priority: 0},
			{ID: 2, Label: "会员有额度", LoginName: "vip", Member: true,
				DailyChapterLimit: 10, TodayRemaining: 5, Priority: 1},
		},
		Unavailable: []model.AccountUnavailable{
			{ID: 3, Label: "会员用尽", Status: "DAILY_LIMITED", Reason: "DAILY_QUOTA_EXHAUSTED"},
		},
	}

	candidates, err := ReadChapterAccountCandidates(pool, 1)
	if err != nil {
		t.Fatalf("解析失败: %v", err)
	}
	if len(candidates) != 2 || candidates[0].ID != 1 || candidates[1].ID != 2 {
		t.Fatalf("显式选的号应排最前、其余兜底，实际 %+v", candidates)
	}

	// 选中的号今天额度用尽（不在可用池里）：不报错，按默认顺序兜底。
	candidates, err = ReadChapterAccountCandidates(pool, 3)
	if err != nil {
		t.Fatalf("选中号额度用尽时应自动兜底，实际报错: %v", err)
	}
	if len(candidates) == 0 || candidates[0].ID != 2 {
		t.Fatalf("兜底应先用还有额度的会员号，实际 %+v", candidates)
	}
}

func TestReadAccountsExplainsDailyQuotaExhausted(t *testing.T) {
	pool := model.AccountPool{
		Accounts: []model.AccountItem{{ID: 1, Label: "A", LoginName: "a"}},
		Unavailable: []model.AccountUnavailable{
			{ID: 3, Label: "C", Status: "DAILY_LIMITED", Reason: "DAILY_QUOTA_EXHAUSTED"},
		},
	}

	_, err := ReadAccounts(pool, 3)
	if err == nil || !strings.Contains(err.Error(), "今日额度已用尽") {
		t.Fatalf("unexpected err: %v", err)
	}
	if !IsDailyQuotaAccountError(err) {
		t.Fatal("daily quota account error should be recognizable")
	}
}

func TestReadAccountsCarriesDailyLimit(t *testing.T) {
	pool := model.AccountPool{
		Accounts: []model.AccountItem{
			{ID: 5, Label: "E", LoginName: "e", DailyChapterLimit: 120},
		},
	}

	account, err := ReadAccounts(pool, 5)
	if err != nil {
		t.Fatalf("select failed: %v", err)
	}
	if account.DailyChapterLimit != 120 {
		t.Fatalf("daily limit not carried: %+v", account)
	}
}
