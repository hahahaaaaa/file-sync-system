package pipeline

import (
	"errors"
	"net/http"
	"strings"
	"testing"
	"unicode/utf8"

	"file-sync-system/crawler-worker-go/internal/backend"
	"file-sync-system/crawler-worker-go/internal/model"
)

// 系列合并后的文章级正文只是预览，保存前要裁掉重复的全文，否则请求体会被后端拒收。
func TestTrimRedundantArticleContentTrimsArticleLevelPreview(t *testing.T) {
	longText := strings.Repeat("正", maxArticleLevelContentBytes)
	article := model.Article{
		ContentText:     longText,
		ContentMarkdown: longText,
		ContentHTML:     "<p>huge</p>",
		Chapters: []model.Chapter{
			{Title: "第1章", ContentText: "正文一", ContentMarkdown: "正文一"},
			{Title: "第2章", ContentText: "正文二", ContentMarkdown: "**正文二**"},
		},
	}

	trimmed := trimRedundantArticleContent(article)
	if len(trimmed.ContentText) > maxArticleLevelContentBytes {
		t.Fatalf("文章级正文未裁剪：%d 字节", len(trimmed.ContentText))
	}
	if !utf8.ValidString(trimmed.ContentText) {
		t.Fatal("裁剪后不是合法 UTF-8")
	}
	if trimmed.ContentMarkdown != trimmed.ContentText {
		t.Fatalf("markdown 预览未同步裁剪：%d 字节", len(trimmed.ContentMarkdown))
	}
	if trimmed.ContentHTML != "" {
		t.Fatal("文章级 HTML 应清空")
	}
	if trimmed.Chapters[0].ContentMarkdown != "" {
		t.Fatal("与 text 相同的章节 markdown 应省略")
	}
	if trimmed.Chapters[1].ContentMarkdown != "**正文二**" {
		t.Fatalf("不同的章节 markdown 不能丢：%q", trimmed.Chapters[1].ContentMarkdown)
	}
	if trimmed.Chapters[0].ContentText != "正文一" || trimmed.Chapters[1].ContentText != "正文二" {
		t.Fatal("章节正文不能被裁剪")
	}
}

func TestTrimRedundantArticleContentKeepsSingleArticleBody(t *testing.T) {
	body := strings.Repeat("正", maxArticleLevelContentBytes)
	article := model.Article{ContentText: body, ContentMarkdown: body, ContentHTML: "<p>x</p>"}
	trimmed := trimRedundantArticleContent(article)
	if trimmed.ContentText != body || trimmed.ContentHTML != "<p>x</p>" {
		t.Fatal("没有章节时不能动正文")
	}
}

// 后端业务失败（HTTP 200 + success:false）只应影响当前文章，不能终止整个任务。
func TestIsPerArticleSaveError(t *testing.T) {
	cases := []struct {
		name string
		err  error
		want bool
	}{
		{"business failure", &backend.APIError{Method: http.MethodPost, Path: "/api/crawler/internal/articles", StatusCode: http.StatusOK, Message: "系统内部错误"}, true},
		{"bad request", &backend.APIError{StatusCode: http.StatusBadRequest}, true},
		{"too large", &backend.APIError{StatusCode: http.StatusRequestEntityTooLarge}, true},
		{"server error", &backend.APIError{StatusCode: http.StatusInternalServerError}, false},
		{"network error", errors.New("connection refused"), false},
	}
	for _, tc := range cases {
		if got := isPerArticleSaveError(tc.err); got != tc.want {
			t.Errorf("%s: got %v, want %v", tc.name, got, tc.want)
		}
	}
}
