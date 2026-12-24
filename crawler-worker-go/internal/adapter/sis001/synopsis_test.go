package sis001

import (
	"strings"
	"testing"

	"file-sync-system/crawler-worker-go/internal/model"
)

func chapter(title, text string) model.Chapter {
	return model.Chapter{Title: title, ContentText: text}
}

func TestIsSynopsisArticleDetectsEnumeratedPost(t *testing.T) {
	chapters := make([]model.Chapter, 0, 25)
	for index := 0; index < 25; index++ {
		chapters = append(chapters, chapter(
			"一、陆明",
			strings.Repeat("人物介绍内容。", 40), // 约 300 字
		))
	}
	article := model.Article{
		Title:       "爱与欲的年华 剧情梗概",
		ContentText: strings.Repeat("正文", 100) + "链接:点击这里",
		Chapters:    chapters,
	}
	if !IsSynopsisArticle(article) {
		t.Fatal("≥20 章且平均字数很低、标题含梗概，应判定为梗概帖")
	}
}

func TestIsSynopsisArticleKeepsNormalShortBook(t *testing.T) {
	chapters := []model.Chapter{
		chapter("第1章 因果与交易", strings.Repeat("正文内容", 400)),
		chapter("第2章 让姐姐帮你吧", strings.Repeat("正文内容", 380)),
		chapter("第3章 夜色", strings.Repeat("正文内容", 420)),
	}
	article := model.Article{Title: "爱与欲的年华", ContentText: strings.Repeat("正文内容", 1200), Chapters: chapters}
	if IsSynopsisArticle(article) {
		t.Fatal("正常的短章不应该因为标题形如「第N章:xxx」被误判")
	}
}

func TestIsSynopsisArticleRequiresTwoSignals(t *testing.T) {
	chapters := make([]model.Chapter, 0, 12)
	for index := 0; index < 12; index++ {
		chapters = append(chapters, chapter("第"+strings.Repeat("一", index+1)+"章", strings.Repeat("正文", 900)))
	}
	article := model.Article{Title: "普通书名", ContentText: strings.Repeat("正文", 3000), Chapters: chapters}
	if IsSynopsisArticle(article) {
		t.Fatal("只命中一个信号时不应判定为梗概帖")
	}
}

func TestIsSynopsisArticleIgnoresSingleChapterPost(t *testing.T) {
	article := model.Article{
		Title:       "第1章 梗概",
		ContentText: strings.Repeat("正文", 100),
		Chapters:    []model.Chapter{chapter("第1章 梗概", strings.Repeat("正文", 100))},
	}
	if IsSynopsisArticle(article) {
		t.Fatal("单章帖不参与梗概判定")
	}
}
