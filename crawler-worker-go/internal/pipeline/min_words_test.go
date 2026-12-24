package pipeline

import (
	"testing"

	"file-sync-system/crawler-worker-go/internal/model"
)

func TestMinChapterWordsDefault(t *testing.T) {
	if got := minChapterWords(map[string]any{}); got != defaultMinChapterWords {
		t.Fatalf("缺省应为 %d，实际 %d", defaultMinChapterWords, got)
	}
	if got := minChapterWords(map[string]any{"options": map[string]any{}}); got != defaultMinChapterWords {
		t.Fatalf("options 缺字段应为 %d，实际 %d", defaultMinChapterWords, got)
	}
}

func TestMinChapterWordsOverride(t *testing.T) {
	cases := []struct {
		name  string
		value any
		want  int
	}{
		{"float64（JSON 解出来）", float64(250), 250},
		{"int", 300, 300},
		{"字符串", "350", 350},
		{"零表示不过滤", 0.0, 0},
		{"非法字符串回退默认", "abc", defaultMinChapterWords},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			request := map[string]any{"options": map[string]any{"minChapterWords": tc.value}}
			if got := minChapterWords(request); got != tc.want {
				t.Fatalf("want %d, got %d", tc.want, got)
			}
		})
	}
}

func TestChapterBodyWordsIgnoresWhitespace(t *testing.T) {
	chapter := model.Chapter{ContentText: "  你好 世界\n\t第二行  "}
	// 去空白后：你好世界第二行 = 7 个字符
	if got := chapterBodyWords(chapter); got != 7 {
		t.Fatalf("want 7, got %d", got)
	}
	// 正文为空时回退 contentMarkdown
	chapter = model.Chapter{ContentMarkdown: "甲乙丙"}
	if got := chapterBodyWords(chapter); got != 3 {
		t.Fatalf("want 3, got %d", got)
	}
}

func TestTooShortChapterLogEntryMessage(t *testing.T) {
	entry := tooShortChapterLogEntry(12, "短章", 312, 400, 3, 120)
	if len(entry) != 1 {
		t.Fatalf("want 1 entry, got %d", len(entry))
	}
	if entry[0]["phase"] != "skipped" || entry[0]["level"] != "WARN" {
		t.Fatalf("等级/阶段不对: %#v", entry[0])
	}
	want := "跳过第 12 章：短章 — 正文 312 字 < 400 字（3/120）"
	if entry[0]["message"] != want {
		t.Fatalf("message = %q, want %q", entry[0]["message"], want)
	}
}
