package sis001

import (
	"regexp"
	"strings"

	"file-sync-system/crawler-worker-go/internal/model"
	htmltext "file-sync-system/crawler-worker-go/internal/text"
)

// 梗概/目录/人物/设定帖识别（§B3.4）。
//
// 判定单位是「整个来源帖」，不是单个章节：同一本书里正常的短章不会因为标题形如
// `第30章:让姐姐帮你吧` 被误判。满足任意两条即判定为梗概帖。
var (
	synopsisTitleKeywords = []string{"目录", "简介", "梗概", "人物", "设定", "合集", "索引", "汇总"}
	enumeratedHeadingRe   = regexp.MustCompile(`^[一二三四五六七八九十百]+[、.．]`)
	synopsisChapterRe     = regexp.MustCompile(`^第[0-9零一二三四五六七八九十百千两]+[章节话回]`)
)

const (
	synopsisMinChapters  = 20
	synopsisAvgWords     = 800
	synopsisShortChapter = 600
	synopsisHeadingRatio = 0.8
)

// IsSynopsisArticle 判断一个来源帖的解析结果是否为简介/目录/人物帖。
// 帖子内容已按章节切开时才有意义，因此单章帖一律返回 false。
func IsSynopsisArticle(article model.Article) bool {
	chapters := article.Chapters
	if len(chapters) < 2 {
		return false
	}
	hits := 0

	// ① 切出 ≥20 章且平均字数 <800：一个帖子被切成上百个几百字的「章」。
	totalWords := 0
	for _, chapter := range chapters {
		if chapter.ContentHash == "" && strings.TrimSpace(chapter.ContentText) == "" {
			continue
		}
		totalWords += htmltext.WordCount(chapter.ContentText)
	}
	avgWords := totalWords / len(chapters)
	if len(chapters) >= synopsisMinChapters && avgWords < synopsisAvgWords {
		hits++
	}

	// ② 标题含目录/简介/梗概/人物/设定等词。
	title := strings.ToLower(strings.TrimSpace(article.Title))
	for _, keyword := range synopsisTitleKeywords {
		if strings.Contains(title, keyword) {
			hits++
			break
		}
	}

	// ③ 章节标题大量形如「一、xxx」，或「第NN章:xxx 且正文 <600 字」。
	headingLike := 0
	for _, chapter := range chapters {
		chapterTitle := strings.TrimSpace(chapter.Title)
		switch {
		case enumeratedHeadingRe.MatchString(chapterTitle):
			headingLike++
		case synopsisChapterRe.MatchString(chapterTitle) && htmltext.WordCount(chapter.ContentText) < synopsisShortChapter:
			headingLike++
		}
	}
	if float64(headingLike)/float64(len(chapters)) >= synopsisHeadingRatio {
		hits++
	}

	// ④ 正文反复出现论坛导航文本（复制粘贴的目录帖常见）。
	if strings.Contains(article.ContentText, "点击这里") {
		hits++
	}

	return hits >= 2
}
