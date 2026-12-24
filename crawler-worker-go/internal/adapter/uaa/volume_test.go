package uaa

import (
	"testing"
)

// 2026-12-14 实测结构：《赘婿的荣耀》目录是「卷(type=2) → 章节(type=1)」，
// 每卷内部章号都从「第1章」重新开始。旧实现只收 type==1，卷信息全丢。
func TestFlattenChapterMenusKeepsVolumeContext(t *testing.T) {
	menus := []uaaAPIMenu{
		{
			ID: "vol-1", Type: 2, Title: "第一卷", Sort: 1,
			Children: []uaaAPIMenu{
				{ID: "c-1", Type: 1, Title: "第1章", Sort: 2},
				{ID: "c-2", Type: 1, Title: "第2章", Sort: 3},
			},
		},
		{
			ID: "vol-2", Type: 2, Title: "第二卷", Sort: 4,
			Children: []uaaAPIMenu{
				{ID: "c-3", Type: 1, Title: "第1章", Sort: 5},
			},
		},
	}

	refs := flattenChapterMenus(menus, false)

	if len(refs) != 3 {
		t.Fatalf("应得到 3 个章节（卷本身不进 refs），实际 %d", len(refs))
	}
	want := []struct {
		id, volID, volTitle string
		volNo               int
	}{
		{"c-1", "vol-1", "第一卷", 1},
		{"c-2", "vol-1", "第一卷", 1},
		{"c-3", "vol-2", "第二卷", 2},
	}
	for i, w := range want {
		ref := refs[i]
		if ref.ID != w.id {
			t.Fatalf("第 %d 条章节 id 应为 %s，实际 %s", i, w.id, ref.ID)
		}
		if ref.VolumeSourceID != w.volID || ref.VolumeTitle != w.volTitle || ref.VolumeNo != w.volNo {
			t.Fatalf("第 %d 条卷信息错误: id=%s no=%d title=%s",
				i, ref.VolumeSourceID, ref.VolumeNo, ref.VolumeTitle)
		}
	}
}

func TestFlattenChapterMenusWithoutVolumesLeavesEmpty(t *testing.T) {
	menus := []uaaAPIMenu{
		{ID: "c-1", Type: 1, Title: "第1章", Sort: 1},
		{ID: "c-2", Type: 1, Title: "第2章", Sort: 2},
	}
	refs := flattenChapterMenus(menus, false)
	if len(refs) != 2 {
		t.Fatalf("无分卷目录应保留全部章节，实际 %d", len(refs))
	}
	for _, ref := range refs {
		if ref.VolumeSourceID != "" || ref.VolumeNo != 0 || ref.VolumeTitle != "" {
			t.Fatalf("无分卷时卷字段应保持零值: %#v", ref)
		}
	}
}

// chapter_no 必须全书唯一连续：不能沿用目录 sort（分卷书每卷 sort 起点不同，会重号+跳号）。
func TestBackfillReservesFlatAndVolumeChaptersBeforeFetch(t *testing.T) {
	refs := []uaaAPIChapterRef{
		{ID: "flat", Sort: 1},
		{ID: "volume-a", VolumeSourceID: "a", Sort: 1},
		{ID: "volume-b", VolumeSourceID: "b", Sort: 1},
	}
	var got []ChapterVolumeInfo
	options := ParseDetailOptions{BackfillVolumes: func(site, novel string, items []ChapterVolumeInfo) error {
		got = items
		return nil
	}}
	backfillChapterVolumes(options, SiteCode, "book", refs, true)
	if len(got) != len(refs) {
		t.Fatalf("missing catalog items: %v", got)
	}
	for i, item := range got {
		if item.SourceID != refs[i].ID || item.SourceSeq != i+1 || item.ChapterNo != i+1 {
			t.Fatalf("wrong source position: %+v", item)
		}
	}
	backfillChapterVolumes(options, SiteCode, "book", refs, false)
	if len(got) != 2 || got[0].SourceSeq != 0 || got[1].SourceSeq != 0 {
		t.Fatalf("guest catalog must not renumber the book: %v", got)
	}
}

func TestChapterSequenceIsContinuousAcrossVolumes(t *testing.T) {
	refs := []uaaAPIChapterRef{
		{ID: "c-1", Sort: 1}, {ID: "c-2", Sort: 2}, // 第一卷
		{ID: "c-3", Sort: 29}, {ID: "c-4", Sort: 30}, // 第二卷（sort 直接从 29 起）
	}
	seq := chapterSequence(refs)
	if len(seq) != len(refs) {
		t.Fatalf("序列长度应与章节数一致: %d vs %d", len(seq), len(refs))
	}
	for i, got := range seq {
		if got != i+1 {
			t.Fatalf("第 %d 个章号应为 %d，实际 %d", i, i+1, got)
		}
	}
}

func TestBuildAPIChapterCarriesVolumeFields(t *testing.T) {
	ref := uaaAPIChapterRef{
		ID: "c-9", Title: "第1章",
		VolumeSourceID: "vol-7", VolumeNo: 7, VolumeTitle: "第七卷",
	}
	data := uaaAPIChapter{ID: "c-9", Title: "第1章", Lines: []string{"正文"}}

	chapter := buildAPIChapter(ref, data, 120, "作者")

	if chapter.VolumeSourceID != "vol-7" || chapter.VolumeNo != 7 || chapter.VolumeTitle != "第七卷" {
		t.Fatalf("章节应带上卷信息: %#v", chapter)
	}
	if chapter.ChapterNo != 120 {
		t.Fatalf("章号应使用传入的序列号，实际 %d", chapter.ChapterNo)
	}
}
