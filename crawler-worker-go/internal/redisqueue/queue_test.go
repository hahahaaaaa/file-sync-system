package redisqueue

import (
	"testing"
	"time"

	"file-sync-system/crawler-worker-go/internal/config"
)

func TestTaskLockKeyAndValue(t *testing.T) {
	cfg := config.Config{CheckpointPrefix: "crawler:task"}
	if TaskLockKey(cfg, "42") != "crawler:task:42:lock" {
		t.Fatalf("unexpected lock key")
	}
	if TaskLockValue("1-0", map[string]string{"queueToken": "token"}) != "token" {
		t.Fatalf("queue token should be lock value")
	}
	if TaskLockValue("1-0", map[string]string{}) != "1-0" {
		t.Fatalf("message id should be fallback lock value")
	}
}

func TestRefreshIntervalCapsToThirdOfTTL(t *testing.T) {
	cfg := config.Config{TaskLockTTL: 90 * time.Second, TaskLockRefresh: 60 * time.Second}
	if RefreshInterval(cfg) != 30*time.Second {
		t.Fatalf("unexpected refresh interval: %s", RefreshInterval(cfg))
	}
}
