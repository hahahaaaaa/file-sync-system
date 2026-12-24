package uaa

import (
	"context"
	"errors"
	"io"
	"net/http"
	"strings"
	"testing"
	"time"
)

type flakyRoundTripper struct {
	calls int
	err   error
	body  string
}

func (t *flakyRoundTripper) RoundTrip(req *http.Request) (*http.Response, error) {
	t.calls++
	if t.err != nil && t.calls < 3 {
		return nil, t.err
	}
	return &http.Response{
		StatusCode: http.StatusOK,
		Header:     http.Header{},
		Body:       io.NopCloser(strings.NewReader(t.body)),
		Request:    req,
	}, nil
}

func TestGoGetRetriesUnexpectedEOF(t *testing.T) {
	previousDelay := uaaHTTPRetryDelay
	uaaHTTPRetryDelay = time.Millisecond
	defer func() { uaaHTTPRetryDelay = previousDelay }()

	transport := &flakyRoundTripper{err: io.ErrUnexpectedEOF, body: "chapter body"}
	session := &httpSession{
		client:    &http.Client{Transport: transport},
		cookie:    "session=test",
		userAgent: "uaa-test",
	}

	body, _, err := session.goGet(context.Background(), "https://www.uaa.com/novel/chapter?id=1", htmlAccept, 1024)
	if err != nil {
		t.Fatalf("expected successful retry, got %v", err)
	}
	if transport.calls != 3 {
		t.Fatalf("expected 3 attempts, got %d", transport.calls)
	}
	if string(body) != "chapter body" {
		t.Fatalf("unexpected body: %s", body)
	}
}

func TestGoGetDoesNotRetryNonTransientError(t *testing.T) {
	transport := &flakyRoundTripper{err: errors.New("certificate error"), body: "unused"}
	session := &httpSession{
		client:    &http.Client{Transport: transport},
		cookie:    "session=test",
		userAgent: "uaa-test",
	}

	_, _, err := session.goGet(context.Background(), "https://www.uaa.com/novel/chapter?id=1", htmlAccept, 1024)
	if err == nil {
		t.Fatal("expected transport error")
	}
	if transport.calls != 1 {
		t.Fatalf("non-transient error should not retry, got %d attempts", transport.calls)
	}
}

func TestIsTransientHTTPError(t *testing.T) {
	if !isTransientHTTPError(io.ErrUnexpectedEOF) {
		t.Fatal("unexpected EOF should be transient")
	}
	if !isTransientHTTPError(errors.New("read tcp: connection reset by peer")) {
		t.Fatal("connection reset should be transient")
	}
	if isTransientHTTPError(errors.New("invalid character '<' looking for beginning of value")) {
		t.Fatal("parse errors should not be transient")
	}
	if isTransientHTTPError(context.Canceled) {
		t.Fatal("context cancellation should not be transient")
	}
}
