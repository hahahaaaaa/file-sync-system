package verification

import (
	"errors"
	"strings"
	"testing"

	"file-sync-system/crawler-worker-go/internal/model"
)

func TestPayloadLooksLikeVerificationDetectsCloudflareTitle(t *testing.T) {
	if !PayloadLooksLikeVerification("Just a moment...", "") {
		t.Fatal("expected Cloudflare title to be detected")
	}
}

func TestPayloadLooksLikeVerificationDetectsCloudflareContent(t *testing.T) {
	if !PayloadLooksLikeVerification("小说标题", "Checking your browser before accessing sis001.com Cloudflare Ray ID") {
		t.Fatal("expected Cloudflare content to be detected")
	}
}

func TestPayloadLooksLikeVerificationIgnoresNormalContent(t *testing.T) {
	if PayloadLooksLikeVerification("正常标题", "第一章\n\n这里是真正的小说正文,不包含任何安全验证提示。") {
		t.Fatal("unexpected verification detection")
	}
}

func TestPayloadLooksLikeVerificationIgnoresLongNormalContentWithMarker(t *testing.T) {
	content := strings.Repeat("这里是正常小说正文，角色偶尔提到请先完成验证，但不是验证页面。\n", 80)
	if PayloadLooksLikeVerification("正常标题", content) {
		t.Fatal("unexpected long content verification detection")
	}
}

func TestPageSignalsRequireVerificationDetectsHiddenCloudflareArtifact(t *testing.T) {
	html := "<script src='/cdn-cgi/challenge-platform/h/b/orchestrate/jsch/v1'></script>"
	if !PageSignalsRequireVerification("sis001.com", "", html, false, false) {
		t.Fatal("expected hidden artifact to be detected")
	}
}

func TestPageSignalsRequireVerificationIgnoresMarkerWhenNormalSelectorExists(t *testing.T) {
	visibleText := "第一章 这里是正常正文，请先完成验证只是正文台词。"
	html := "<div class='article'>第一章</div>"
	if PageSignalsRequireVerification("小说正文", visibleText, html, true, false) {
		t.Fatal("unexpected verification detection when normal evidence exists")
	}
}

func TestRejectVerificationArticleRaisesBeforeSave(t *testing.T) {
	err := RejectVerificationArticle(model.Article{
		SiteCode:    "sis001",
		SourceID:    "1001",
		SourceURL:   "https://sis001.com/forum/thread-1001-1-1.html",
		Title:       "Just a moment...",
		ContentText: "",
	})
	if !IsRequiredError(err) {
		t.Fatalf("expected required error, got %v", err)
	}
}

func TestRejectVerificationChapterRaisesBeforeSave(t *testing.T) {
	err := RejectVerificationChapter(
		model.Article{SiteCode: "uaa", SourceID: "novel-1", Title: "小说标题"},
		model.Chapter{
			SourceID:    "chapter-1",
			ChapterNo:   1,
			Title:       "第一章",
			ContentText: "Please verify you are human before accessing this page.",
			SourceURL:   "https://www.uaa.com/novel/chapter?id=chapter-1",
		},
	)
	if !IsRequiredError(err) {
		t.Fatalf("expected required error, got %v", err)
	}
}

func TestTargetClosedErrorDetectionMatchesPlaywrightMessage(t *testing.T) {
	err := errors.New("Page.goto: Target page, context or browser has been closed")
	if !IsTargetClosedError(err) {
		t.Fatal("expected target closed error")
	}
}
