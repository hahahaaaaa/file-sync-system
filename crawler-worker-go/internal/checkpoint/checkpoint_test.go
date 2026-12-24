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

func TestFilterRefsDropsBlacklistedRefAndRealignsIndexes(t *testing.T) {
	ctx := context.Background()
	cp := New(config.Config{CheckpointPrefix: "crawler:task"}, "45", newMemoryStore())
	refs := []model.DetailRef{
		{SiteCode: "uaa", SourceID: "1"},
		{SiteCode: "uaa", SourceID: "2"},
		{SiteCode: "uaa", SourceID: "banned"},
		{SiteCode: "uaa", SourceID: "4"},
		{SiteCode: "uaa", SourceID: "5"},
	}
	must(t, cp.SaveRefs(ctx, refs, true))
	// 前两条已成功（任务 26 的现场：successCount=2、nextIndex=2，白名单书正好排在下一条）。
	must(t, cp.MarkSuccess(ctx, 0, refs[0], 1))
	must(t, cp.MarkSuccess(ctx, 1, refs[1], 1))
	// 第 4 条（下标 3）失败过：失败点记的是绝对下标 3，过滤后它应变成 2。
	must(t, cp.MarkFailure(ctx, 3, refs[3], "详情失败"))
	// 把水位退回到 2，模拟「白名单书正好是下一条」的现场（任务 26）。
	cp.State.NextIndex = 2

	removed, err := cp.FilterRefs(ctx, func(ref model.DetailRef) bool {
		return ref.SourceID == "banned"
	})
	must(t, err)

	if len(removed) != 1 || removed[0].SourceID != "banned" {
		t.Fatalf("应剔除白名单条目，实际 %#v", removed)
	}
	if len(cp.Refs()) != 4 || cp.State.Total != 4 {
		t.Fatalf("refs 应剩 4 条: %#v", cp.State.Refs)
	}
	for _, ref := range cp.Refs() {
		if ref.SourceID == "banned" {
			t.Fatal("白名单条目仍在 refs 里")
		}
	}
	// 被剔除的 refs[2] 从来没有处理过（水位是 2），所以过滤后水位仍应是 2。
	if cp.NextIndex() != 2 {
		t.Fatalf("续跑起点应为 2（已成功的两条都在水位前），实际 %d", cp.NextIndex())
	}
	failed, ok := cp.FailedRefs()[RefKey(refs[3])]
	if !ok {
		t.Fatalf("失败条目应保留: %#v", cp.FailedRefs())
	}
	if failed.Index != 2 {
		t.Fatalf("失败点下标应重排为 2，实际 %d", failed.Index)
	}
	if cp.State.SuccessCount != 2 || cp.RetryStartIndex() == nil || *cp.RetryStartIndex() != 2 {
		t.Fatalf("unexpected state: %#v", cp.State)
	}
}

// 任务 26 的现场：白名单条目正好排在续跑水位（nextIndex）之后的第一条。
// 过滤后水位必须落在过滤前的同一位置（前面已处理 2 条 → 过滤后仍是 2），
// 不能因为「下标 2 的元素被删了」把水位也算进去，否则会跳过一本没处理过的书。
func TestFilterRefsKeepsWatermarkAtSamePositionWhenBlacklistedIsNext(t *testing.T) {
	ctx := context.Background()
	cp := New(config.Config{CheckpointPrefix: "crawler:task"}, "48", newMemoryStore())
	refs := []model.DetailRef{
		{SiteCode: "uaa", SourceID: "done-1"},
		{SiteCode: "uaa", SourceID: "done-2"},
		{SiteCode: "uaa", SourceID: "banned"},
		{SiteCode: "uaa", SourceID: "next-1"},
		{SiteCode: "uaa", SourceID: "next-2"},
	}
	must(t, cp.SaveRefs(ctx, refs, true))
	must(t, cp.MarkSuccess(ctx, 0, refs[0], 1))
	must(t, cp.MarkSuccess(ctx, 1, refs[1], 1))

	removed, err := cp.FilterRefs(ctx, func(ref model.DetailRef) bool { return ref.SourceID == "banned" })
	must(t, err)
	if len(removed) != 1 {
		t.Fatalf("应剔除 1 条，实际 %d", len(removed))
	}
	if cp.NextIndex() != 2 {
		t.Fatalf("续跑起点应仍为 2（白名单条目本来就没处理），实际 %d", cp.NextIndex())
	}
	if got := cp.Refs()[cp.NextIndex()].SourceID; got != "next-1" {
		t.Fatalf("续跑应从未处理的 next-1 开始，实际 %s", got)
	}
}

func TestFilterRefsIsNoopWhenNothingMatches(t *testing.T) {
	ctx := context.Background()
	cp := New(config.Config{CheckpointPrefix: "crawler:task"}, "46", newMemoryStore())
	refs := []model.DetailRef{
		{SiteCode: "uaa", SourceID: "1"},
		{SiteCode: "uaa", SourceID: "2"},
	}
	must(t, cp.SaveRefs(ctx, refs, true))
	must(t, cp.MarkSuccess(ctx, 0, refs[0], 1))

	removed, err := cp.FilterRefs(ctx, func(ref model.DetailRef) bool { return ref.SourceID == "none" })
	must(t, err)
	if len(removed) != 0 || len(cp.Refs()) != 2 || cp.NextIndex() != 1 {
		t.Fatalf("未命中时不应改动 checkpoint: %#v", cp.State)
	}

	// 没有白名单（nil 判定函数）时同样不动。
	removed, err = cp.FilterRefs(ctx, nil)
	must(t, err)
	if len(removed) != 0 || len(cp.Refs()) != 2 {
		t.Fatalf("nil 判定函数不应改动 checkpoint: %#v", cp.State)
	}
}

func TestFilterRefsDropsSuccessKeyOfRemovedRefWithoutRecount(t *testing.T) {
	ctx := context.Background()
	cp := New(config.Config{CheckpointPrefix: "crawler:task"}, "47", newMemoryStore())
	refs := []model.DetailRef{
		{SiteCode: "uaa", SourceID: "kept"},
		{SiteCode: "uaa", SourceID: "banned"},
	}
	must(t, cp.SaveRefs(ctx, refs, true))
	must(t, cp.MarkSuccess(ctx, 0, refs[0], 1))
	must(t, cp.MarkSuccess(ctx, 1, refs[1], 1))

	_, err := cp.FilterRefs(ctx, func(ref model.DetailRef) bool { return ref.SourceID == "banned" })
	must(t, err)

	if cp.SuccessIDs()[RefKey(refs[1])] {
		t.Fatal("被剔除条目的成功 key 应清掉，否则续跑会把它当已完成")
	}
	if cp.State.SuccessCount != 1 {
		t.Fatalf("成功计数应只剩仍在 refs 里的 1 条，实际 %d", cp.State.SuccessCount)
	}
	if cp.NextIndex() != 1 {
		t.Fatalf("续跑起点应为 1，实际 %d", cp.NextIndex())
	}
}

func must(t *testing.T, err error) {
	t.Helper()
	if err != nil {
		t.Fatal(err)
	}
}
