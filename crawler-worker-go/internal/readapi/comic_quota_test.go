package readapi

import (
	"context"
	"net/http/httptest"
	"testing"

	"file-sync-system/crawler-worker-go/internal/adapter/uaa"
	"file-sync-system/crawler-worker-go/internal/model"
)

func TestFreeAccountCanBrowseButCannotReadAtZeroQuota(t *testing.T) {
	pool := model.AccountPool{Accounts: []model.AccountItem{{ID: 7, DailyChapterLimit: 10, TodayRemaining: 0}}}
	accounts, err := uaa.ReadAccountCandidates(pool, 7)
	if err != nil || len(accounts) != 1 {
		t.Fatalf("catalog candidates: %v %v", accounts, err)
	}
	s := &Server{}
	reserved, err := s.reserveReadChapter(context.Background(), accounts[0])
	if reserved || !uaa.IsDailyQuotaError(err) {
		t.Fatalf("reserved=%v err=%v", reserved, err)
	}
	w := httptest.NewRecorder()
	s.writeAllAccountsFailed(w, err, false)
	if w.Code != 429 {
		t.Fatalf("expected quota error, got %d", w.Code)
	}
}
