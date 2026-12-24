package uaa

import "testing"

func TestComicIDFromRequest(t *testing.T) {
	cases := []struct {
		name    string
		request map[string]any
		want    string
	}{
		{
			name:    "path style",
			request: map[string]any{"scope": map[string]any{"startUrl": "https://www.uaa.com/comic/1126286141063041024"}},
			want:    "1126286141063041024",
		},
		{
			name:    "intro htm query",
			request: map[string]any{"scope": map[string]any{"startUrl": "https://www.uaa.com/comic/intro.htm?id=1126286141063041024"}},
			want:    "1126286141063041024",
		},
		{
			name:    "intro htm with extra query",
			request: map[string]any{"scope": map[string]any{"startUrl": "https://www.uaa.com/comic/intro.htm?from=home&id=1126286141063041024&tab=1"}},
			want:    "1126286141063041024",
		},
		{
			name:    "bare id with spaces",
			request: map[string]any{"scope": map[string]any{"startUrl": "  1126286141063041024  "}},
			want:    "1126286141063041024",
		},
		{
			name: "options comicId takes priority",
			request: map[string]any{
				"options": map[string]any{"comicId": "42"},
				"scope":   map[string]any{"startUrl": "https://www.uaa.com/comic/intro.htm?id=99"},
			},
			want: "42",
		},
		{
			name:    "no id in url",
			request: map[string]any{"scope": map[string]any{"startUrl": "https://www.uaa.com/comic/intro.htm"}},
			want:    "",
		},
		{
			name:    "empty request",
			request: map[string]any{},
			want:    "",
		},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			if got := comicIDFromRequest(tc.request); got != tc.want {
				t.Fatalf("comicIDFromRequest() = %q, want %q", got, tc.want)
			}
		})
	}
}

func TestDedupeCatalogChapters(t *testing.T) {
	chapter := func(id, title string, no int) ReadCatalogChapter {
		return ReadCatalogChapter{ChapterID: id, Title: title, ChapterNo: no}
	}

	t.Run("keeps first occurrence and counts duplicates", func(t *testing.T) {
		in := []ReadCatalogChapter{
			chapter("c1", "第1话", 1),
			chapter("c2", "第2话", 2),
			chapter("c1", "第1话（重复）", 1),
			chapter("c3", "第3话", 3),
			chapter("c2", "第2话（重复）", 2),
		}
		out, dup := dedupeCatalogChapters(in)
		if dup != 2 {
			t.Fatalf("duplicates = %d, want 2", dup)
		}
		if len(out) != 3 {
			t.Fatalf("kept = %d, want 3", len(out))
		}
		got := []string{out[0].ChapterID, out[1].ChapterID, out[2].ChapterID}
		want := []string{"c1", "c2", "c3"}
		for i := range want {
			if got[i] != want[i] {
				t.Fatalf("order = %v, want %v", got, want)
			}
		}
		if out[0].Title != "第1话" {
			t.Fatalf("kept title = %q, want first occurrence", out[0].Title)
		}
	})

	t.Run("keeps entries without chapter id", func(t *testing.T) {
		in := []ReadCatalogChapter{chapter("", "无 ID 一", 1), chapter("", "无 ID 二", 2)}
		out, dup := dedupeCatalogChapters(in)
		if dup != 0 || len(out) != 2 {
			t.Fatalf("dup=%d kept=%d, want 0 and 2", dup, len(out))
		}
	})

	t.Run("short catalog untouched", func(t *testing.T) {
		in := []ReadCatalogChapter{chapter("c1", "第1话", 1)}
		out, dup := dedupeCatalogChapters(in)
		if dup != 0 || len(out) != 1 {
			t.Fatalf("dup=%d kept=%d", dup, len(out))
		}
	})
}

func TestDedupeCatalogChaptersByTitleAndNo(t *testing.T) {
	chapter := func(id, title string, no int) ReadCatalogChapter {
		return ReadCatalogChapter{ChapterID: id, Title: title, ChapterNo: no}
	}
	// 站点常见：同一话用不同 id 重复返回（分卷/推荐位重叠），按「标题+话号」也应跳过。
	in := []ReadCatalogChapter{
		chapter("c1", "第1话 开端", 1),
		chapter("c2", "第2话 冲突", 2),
		chapter("c9", "第1话 开端", 1),
		chapter("c10", " 第2话   冲突 ", 2),
	}
	out, dup := dedupeCatalogChapters(in)
	if dup != 2 || len(out) != 2 {
		t.Fatalf("dup=%d kept=%d, want 2 and 2", dup, len(out))
	}
	if out[0].ChapterID != "c1" || out[1].ChapterID != "c2" {
		t.Fatalf("kept ids = %q,%q", out[0].ChapterID, out[1].ChapterID)
	}
}
