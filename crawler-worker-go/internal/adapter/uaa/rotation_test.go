package uaa

import (
	"testing"
	"time"
)

// 线路熔断：源站整片不可达时，后续请求必须在熔断期内快速失败，
// 不再逐条线路等超时（否则页面会转圈几十秒）。
func TestLineCircuitOpensAndCloses(t *testing.T) {
	markLinesUp()
	if open, _ := lineCircuitOpen(); open {
		t.Fatal("初始状态不应熔断")
	}

	markLinesDown()
	open, wait := lineCircuitOpen()
	if !open {
		t.Fatal("markLinesDown 之后应处于熔断")
	}
	if wait <= 0 || wait > linesDownCooldown {
		t.Fatalf("剩余熔断时长应在 (0, %s]，实际 %s", linesDownCooldown, wait)
	}

	markLinesUp()
	if open, _ := lineCircuitOpen(); open {
		t.Fatal("markLinesUp 之后应立即恢复")
	}
}

// 轮换预算必须是有限值，且小于「线路数 × 单条超时」，否则整轮会退化成线性累加。
func TestRotationBudgetIsBounded(t *testing.T) {
	lines := len(uaaAPIKnownBases) + 1 // + 当前线路
	if loginRotationBudget >= time.Duration(lines)*loginAttemptTimeout {
		t.Fatalf("整轮预算 %s 应小于 %d 条线路逐条超时之和", loginRotationBudget, lines)
	}
	if loginAttemptTimeout*3 < loginRotationBudget {
		t.Fatalf("预算 %s 至少应允许试 3 条线路（单条 %s）", loginRotationBudget, loginAttemptTimeout)
	}
}

// 已知线路池至少要有多条不同域名，否则「轮换」名不副实。
func TestKnownBasesAreDistinctAndMultiple(t *testing.T) {
	seen := map[string]bool{}
	for _, base := range uaaAPIKnownBases {
		if base == "" {
			t.Fatal("线路池里出现空地址")
		}
		if seen[base] {
			t.Fatalf("线路池重复: %s", base)
		}
		seen[base] = true
	}
	if len(seen) < 3 {
		t.Fatalf("线路池应至少 3 条，实际 %d", len(seen))
	}
}
