package main

import (
	"strings"

	"file-sync-system/crawler-worker-go/internal/adapter/sis001"
	"file-sync-system/crawler-worker-go/internal/model"
	htmltext "file-sync-system/crawler-worker-go/internal/text"
)

// 本文件把「一篇存量文章」算成一份清理计划：标题怎么改、章节怎么重切、是否需要重抓。
// 规则全部来自 internal/adapter/sis001（R1–R15），保证与新抓一致。

const (
	titleActionOK      = "ok"
	titleActionFix     = "fix"
	titleActionRefetch = "refetch"
)

type articlePlan struct {
	ID          int64
	SourceID    string
	SourceURL   string
	ForumID     string
	ForumName   string
	Author      string
	WordCount   int
	TitleBefore string
	TitleAfter  string
	TitleAction string

	OldChapters int
	OldTitles   []string
	NewChapters int
	NewTitles   []string

	ChapterReasons []string
	BadOldTitles   int
	BadNewTitles   int
	DuplicateOld   int

	Detail   articleDetail
	Chapters []model.Chapter

	// SkipResplit：重切结果和现状差得太远（章节数骤降/暴涨），不自动写回，交给人工确认。
	SkipResplit bool
}

func (p articlePlan) NeedsResplit() bool { return len(p.ChapterReasons) > 0 && !p.SkipResplit }
func (p articlePlan) NeedsWrite() bool   { return p.NeedsResplit() || p.TitleAction == titleActionFix }

// analyzeArticle 生成计划。chapters 是库里现有章节的摘要。
func analyzeArticle(adapter *sis001.Adapter, detail articleDetail, chapters []chapterSummary) articlePlan {
	plan := articlePlan{
		ID:          detail.ID,
		SourceID:    detail.SourceID,
		SourceURL:   detail.SourceURL,
		ForumID:     detail.ForumID,
		ForumName:   detail.ForumName,
		Author:      detail.Author,
		WordCount:   detail.WordCount,
		TitleBefore: detail.Title,
		Detail:      detail,
		OldChapters: len(chapters),
		OldTitles:   make([]string, 0, len(chapters)),
	}
	for _, chapter := range chapters {
		plan.OldTitles = append(plan.OldTitles, chapter.Title)
	}

	// 标题：能本地判定的直接修，必须回站点取 h1 的标 refetch（P4′ 处理）
	cleanTitle, needsRefetch := adapter.CleanArticleTitleLocal(detail.Title, detail.Author)
	switch {
	case needsRefetch:
		plan.TitleAction = titleActionRefetch
		plan.TitleAfter = detail.Title
	case strings.TrimSpace(cleanTitle) != strings.TrimSpace(detail.Title):
		plan.TitleAction = titleActionFix
		plan.TitleAfter = cleanTitle
	default:
		plan.TitleAction = titleActionOK
		plan.TitleAfter = detail.Title
	}
	if strings.TrimSpace(detail.Author) != "" &&
		strings.EqualFold(strings.TrimSpace(plan.TitleAfter), strings.TrimSpace(detail.Author)) {
		// 书名 == 作者名：正确书名只在站点上，本地无法还原
		plan.TitleAction = titleActionRefetch
		plan.TitleAfter = detail.Title
	}

	// 章节：用正文重新切一遍
	ref := model.DetailRef{
		SiteCode:  sis001.SiteCode,
		SourceID:  detail.SourceID,
		SourceURL: detail.SourceURL,
		ForumID:   detail.ForumID,
		ForumName: detail.ForumName,
	}
	built, _ := adapter.BuildChaptersFromContent(ref, plan.TitleAfter, detail.Author, detail.ContentText)
	plan.Chapters = built
	plan.NewChapters = len(built)
	plan.NewTitles = chapterTitles(built)

	plan.BadOldTitles = countBadTitles(adapter, plan.OldTitles)
	plan.BadNewTitles = countBadTitles(adapter, plan.NewTitles)
	plan.DuplicateOld = countDuplicateHashes(chapters)

	if plan.BadOldTitles > 0 {
		plan.ChapterReasons = append(plan.ChapterReasons, "已有坏章节标题")
	}
	if plan.DuplicateOld > 0 {
		plan.ChapterReasons = append(plan.ChapterReasons, "已有重复章节")
	}
	if len(chapters) == 0 {
		plan.ChapterReasons = append(plan.ChapterReasons, "缺少章节")
	}
	if hasFallbackChapters(chapters) && len(built) > len(chapters) {
		plan.ChapterReasons = append(plan.ChapterReasons, "旧章节是兜底切分")
	}
	if len(chapters) == 1 && detail.WordCount > 25000 && len(built) > 1 {
		plan.ChapterReasons = append(plan.ChapterReasons, "单章长文可再切")
	}
	if plan.BadNewTitles > 0 && plan.BadNewTitles < plan.BadOldTitles {
		plan.ChapterReasons = append(plan.ChapterReasons, "重切后标题改善")
	}
	// 结构保护：重切后章节数骤降/暴涨说明切分口径和原帖结构差太远
	//（合辑帖、分页快照帖），不自动写回，报告里单列人工确认。
	if len(plan.ChapterReasons) > 0 && hasSuspiciousChapterDelta(len(chapters), len(built)) {
		plan.SkipResplit = true
		plan.ChapterReasons = append(plan.ChapterReasons, "重切后章节数异常，需人工确认")
	}
	// 重切结果与现状完全一致：写回也改不动，不重复写库
	if !plan.SkipResplit && sameChapterTitles(plan.OldTitles, plan.NewTitles) {
		plan.SkipResplit = true
		plan.ChapterReasons = append(plan.ChapterReasons, "重切结果与现状一致，无需写回")
	}
	return plan
}

