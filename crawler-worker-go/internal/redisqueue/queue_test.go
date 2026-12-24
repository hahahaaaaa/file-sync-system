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

// 追更 Stream 的 drain 必须真正非阻塞：go-redis 只在 Block >= 0 时下发 BLOCK（0＝永久阻塞），
// 传 0 会让「先 drain 追更、再读普通任务」的第一步在追更队列为空时永远卡住，
// 普通采集任务全部停在 PENDING（2026-11-13 线上任务 32 事故）。
func TestFollowDrainBlockMustNotSendBlockArg(t *testing.T) {
	// 这里断言的是 go-redis 的判定条件 `a.Block >= 0`：负值才会省略 BLOCK 参数。
	if noBlock >= 0 {
		t.Fatalf("follow drain block must be negative (no BLOCK arg), got %s", noBlock)
	}
	if noBlock/time.Millisecond >= 0 {
		t.Fatalf("follow drain block in ms must be negative, got %d", noBlock/time.Millisecond)
	}
}
