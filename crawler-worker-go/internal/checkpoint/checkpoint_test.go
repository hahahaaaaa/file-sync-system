package checkpoint

import (
	"context"
	"encoding/json"
	"testing"

	"file-sync-system/crawler-worker-go/internal/config"
	"file-sync-system/crawler-worker-go/internal/model"
)

func TestFailedRefsTrackEarliestRetryIndex(t *testing.T) {
	ctx := context.Background()
	cp := New(config.Config{CheckpointPrefix: "crawler:task"}, "42", newMemoryStore())
	refs := []model.DetailRef{
		{SiteCode: "sis001", SourceID: "100", SourceURL: "https://sis001.com/forum/thread-100-1-1.html"},
		{SiteCode: "sis001", SourceID: "101", SourceURL: "https://sis001.com/forum/thread-101-1-1.html"},
		{SiteCode: "sis001", SourceID: "102", SourceURL: "https://sis001.com/forum/thread-102-1-1.html"},
	}
	must(t, cp.SaveRefs(ctx, refs, true))
	must(t, cp.MarkSuccess(ctx, 0, refs[0], 1))
	must(t, cp.MarkFailure(ctx, 2, refs[2], "详情失败"))
	must(t, cp.MarkFailure(ctx, 1, refs[1], "验证失败"))

	if *cp.RetryStartIndex() != 1 {
		t.Fatalf("unexpected retry start index: %v", cp.RetryStartIndex())
	}
	if cp.NextIndex() != 3 || cp.State.SuccessCount != 1 {
		t.Fatalf("unexpected state: %#v", cp.State)
	}
	if _, ok := cp.FailedRefs()[RefKey(refs[1])]; !ok {
		t.Fatalf("missing failed ref: %#v", cp.FailedRefs())
	}
}

func TestMarkSuccessRemovesFailureWithoutDoubleCounting(t *testing.T) {
	ctx := context.Background()
	cp := New(config.Config{CheckpointPrefix: "crawler:task"}, "43", newMemoryStore())
	ref := model.DetailRef{SiteCode: "uaa", SourceID: "200", SourceURL: "https://www.uaa.com/novel/intro?id=200"}
	must(t, cp.SaveRefs(ctx, []model.DetailRef{ref}, true))
	must(t, cp.MarkFailure(ctx, 0, ref, "临时失败"))
	must(t, cp.MarkSuccess(ctx, 0, ref, 2))
	must(t, cp.MarkSuccess(ctx, 0, ref, 2))

	if cp.State.SuccessCount != 2 || len(cp.FailedRefs()) != 0 || cp.NextIndex() != 1 {
		t.Fatalf("unexpected state: %#v", cp.State)
	}
}

func TestMarkSkippedCountsAsCompletedRef(t *testing.T) {
	ctx := context.Background()
	cp := New(config.Config{CheckpointPrefix: "crawler:task"}, "44", newMemoryStore())
	ref := model.DetailRef{SiteCode: "uaa", SourceID: "201", SourceURL: "https://www.uaa.com/novel/intro?id=201"}
	must(t, cp.SaveRefs(ctx, []model.DetailRef{ref}, true))
	must(t, cp.MarkSkipped(ctx, 0, ref))
	must(t, cp.MarkSkipped(ctx, 0, ref))

	if cp.State.SuccessCount != 1 || !cp.SuccessIDs()[RefKey(ref)] || cp.NextIndex() != 1 {
		t.Fatalf("unexpected state: %#v", cp.State)
	}
}

func TestDetailRefRoundtripPreservesNestedChapterRefs(t *testing.T) {
	ref := model.DetailRef{
		SiteCode:          "sis001",
		SourceID:          "series",
		SourceURL:         "https://sis001.com/forum/thread-1-1-1.html",
		Title:             "合集",
		Tags:              []string{"文学作者区"},
		SourceUpdatedAt:   "2026-05-07T15:54+08:00",
		SourceUpdatedText: "2026-5-7 15:54",
		SourceUpdatedKind: "lastpost",
		ChapterRefs: []model.DetailRef{
			{SiteCode: "sis001", SourceID: "ch1", SourceURL: "https://sis001.com/forum/thread-2-1-1.html"},
		},
	}
	encoded, err := json.Marshal(ref)
	must(t, err)
	var restored model.DetailRef
	must(t, json.Unmarshal(encoded, &restored))

	if restored.SourceID != ref.SourceID || restored.Tags[0] != "文学作者区" || restored.ChapterRefs[0].SourceID != "ch1" {
		t.Fatalf("unexpected restored ref: %#v", restored)
	}
}

func must(t *testing.T, err error) {
	t.Helper()
	if err != nil {
		t.Fatal(err)
	}
}