// sameChapterTitles 判断重切结果与现有章节标题是否完全一致（数量 + 逐条标题）。
func sameChapterTitles(oldTitles, newTitles []string) bool {
	if len(oldTitles) != len(newTitles) || len(oldTitles) == 0 {
		return false
	}
	for index := range oldTitles {
		if strings.TrimSpace(oldTitles[index]) != strings.TrimSpace(newTitles[index]) {
			return false
		}
	}
	return true
}

// hasSuspiciousChapterDelta 判定重切后的章节数是否偏离现状太多。
func hasSuspiciousChapterDelta(oldCount, newCount int) bool {
	if oldCount < 20 {
		return false
	}
	if newCount*3 < oldCount {
		return true
	}
	return newCount > oldCount*3+20
}

// hasFallbackChapters 识别旧代码的兜底切分（sourceId 形如 `<tid>_part3`）。
func hasFallbackChapters(chapters []chapterSummary) bool {
	for _, chapter := range chapters {
		if strings.Contains(chapter.SourceID, "_part") {
			return true
		}
	}
	return false
}

func chapterTitles(chapters []model.Chapter) []string {
	titles := make([]string, 0, len(chapters))
	for _, chapter := range chapters {
		titles = append(titles, chapter.Title)
	}
	return titles
}

// countBadTitles 统计「明显不该当章节标题」的数量：分隔线、PS 备注、正文句子、纯符号。
func countBadTitles(adapter *sis001.Adapter, titles []string) int {
	bad := 0
	for _, title := range titles {
		if isBadChapterTitle(adapter, title) {
			bad++
		}
	}
	return bad
}

func isBadChapterTitle(adapter *sis001.Adapter, title string) bool {
	text := strings.TrimSpace(title)
	if text == "" {
		return true
	}
	if adapter.IsNonChapterLine(text) {
		return true
	}
	runes := []rune(text)
	if len(runes) > 28 {
		return true
	}
	// `。` 结尾基本就是正文句子；`！？` 在短标题里常见（`猪马双怪！`），只有长句才算坏
	if strings.Contains(text, "。") {
		return true
	}
	if len(runes) > 16 && strings.ContainsAny(text, "！？!?") {
		return true
	}
	if strings.Contains(text, "作者:") || strings.Contains(text, "作者：") {
		return true
	}
	if !sis001.HasHan(text) && len(runes) < 2 {
		return true
	}
	return false
}

