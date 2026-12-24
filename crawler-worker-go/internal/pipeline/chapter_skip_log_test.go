package pipeline

import (
	"strings"
	"testing"

	"file-sync-system/crawler-worker-go/internal/adapter/uaa"
	"file-sync-system/crawler-worker-go/internal/model"
)

// P0/P1：跳过事件与入库日志必须可区分——跳过是 WARN + skipped 阶段，
// 且原因要翻译成人能读的中文。历史实现里跳过不发日志，界面上只有
// ChapterProgress 的「已处理 第N章」，导致误以为额度耗尽后仍在抓会员章节。
func TestSkippedChapterLogEntryIsWarnWithReason(t *testing.T) {
	entries := skippedChapterLogEntry(106, "第97章 轩辕雅", uaa.SkipReasonQuotaAll, 106, 130)
	if len(entries) != 1 {
		t.Fatalf("应生成 1 条日志，实际 %d", len(entries))
	}
	entry := entries[0]
	if entry["level"] != "WARN" {
		t.Errorf("跳过应为 WARN，实际 %q", entry["level"])
	}
	if entry["phase"] != "skipped" {
		t.Errorf("跳过阶段应为 skipped，实际 %q", entry["phase"])
	}
	message := entry["message"]
	if !strings.Contains(message, "跳过第 106 章") {
		t.Errorf("消息应说明是跳过，实际: %s", message)
	}
	if strings.Contains(message, "入库") {
		t.Errorf("跳过消息不能出现「入库」，否则与真实入库混淆: %s", message)
	}
	if !strings.Contains(message, "额度") {
		t.Errorf("消息应包含原因（额度），实际: %s", message)
	}
	if !strings.Contains(message, "106/130") {
		t.Errorf("消息应包含进度，实际: %s", message)
	}
}

// 入库日志保持 INFO + saving，与跳过严格区分。
func TestChapterSaveLogEntryStaysInfoSaving(t *testing.T) {
	chapter := model.Chapter{ChapterNo: 1, Title: "第1章", ContentText: "正文内容"}
	entries := chapterSaveLogEntry(chapter, "第1章", 1, 10)
	entry := entries[0]
	if entry["level"] != "INFO" || entry["phase"] != "saving" {
		t.Fatalf("入库日志应为 INFO/saving，实际 %q/%q", entry["level"], entry["phase"])
	}
	if !strings.Contains(entry["message"], "入库") {
		t.Fatalf("入库日志应包含「入库」，实际: %s", entry["message"])
	}
}

// 每种跳过原因都要有中文说明，不能漏（否则界面显示内部 code）。
func TestEverySkipReasonHasLabel(t *testing.T) {
	reasons := []string{
		uaa.SkipReasonQuotaAccount, uaa.SkipReasonQuotaAll, uaa.SkipReasonNoMemberAccount,
		uaa.SkipReasonExisting, uaa.SkipReasonCaptcha, uaa.SkipReasonGuestLocked,
		uaa.SkipReasonEmptyContent,
	}
	for _, reason := range reasons {
		label := chapterSkipReasonLabel(reason)
		if label == "" || label == "已跳过" {
			t.Errorf("原因 %q 缺少专门的中文说明", reason)
		}
	}
}

// 跳过统计要能聚合出「共跳过 N 章 + 各原因计数」，用于任务结束汇总。
func TestSkipStatsSummaryAggregates(t *testing.T) {
	stats := newChapterSkipStats()
	if got := stats.summary(); got != "" {
		t.Fatalf("没有跳过时不应有汇总，实际 %q", got)
	}
	stats.record(uaa.SkipReasonQuotaAll)
	stats.record(uaa.SkipReasonQuotaAll)
	stats.record(uaa.SkipReasonCaptcha)

	if stats.total() != 3 {
		t.Fatalf("总数应为 3，实际 %d", stats.total())
	}
	if got := stats.quotaExhausted(); got != 2 {
		t.Fatalf("额度类跳过应为 2，实际 %d", got)
	}
	summary := stats.summary()
	if !strings.Contains(summary, "共跳过 3 章") {
		t.Errorf("汇总应包含总数，实际: %s", summary)
	}
	if !strings.Contains(summary, "×2") || !strings.Contains(summary, "×1") {
		t.Errorf("汇总应包含各原因计数，实际: %s", summary)
	}
}

// 并发记录不能丢数（跳过回调在详情循环里调用）。
func TestSkipStatsConcurrentRecord(t *testing.T) {
	stats := newChapterSkipStats()
	done := make(chan struct{}, 8)
	for i := 0; i < 8; i++ {
		go func() {
			defer func() { done <- struct{}{} }()
			for j := 0; j < 100; j++ {
				stats.record(uaa.SkipReasonQuotaAccount)
			}
		}()
	}
	for i := 0; i < 8; i++ {
		<-done
	}
	if stats.total() != 800 {
		t.Fatalf("并发记录总数应为 800，实际 %d", stats.total())
	}
}
