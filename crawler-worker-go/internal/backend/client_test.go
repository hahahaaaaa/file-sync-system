package backend

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"testing"

	"file-sync-system/crawler-worker-go/internal/config"
)

func TestProgressPostsInternalPayload(t *testing.T) {
	var gotPath string
	var gotPayload Progress
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		gotPath = r.URL.Path
		if err := json.NewDecoder(r.Body).Decode(&gotPayload); err != nil {
			t.Fatalf("decode payload: %v", err)
		}
		writeAPIResponse(t, w, nil)
	}))
	defer server.Close()

	client := New(config.Config{BackendBaseURL: server.URL, ConsumerName: "worker-1"})
	total := 10
	if err := client.Progress(context.Background(), "42", Progress{
		Phase:           "fetching_detail",
		ProgressPercent: 150,
		Message:         "抓取详情",
		TotalCount:      &total,
		CurrentURL:      "https://example.com",
	}); err != nil {
		t.Fatalf("progress: %v", err)
	}

	if gotPath != "/crawler/internal/tasks/42/progress" {
		t.Fatalf("unexpected path: %s", gotPath)
	}
	if gotPayload.ProgressPercent != 100 || gotPayload.WorkerID != "worker-1" || *gotPayload.TotalCount != 10 {
		t.Fatalf("unexpected payload: %#v", gotPayload)
	}
}

func TestBackendErrorMessageIsReturned(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		_ = json.NewEncoder(w).Encode(APIResponse{Success: false, Message: "backend failed"})
	}))
	defer server.Close()

	client := New(config.Config{BackendBaseURL: server.URL})
	err := client.Fail(context.Background(), "42", "x")
	if err == nil || err.Error() != "backend failed" {
		t.Fatalf("unexpected error: %v", err)
	}
}

func TestRulesLoadsInternalRules(t *testing.T) {
	var gotPath string
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		gotPath = r.URL.Path
		writeAPIResponse(t, w, []map[string]any{
			{"id": float64(1), "name": "规则A", "pattern": "foo", "replacement": "bar"},
		})
	}))
	defer server.Close()

	client := New(config.Config{BackendBaseURL: server.URL})
	rules, err := client.Rules(context.Background(), "replace")
	if err != nil {
		t.Fatalf("rules: %v", err)
	}
	if gotPath != "/crawler/internal/rules/replace" {
		t.Fatalf("unexpected path: %s", gotPath)
	}
	if len(rules) != 1 || rules[0]["name"] != "规则A" {
		t.Fatalf("unexpected rules: %#v", rules)
	}
}

func writeAPIResponse(t *testing.T, w http.ResponseWriter, data any) {
	t.Helper()
	w.Header().Set("Content-Type", "application/json")
	var raw json.RawMessage
	if data != nil {
		encoded, err := json.Marshal(data)
		if err != nil {
			t.Fatalf("marshal data: %v", err)
		}
		raw = encoded
	}
	if err := json.NewEncoder(w).Encode(APIResponse{Success: true, Data: raw}); err != nil {
		t.Fatalf("write response: %v", err)
	}
}
