package backend

import (
	"context"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"file-sync-system/crawler-worker-go/internal/config"
)

func TestReserveChapterQuotaParsesReservation(t *testing.T) {
	var gotPath, gotBody string
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		gotPath = r.URL.Path
		body, _ := io.ReadAll(r.Body)
		gotBody = string(body)
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{"success":true,"data":{"allowed":true,"accountId":2,"usageDate":"2026-10-25","used":4,"limit":10,"remaining":6}}`))
	}))
	defer server.Close()

	client := New(config.Config{BackendBaseURL: server.URL})
	reservation, err := client.ReserveChapterQuota(context.Background(), 2, 123)
	if err != nil {
		t.Fatalf("reserve: %v", err)
	}
	if gotPath != "/crawler/internal/site-usage/reserve" {
		t.Fatalf("unexpected path: %s", gotPath)
	}
	if !strings.Contains(gotBody, `"accountId":2`) || !strings.Contains(gotBody, `"taskId":123`) {
		t.Fatalf("unexpected payload: %s", gotBody)
	}
	if !reservation.Allowed || reservation.Remaining != 6 || reservation.Used != 4 || reservation.Limit != 10 {
		t.Fatalf("unexpected reservation: %+v", reservation)
	}
	if reservation.UsageDate != "2026-10-25" {
		t.Fatalf("unexpected usage date: %s", reservation.UsageDate)
	}
}

func TestReserveChapterQuotaDenied(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		_, _ = w.Write([]byte(`{"success":true,"data":{"allowed":false,"accountId":2,"used":10,"limit":10,"remaining":0}}`))
	}))
	defer server.Close()

	client := New(config.Config{BackendBaseURL: server.URL})
	reservation, err := client.ReserveChapterQuota(context.Background(), 2, 0)
	if err != nil {
		t.Fatalf("reserve: %v", err)
	}
	if reservation.Allowed {
		t.Fatal("expected denied reservation")
	}
	if reservation.Remaining != 0 || reservation.Used != 10 {
		t.Fatalf("unexpected reservation: %+v", reservation)
	}
}

func TestReleaseChapterQuotaPostsAccountID(t *testing.T) {
	var gotPath, gotBody string
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		gotPath = r.URL.Path
		body, _ := io.ReadAll(r.Body)
		gotBody = string(body)
		_, _ = w.Write([]byte(`{"success":true,"data":null}`))
	}))
	defer server.Close()

	client := New(config.Config{BackendBaseURL: server.URL})
	if err := client.ReleaseChapterQuota(context.Background(), 7); err != nil {
		t.Fatalf("release: %v", err)
	}
	if gotPath != "/crawler/internal/site-usage/release" {
		t.Fatalf("unexpected path: %s", gotPath)
	}
	if !strings.Contains(gotBody, `"accountId":7`) {
		t.Fatalf("unexpected payload: %s", gotBody)
	}
}
