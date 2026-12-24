package verification

import (
	"strings"
	"testing"
	"time"
)

func TestDefaultAutoOptionsWaitThirtySecondsThenTenClicks(t *testing.T) {
	options := DefaultAutoOptions(nil)
	if options.AutoWait != 30*time.Second {
		t.Fatalf("unexpected auto wait: %s", options.AutoWait)
	}
	if options.MaxAttempts != 10 {
		t.Fatalf("unexpected auto attempts: %d", options.MaxAttempts)
	}
	if options.PostClickWait != 10*time.Second {
		t.Fatalf("unexpected post-click wait: %s", options.PostClickWait)
	}
	if options.RetryDelay != 2*time.Second {
		t.Fatalf("unexpected retry delay: %s", options.RetryDelay)
	}
}

func TestIsHumanVerificationName(t *testing.T) {
	for _, name := range []string{"请验证您是真人", "Verify you are human", "验证"} {
		if !isHumanVerificationName(name) {
			t.Fatalf("expected %q to be a verification checkbox", name)
		}
	}
	for _, name := range []string{"", "搜索", "登录"} {
		if isHumanVerificationName(name) {
			t.Fatalf("unexpected verification checkbox name %q", name)
		}
	}
}

func TestBoxModelRect(t *testing.T) {
	raw := map[string]any{
		"model": map[string]any{
			"content": []any{10.0, 20.0, 40.0, 20.0, 40.0, 45.0, 10.0, 45.0},
		},
	}
	x, y, width, height, ok := boxModelRect(raw)
	if !ok {
		t.Fatal("expected box model to parse")
	}
	if x != 10 || y != 20 || width != 30 || height != 25 {
		t.Fatalf("unexpected rect: x=%v y=%v w=%v h=%v", x, y, width, height)
	}
}

func TestAxNodesIgnoresInvalidPayload(t *testing.T) {
	if nodes := axNodes(nil); len(nodes) != 0 {
		t.Fatalf("expected no nodes, got %d", len(nodes))
	}
	if nodes := axNodes(map[string]any{"nodes": []any{"bad"}}); len(nodes) != 0 {
		t.Fatalf("expected invalid nodes to be skipped, got %d", len(nodes))
	}
}

func TestHitDescriptionTruncatesLongValues(t *testing.T) {
	info := viewportInfo{
		HitTag:   "iframe",
		HitID:    "",
		HitClass: strings.Repeat("x", 100),
		HitSrc:   "https://challenges.cloudflare.com/turnstile/v0/api.js",
	}
	description := info.hitDescription()
	if !strings.HasPrefix(description, "iframe#") {
		t.Fatalf("unexpected description: %s", description)
	}
	if !strings.Contains(description, "challenges.cloudflare.com") {
		t.Fatalf("expected src to be kept, got %s", description)
	}
	if len(description) > 200 {
		t.Fatalf("description should be truncated, got %d chars", len(description))
	}
}
