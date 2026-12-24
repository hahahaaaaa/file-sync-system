package uaa

import (
	"context"
	"errors"
	"fmt"
	"testing"
)

func TestIsDailyQuotaError(t *testing.T) {
	if !IsDailyQuotaError(fmt.Errorf("wrapped: %w", ErrDailyQuotaExhausted)) {
		t.Fatal("expected wrapped sentinel to match")
	}
	if IsDailyQuotaError(errors.New("other")) {
		t.Fatal("unexpected match")
	}
	if !IsDailyQuotaCheckError(fmt.Errorf("%w: boom", ErrDailyQuotaCheckFailed)) {
		t.Fatal("expected check error to match")
	}
	if !IsDailyQuotaAccountError(fmt.Errorf("%w: 额度已用尽", ErrDailyQuotaAccountUnavailable)) {
		t.Fatal("expected account error to match")
	}
}

func TestParseOptionsWiresQuotaHooks(t *testing.T) {
	reserved := 0
	released := 0
	options := parseOptionsFromRequest(map[string]any{
		"_reserve_chapter": func(context.Context) error { reserved++; return nil },
		"_release_chapter": func(context.Context) { released++ },
	})
	if options.ReserveChapter == nil || options.ReleaseChapter == nil {
		t.Fatal("quota hooks not wired")
	}
	if err := options.ReserveChapter(context.Background()); err != nil {
		t.Fatalf("reserve hook: %v", err)
	}
	options.ReleaseChapter(context.Background())
	if reserved != 1 || released != 1 {
		t.Fatalf("unexpected calls reserved=%d released=%d", reserved, released)
	}
}

func TestParseOptionsWithoutQuotaHooks(t *testing.T) {
	options := parseOptionsFromRequest(map[string]any{})
	if options.ReserveChapter != nil || options.ReleaseChapter != nil {
		t.Fatal("quota hooks should be nil for unlimited accounts / non-uaa tasks")
	}
}
