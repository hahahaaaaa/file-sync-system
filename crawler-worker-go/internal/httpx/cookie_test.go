package httpx

import (
	"context"
	"errors"
	"testing"
	"time"
)

type countingSource struct {
	value string
	err   error
	calls int
}

func (s *countingSource) Load(context.Context) (string, error) {
	s.calls++
	return s.value, s.err
}

func TestCookieProviderCachesAndRefreshes(t *testing.T) {
	source := &countingSource{value: "cf_clearance=one"}
	provider := NewCookieProvider(source, time.Hour)

	first, err := provider.Header(context.Background())
	if err != nil || first != "cf_clearance=one" {
		t.Fatalf("unexpected first cookie: %q %v", first, err)
	}
	if _, err := provider.Header(context.Background()); err != nil {
		t.Fatalf("second header: %v", err)
	}
	if source.calls != 1 {
		t.Fatalf("cache should avoid reload, calls=%d", source.calls)
	}

	source.value = "cf_clearance=two"
	refreshed, err := provider.Refresh(context.Background())
	if err != nil || refreshed != "cf_clearance=two" {
		t.Fatalf("unexpected refreshed cookie: %q %v", refreshed, err)
	}
	if source.calls != 2 {
		t.Fatalf("refresh should reload, calls=%d", source.calls)
	}
}

func TestCookieProviderFallsBackToCacheOnError(t *testing.T) {
	source := &countingSource{value: "cf_clearance=cached"}
	provider := NewCookieProvider(source, time.Millisecond)

	value, err := provider.Header(context.Background())
	if err != nil || value != "cf_clearance=cached" {
		t.Fatalf("unexpected initial cookie: %q %v", value, err)
	}

	source.err = errors.New("browser offline")
	time.Sleep(2 * time.Millisecond)
	stale, err := provider.Header(context.Background())
	if err != nil || stale != "cf_clearance=cached" {
		t.Fatalf("expected cached fallback, got %q %v", stale, err)
	}
}
