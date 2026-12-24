package httpx

import (
	"context"
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

type sequenceSource struct {
	values []string
	index  int
}

func (s *sequenceSource) Load(context.Context) (string, error) {
	if s.index >= len(s.values) {
		return s.values[len(s.values)-1], nil
	}
	value := s.values[s.index]
	s.index++
	return value, nil
}

func TestFetcherRetriesAfterCookieRefresh(t *testing.T) {
	seen := make([]string, 0, 2)
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		seen = append(seen, r.Header.Get("Cookie"))
		if len(seen) == 1 {
			w.WriteHeader(http.StatusForbidden)
			_, _ = fmt.Fprint(w, `<html><head><title>Just a moment...</title></head></html>`)
			return
		}
		_, _ = fmt.Fprint(w, `<html><body><div id="postmessage_1">ok</div></body></html>`)
	}))
	defer server.Close()

	fetcher := &Fetcher{
		Cookies:     NewCookieProvider(&sequenceSource{values: []string{"cf_clearance=old", "cf_clearance=new"}}, time.Hour),
		IsChallenge: func(body string) bool { return strings.Contains(body, "Just a moment") },
	}
	body, status, err := fetcher.Get(context.Background(), server.URL+"/forum/thread-1-1-1.html")
	if err != nil {
		t.Fatalf("fetch: %v", err)
	}
	if status != http.StatusOK || !strings.Contains(body, "postmessage_1") {
		t.Fatalf("unexpected response: status=%d body=%q", status, body)
	}
	if len(seen) != 2 || seen[0] != "cf_clearance=old" || seen[1] != "cf_clearance=new" {
		t.Fatalf("cookie not refreshed: %#v", seen)
	}
}

func TestFetcherUsesStaticFallbackCookie(t *testing.T) {
	var received string
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		received = r.Header.Get("Cookie")
		_, _ = fmt.Fprint(w, "<html>ok</html>")
	}))
	defer server.Close()

	fetcher := &Fetcher{Cookies: NewCookieProvider(StaticCookieSource{Value: "cf_clearance=env"}, 0)}
	if _, _, err := fetcher.Get(context.Background(), server.URL); err != nil {
		t.Fatalf("fetch: %v", err)
	}
	if received != "cf_clearance=env" {
		t.Fatalf("unexpected cookie: %q", received)
	}
}