func countDuplicateHashes(chapters []chapterSummary) int {
	seen := make(map[string]int, len(chapters))
	for _, chapter := range chapters {
		hash := strings.TrimSpace(chapter.ContentHash)
		if hash == "" {
			continue
		}
		seen[hash]++
	}
	dupes := 0
	for _, count := range seen {
		if count > 1 {
			dupes += count - 1
		}
	}
	return dupes
}

// buildSaveRequest 把计划转成 backend 的保存请求（完整字段，避免覆盖丢封面/状态/标签）。
func buildSaveRequest(plan articlePlan, applyChapterChange bool, metadata map[string]any) saveRequest {
	detail := plan.Detail
	request := saveRequest{
		SiteCode:        detail.SiteCode,
		SourceID:        detail.SourceID,
		SourceURL:       detail.SourceURL,
		ForumID:         detail.ForumID,
		ForumName:       detail.ForumName,
		Title:           plan.TitleAfter,
		Author:          detail.Author,
		Category:        detail.Category,
		Intro:           detail.Intro,
		CoverURL:        detail.CoverURL,
		Status:          detail.Status,
		WordCount:       detail.WordCount,
		PornRate:        detail.PornRate,
		ContentText:     detail.ContentText,
		ContentMarkdown: detail.ContentText,
		Metadata:        metadata,
		Tags:            detail.Tags,
	}
	request.SourceUpdatedAt = detail.SourceUpdatedAt
	if applyChapterChange {
		request.ContentHash = htmltext.ContentHash(plan.TitleAfter, detail.Author, detail.ContentText)
		request.Chapters = make([]saveChapter, 0, len(plan.Chapters))
		for _, chapter := range plan.Chapters {
			request.Chapters = append(request.Chapters, saveChapter{
				SourceID:        chapter.SourceID,
				ChapterNo:       chapter.ChapterNo,
				Title:           chapter.Title,
				ContentText:     chapter.ContentText,
				ContentMarkdown: chapter.ContentMarkdown,
				ContentHash:     chapter.ContentHash,
				SourceURL:       chapter.SourceURL,
				PornRate:        chapter.PornRate,
			})
		}
	}
	return request
}

type saveRequest struct {
	SiteCode        string         `json:"siteCode"`
	SourceID        string         `json:"sourceId"`
	SourceURL       string         `json:"sourceUrl"`
	ForumID         string         `json:"forumId,omitempty"`
	ForumName       string         `json:"forumName,omitempty"`
	Title           string         `json:"title"`
	Author          string         `json:"author,omitempty"`
	Category        string         `json:"category,omitempty"`
	Intro           string         `json:"intro,omitempty"`
	CoverURL        string         `json:"coverUrl,omitempty"`
	Status          string         `json:"status,omitempty"`
	WordCount       int            `json:"wordCount,omitempty"`
	PornRate        *float64       `json:"pornRate,omitempty"`
	ContentText     string         `json:"contentText,omitempty"`
	ContentMarkdown string         `json:"contentMarkdown,omitempty"`
	ContentHash     string         `json:"contentHash,omitempty"`
	SourceUpdatedAt string         `json:"sourceUpdatedAt,omitempty"`
	Metadata        map[string]any `json:"metadata,omitempty"`
	Tags            []string       `json:"tags,omitempty"`
	Chapters        []saveChapter  `json:"chapters,omitempty"`
}

type saveChapter struct {
	SourceID        string  `json:"sourceId,omitempty"`
	ChapterNo       int     `json:"chapterNo"`
	Title           string  `json:"title,omitempty"`
	ContentText     string  `json:"contentText,omitempty"`
	ContentMarkdown string  `json:"contentMarkdown,omitempty"`
	ContentHash     string  `json:"contentHash,omitempty"`
	SourceURL       string  `json:"sourceUrl,omitempty"`
	PornRate        float64 `json:"pornRate,omitempty"`
}
