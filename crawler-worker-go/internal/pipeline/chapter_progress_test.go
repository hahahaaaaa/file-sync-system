package pipeline

import (
	"testing"
	"time"

	"file-sync-system/crawler-worker-go/internal/model"
)

func TestChapterProgressReportsBatchRemainingAndEta(t *testing.T) {
	progress := newChapterProgress(48, 23)
	ref := model.DetailRef{SiteCode: "uaa", SourceID: "book-24", Title: "雾港旧事"}

	progress.startBook(ref)
	if !progress.update(ref, "雾港旧事", 186, 0, 0, "") {
		t.Fatal("book start should trigger a report")
	}
	if percent := progress.percent(); percent != 65 {
		t.Fatalf("unexpected start percent: %d", percent)
	}

	progress.update(ref, "雾港旧事", 186, 1, 1, "第 1 章")
	progress.update(ref, "雾港旧事", 186, 2, 2, "第 2 章")
	progress.update(ref, "雾港旧事", 186, 3, 3, "第 3 章")

	progress.mu.Lock()
	progress.intervals = []time.Duration{30 * time.Second, 32 * time.Second, 31 * time.Second}
	progress.mu.Unlock()

	snapshot := progress.snapshot()
	if !snapshot.HasBook || snapshot.Title != "雾港旧事" {
		t.Fatalf("unexpected snapshot book: %#v", snapshot)
	}
	if snapshot.Total != 186 || snapshot.Done != 3 || snapshot.Remaining != 183+24*186 {
		t.Fatalf("unexpected chapter counts: %#v", snapshot)
	}
	if snapshot.SavedTotal != 3 {
		t.Fatalf("unexpected saved total: %d", snapshot.SavedTotal)
	}
	if snapshot.RatePerMinute <= 0 || snapshot.EtaSeconds <= 0 {
		t.Fatalf("expected eta from chapter intervals: %#v", snapshot)
	}
	if percent := progress.percent(); percent <= 35 || percent >= 98 {
		t.Fatalf("unexpected batch percent: %d", percent)
	}

	progress.completeBook(ref)
	completed := progress.snapshot()
	if completed.Done != 186 || completed.SavedTotal != 186 {
		t.Fatalf("book completion should fill done: %#v", completed)
	}
	if percent := progress.percent(); percent <= 35 {
		t.Fatalf("unexpected percent after completion: %d", percent)
	}
}

func TestChapterProgressSingleBookUsesActualChapterTotal(t *testing.T) {
	progress := newChapterProgress(1, 0)
	ref := model.DetailRef{SiteCode: "uaa", SourceID: "book-1", Title: "长夜将明"}

	progress.startBook(ref)
	progress.update(ref, "长夜将明", 214, 0, 0, "")
	if percent := progress.percent(); percent != 35 {
		t.Fatalf("unexpected start percent: %d", percent)
	}

	progress.update(ref, "长夜将明", 214, 107, 107, "第 107 章")
	half := progress.snapshot()
	if half.Remaining != 107 {
		t.Fatalf("unexpected remaining chapters: %d", half.Remaining)
	}
	if percent := progress.percent(); percent != 66 {
		t.Fatalf("unexpected half percent: %d", percent)
	}

	progress.mu.Lock()
	progress.intervals = []time.Duration{30 * time.Second}
	progress.mu.Unlock()
	if snapshot := progress.snapshot(); snapshot.EtaSeconds != 107*30 {
		t.Fatalf("unexpected single book eta: %d", snapshot.EtaSeconds)
	}

	progress.completeBook(ref)
	if percent := progress.percent(); percent != 98 {
		t.Fatalf("unexpected completed percent: %d", percent)
	}
}

func TestChapterProgressThrottlesRapidSkippedChapters(t *testing.T) {
	progress := newChapterProgress(1, 0)
	ref := model.DetailRef{SiteCode: "uaa", SourceID: "book-1", Title: "长夜将明"}
	progress.startBook(ref)

	if !progress.update(ref, "长夜将明", 10, 0, 0, "") {
		t.Fatal("book start should be reported")
	}
	if progress.update(ref, "长夜将明", 10, 1, 1, "第 1 章") {
		t.Fatal("rapid skipped chapter should be throttled")
	}
	if progress.update(ref, "长夜将明", 10, 2, 2, "第 2 章") {
		t.Fatal("rapid skipped chapter should be throttled")
	}
	if !progress.update(ref, "长夜将明", 10, 10, 10, "第 10 章") {
		t.Fatal("final chapter should always be reported")
	}
}
