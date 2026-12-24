package uaa

import (
	"errors"
	"strings"
	"testing"
)

func TestIllustrationsPreserveOrderAndFailures(t *testing.T) {
	const src = "https://example.org/a.jpg"
	calls := 0
	lines, _, images := inlineChapterImages([]string{
		"开头", "<img src='" + src + "'>", "正文", "[img]https://example.org/b.png[/img]", src, "末尾",
	}, func(url string) (CoverData, error) {
		calls++
		if url != src {
			return CoverData{}, errors.New("offline")
		}
		return CoverData{MimeType: "image/jpeg", Base64: "AQ=="}, nil
	})
	if calls != 2 || strings.Join(lines, "|") != "开头|[插图]|正文|[插图]|[插图]|末尾" ||
		len(images) != 3 || images[0].Base64 != "AQ==" || images[1].Base64 != "" ||
		images[1].SourceURL != "https://example.org/b.png" || images[2].Order != 3 || images[2].Base64 != "AQ==" {
		t.Fatalf("calls=%d lines=%v images=%v", calls, lines, images)
	}
}

func TestIllustrationsKeepImageOnlyParagraph(t *testing.T) {
	chapter, err := (&Adapter{}).ParseChapterHTML(ChapterRef{ID: "1"},
		`<div class="reader-body"><p>正文</p><p><img src="https://example.org/a.png"></p><p>尾声</p></div>`, 1, "书", "作者")
	if err != nil || chapter.ContentText != "正文\n[插图]\n尾声" || len(chapter.Images) != 1 {
		t.Fatalf("chapter=%+v err=%v", chapter, err)
	}
}
