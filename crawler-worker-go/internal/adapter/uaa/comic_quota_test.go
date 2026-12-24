package uaa

import (
	"context"
	"testing"

	"file-sync-system/crawler-worker-go/internal/model"
)

func TestComicCrawlStopsBeforeFetchWhenReservationDenied(t *testing.T) {
	account := model.AccountItem{ID: 7, DailyChapterLimit: 10, TodayRemaining: 1}
	req := map[string]any{
		"_uaa_account":       account,
		"_uaa_account_id":    account.ID,
		"_uaa_free_accounts": []model.AccountItem{account},
	}
	attempts := 0
	hooks := ComicCrawlHooks{Attempt: func(actual model.AccountItem) (func(context.Context) error, func(context.Context)) {
		if actual.ID != account.ID {
			t.Fatal(actual.ID)
		}
		return func(context.Context) error {
			attempts++
			return ErrDailyQuotaExhausted
		}, func(context.Context) { t.Fatal("cannot refund a denied reservation") }
	}}
	_, err := readComicWithQuota(context.Background(), req, &ReadClient{}, "123", hooks)
	if !IsDailyQuotaError(err) || attempts != 1 {
		t.Fatalf("err=%v attempts=%d", err, attempts)
	}
}
