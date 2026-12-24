package main

import (
	"context"
	"encoding/csv"
	"fmt"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strconv"
	"strings"
	"time"

	"file-sync-system/crawler-worker-go/internal/adapter/sis001"
	"file-sync-system/crawler-worker-go/internal/model"
	htmltext "file-sync-system/crawler-worker-go/internal/text"
)

// 系列合并（P4）：SIS001 常常「一章一个帖子」，但帖子的 h1 只有书名、没有第 N 章，
// 于是每个帖子都被当成独立小说入库（例：丝袜熟母的七夜游戏 19 篇、月冷寒玫 3 篇）。
// 这里按「同站点 + 同标题 + 同作者」分组，把成员章节按 tid 顺序拼起来重切，写回一篇，
// 其余成员备份后删除。

// seriesChapter 是成员帖子里的一章（保留原标题与正文）。
type seriesChapter struct {
	Title string
	Text  string
}

type seriesMember struct {
	ID           int64
	SourceID     string
	Title        string
	Author       string
	WordCount    int
	Chapters     int
	ChapterNo    int
	ChapterTitle string
	ChapterItems []seriesChapter
	Detail       articleDetail
	Texts        []string
}

type seriesGroup struct {
	Key     string
	Title   string
	Author  string
	Members []seriesMember
}

type seriesPlan struct {
	Group          seriesGroup
	Keep           seriesMember
	Delete         []seriesMember
	MergedText     string
	Chapters       []model.Chapter
	Action         string // merge / dedupe / skip
	Reason         string
	MergedWords    int
	MergedChapters int
}

// groupSeries 按 (title, author) 聚合同书散帖。
func groupSeries(summaries []articleSummary, adapter *sis001.Adapter) []seriesGroup {
	groups := make(map[string]*seriesGroup)
	for _, summary := range summaries {
		title := strings.TrimSpace(summary.Title)
		author := strings.TrimSpace(summary.Author)
		if title == "" || author == "" {
			continue
		}
		seriesTitle := title
		chapterNo := 0
		chapterTitle := ""
		// `海外母子系列-251稚子生辰求口福 慈亲含笑奉唇香` 这类标题本身带章号，
		// 按「系列名 + 作者」归并，章号/章名留给合并时用。
		if parsed := adapter.ParseSeriesChapterTitle(title); parsed != nil && parsed.ChapterNo > 0 {
			seriesTitle = parsed.SeriesTitle
			chapterNo = parsed.ChapterNo
			chapterTitle = parsed.ChapterTitle
		}
		key := normalizeSeriesKey(seriesTitle) + "\x00" + strings.ToLower(author)
		group, ok := groups[key]
		if !ok {
			group = &seriesGroup{Key: key, Title: seriesTitle, Author: author}
			groups[key] = group
		}
		group.Members = append(group.Members, seriesMember{
			ID: summary.ID, SourceID: summary.SourceID, Title: title, Author: author,
			WordCount: summary.WordCount, ChapterNo: chapterNo, ChapterTitle: chapterTitle,
		})
	}
	result := make([]seriesGroup, 0)
	for _, group := range groups {
		if len(group.Members) < 2 {
			continue
		}
		sort.SliceStable(group.Members, func(i, j int) bool {
			left, right := group.Members[i], group.Members[j]
			// 整本实体（没有章号的）在前，后面接按章号排序的分帖
			if (left.ChapterNo == 0) != (right.ChapterNo == 0) {
				return left.ChapterNo == 0
			}
			if left.ChapterNo != right.ChapterNo {
				return left.ChapterNo < right.ChapterNo
			}
			return tidOrder(left.SourceID) < tidOrder(right.SourceID)
		})
		result = append(result, *group)
	}
	sort.SliceStable(result, func(i, j int) bool { return len(result[i].Members) > len(result[j].Members) })
	return result
}

// normalizeSeriesKey 归一化书名：去空白、去末尾 `(全)/(完结)` 这类状态括号。
func normalizeSeriesKey(title string) string {
	text := strings.TrimSpace(title)
	for _, suffix := range []string{"（全）", "(全)", "【全】", "（完）", "(完)", "（完结）", "(完结)", "（全本）", "(全本)"} {
		text = strings.TrimSuffix(text, suffix)
	}
	text = strings.ReplaceAll(text, " ", "")
	return strings.ReplaceAll(text, "　", "")
}

func tidOrder(sourceID string) int64 {
	value, err := strconv.ParseInt(strings.TrimSpace(sourceID), 10, 64)
	if err != nil {
		return 1 << 62
	}
	return value
}

// buildSeriesPlan 拉齐成员正文，判断是「合并」还是「重复」。
func buildSeriesPlan(ctx context.Context, client *apiClient, adapter *sis001.Adapter, group seriesGroup) (seriesPlan, error) {
	plan := seriesPlan{Group: group}
	for index := range group.Members {
		member := &group.Members[index]
		detail, err := client.getArticle(ctx, member.ID)
		if err != nil {
			return plan, fmt.Errorf("读取文章 %d 失败: %w", member.ID, err)
		}
		member.Detail = detail
		chapters, err := client.getChapters(ctx, member.ID)
		if err != nil {
			return plan, fmt.Errorf("读取章节 %d 失败: %w", member.ID, err)
		}
		member.Chapters = len(chapters)
		items := make([]seriesChapter, 0, len(chapters))
		for _, chapter := range chapters {
			content, err := client.getChapterContent(ctx, member.ID, chapter.ID)
			if err != nil {
				return plan, fmt.Errorf("读取章节正文 %d/%d 失败: %w", member.ID, chapter.ID, err)
			}
			content = strings.TrimSpace(content)
			if content == "" {
				continue
			}
			items = append(items, seriesChapter{Title: strings.TrimSpace(chapter.Title), Text: content})
		}
		member.ChapterItems = items
		member.Texts = make([]string, 0, len(items))
		for _, item := range items {
			member.Texts = append(member.Texts, item.Text)
		}
	}
	// 选正文最多的成员作为保留实体（章节 ID 会重建，id 沿用这个）
	keepIndex := 0
	for index, member := range group.Members {
		if len(strings.Join(member.Texts, "")) > len(strings.Join(group.Members[keepIndex].Texts, "")) {
			keepIndex = index
		}
	}
	plan.Keep = group.Members[keepIndex]
	for index, member := range group.Members {
		if index != keepIndex {
			plan.Delete = append(plan.Delete, member)
		}
	}

	// 内容完全相同的成员 = 转载/重复，直接去重，不做合并
	keepContent := normalizeContent(strings.Join(plan.Keep.Texts, "\n"))
	sameContent := 0
	for _, member := range plan.Delete {
		if normalizeContent(strings.Join(member.Texts, "\n")) == keepContent {
			sameContent++
		}
	}
	if sameContent == len(plan.Delete) {
		plan.Action = "dedupe"
		plan.Reason = "所有成员正文完全相同，保留正文最多的一篇，其余删除"
		return plan, nil
	}

	// 合并口径：保留每个帖子的章节结构（一个帖子 = 一章或几章），
	// 按 tid 升序拼接，章号重排；同一章正文重复只留一份。
	// 不能把整本正文再切一遍——这类帖子内部没有分章标记，重切只会得到 1 个巨章。
	seen := make(map[string]bool, 32)
	merged := make([]model.Chapter, 0, 32)
	usedTitles := make(map[string]bool, 32)
	var wordBuilder strings.Builder
	for _, member := range group.Members {
		for _, item := range member.ChapterItems {
			key := normalizeContent(item.Text)
			if key == "" || seen[key] {
				continue
			}
			seen[key] = true
			chapterNo := len(merged) + 1
			// 帖子标题自带章号/章名时（`-251稚子生辰求口福…`）优先用标题里的章名
			title := item.Title
			if strings.TrimSpace(member.ChapterTitle) != "" {
				title = member.ChapterTitle
			}
			title = seriesChapterTitle(title, group.Title, chapterNo, usedTitles)
			usedTitles[title] = true
			ref := model.DetailRef{
				SiteCode:  sis001.SiteCode,
				SourceID:  plan.Keep.SourceID,
				SourceURL: plan.Keep.Detail.SourceURL,
				ForumID:   plan.Keep.Detail.ForumID,
				ForumName: plan.Keep.Detail.ForumName,
			}
			_ = ref
			merged = append(merged, model.Chapter{
				SourceID:        fmt.Sprintf("%s_s%d", plan.Keep.SourceID, chapterNo),
				ChapterNo:       chapterNo,
				Title:           title,
				ContentText:     item.Text,
				ContentHTML:     adapter.ContentTextToHTML(item.Text),
				ContentMarkdown: item.Text,
				ContentHash:     htmltext.ContentHash(title, group.Author, item.Text),
				SourceURL:       fmt.Sprintf("%s#ch%d", plan.Keep.Detail.SourceURL, chapterNo),
			})
			if wordBuilder.Len() > 0 {
				wordBuilder.WriteString("\n\n")
			}
			wordBuilder.WriteString(item.Text)
		}
	}
	plan.MergedText = wordBuilder.String()
	plan.MergedWords = htmltext.WordCount(plan.MergedText)
	plan.Chapters = merged
	plan.MergedChapters = len(merged)
	switch {
	case plan.MergedWords < 500:
		plan.Action = "skip"
		plan.Reason = "合并后正文过短（<500 字），疑似误判"
	case plan.MergedChapters == 0:
		plan.Action = "skip"
		plan.Reason = "合并后没有可用章节"
	default:
		plan.Action = "merge"
		plan.Reason = "同书名同作者的多帖按 tid 顺序合并，保留各帖章节结构"
	}
	return plan, nil
}

// seriesChapterTitle 清洗合并后的章名：日期/统计/与书名相同/重复的标题统一改成 `第N章`。
func seriesChapterTitle(raw, bookTitle string, chapterNo int, used map[string]bool) string {
	text := strings.TrimSpace(raw)
	fallback := fmt.Sprintf("第%d章", chapterNo)
	reject := func(value string) bool {
		if value == "" || len([]rune(value)) > 40 {
			return true
		}
		if strings.Contains(value, "发表于") || strings.Contains(value, "SIS001") || strings.Contains(value, "未完待续") || strings.HasPrefix(value, "正文") {
			return true
		}
		if normalizeSeriesKey(value) == normalizeSeriesKey(bookTitle) {
			return true
		}
		if used[value] {
			return true
		}
		if !sis001.HasHan(value) {
			return true
		}
		return false
	}
	if reject(text) {
		return fallback
	}
	return text
}

func normalizeContent(text string) string {
	text = strings.ReplaceAll(text, " ", "")
	text = strings.ReplaceAll(text, "　", "")
	text = strings.ReplaceAll(text, "\n", "")
	return strings.ReplaceAll(text, "\r", "")
}

// applySeriesPlan 备份成员 → 写回保留实体 → 删除其余成员。
func applySeriesPlan(ctx context.Context, cfg config, client *apiClient, adapter *sis001.Adapter, plan seriesPlan, backupRoot string) error {
	// 1) 全部成员先备份（含逐章正文），失败就不动库
	for _, member := range plan.Group.Members {
		backupPlan := articlePlan{
			ID: member.ID, SourceID: member.SourceID, SourceURL: member.Detail.SourceURL,
			TitleBefore: member.Detail.Title, Detail: member.Detail,
		}
		backup, err := captureBackup(ctx, client, backupPlan)
		if err != nil {
			return fmt.Errorf("备份 %d 失败: %w", member.ID, err)
		}
		if err := writeJSONFile(filepath.Join(backupRoot, fmt.Sprintf("%d.json", member.ID)), backup); err != nil {
			return err
		}
	}
	groupMeta := map[string]any{
		"title": plan.Group.Title, "author": plan.Group.Author, "action": plan.Action,
		"keep": plan.Keep.ID, "keepTid": plan.Keep.SourceID,
	}
	deletedIDs := make([]int64, 0, len(plan.Delete))
	deletedTids := make([]string, 0, len(plan.Delete))
	for _, member := range plan.Delete {
		deletedIDs = append(deletedIDs, member.ID)
		deletedTids = append(deletedTids, member.SourceID)
	}
	groupMeta["deleted"] = deletedIDs
	groupMeta["deletedTids"] = deletedTids
	if err := writeJSONFile(filepath.Join(backupRoot, fmt.Sprintf("group-%d.json", plan.Keep.ID)), groupMeta); err != nil {
		return err
	}

	// 2) 统一迁移成 `series-<key>` 实体：抓取侧自动合并产生的就是这种 sourceId，
	//    只有迁移过去，后续再抓这本书时才会 upsert 到同一条，而不是又新建一篇。
	seriesKey := adapter.NormalizeSeriesKey(plan.Group.Title)
	seriesSourceID := "series-" + seriesKey

	// 2.1) 组里已经有 series 实体（抓取时自动合并出来的）：
	// 不能再重写它的章节（那会把几百章换成这两章），只把缺的分帖按章追加进去。
	if target, ok := findSeriesMember(plan.Group, seriesSourceID); ok {
		if err := appendMembersIntoTarget(ctx, client, adapter, target, plan.Group.Members); err != nil {
			return err
		}
		return nil
	}

	keepPlan := articlePlan{
		ID: plan.Keep.ID, SourceID: seriesSourceID,
		SourceURL:   plan.Keep.Detail.SourceURL + "#" + seriesSourceID,
		TitleBefore: plan.Keep.Detail.Title, TitleAfter: plan.Group.Title,
		Detail: plan.Keep.Detail, Chapters: plan.Chapters,
	}
	metadata := decodeMetadata(plan.Keep.Detail.MetadataJSON)
	delete(metadata, "chaptersSavedIncrementally")
	metadata["seriesMergedAt"] = nowISO()
	metadata["seriesMergedFrom"] = deletedTids
	metadata["seriesMemberCount"] = len(plan.Group.Members)
	metadata["seriesSourceId"] = seriesSourceID
	metadata["seriesKey"] = seriesKey
	if plan.Action == "merge" {
		payload := buildSaveRequest(keepPlan, true, metadata)
		payload.SourceID = seriesSourceID
		payload.SourceURL = keepPlan.SourceURL
		payload.WordCount = plan.MergedWords
		payload.ContentText = plan.MergedText
		payload.ContentMarkdown = plan.MergedText
		payload.ContentHash = htmltext.ContentHash(plan.Group.Title, plan.Group.Author, plan.MergedText)
		if err := client.postJSON(ctx, "/crawler/internal/articles", payload); err != nil {
			return fmt.Errorf("写回 %s 失败: %w", seriesSourceID, err)
		}
	} else {
		// dedupe：只更新标题/元信息，不动章节
		metadata["chaptersSavedIncrementally"] = true
		payload := buildSaveRequest(keepPlan, false, metadata)
		payload.SourceID = seriesSourceID
		payload.SourceURL = keepPlan.SourceURL
		if err := client.postJSON(ctx, "/crawler/internal/articles", payload); err != nil {
			return fmt.Errorf("写回 %s 失败: %w", seriesSourceID, err)
		}
	}

	// 3) 删掉所有原来的单帖实体（包括被保留那一篇的旧行），库里只剩 series 实体。
	//    注意：组里如果已经有同名的 series 行，它就是刚写回的那一篇，不能再删。
	for _, member := range plan.Group.Members {
		if member.SourceID == seriesSourceID {
			continue
		}
		if err := client.deleteJSON(ctx, fmt.Sprintf("/novels/%d", member.ID)); err != nil {
			return fmt.Errorf("删除 %d 失败: %w", member.ID, err)
		}
	}
	return nil
}

// findSeriesMember 找出组里已经是 `series-<key>` 实体的那个成员。
func findSeriesMember(group seriesGroup, seriesSourceID string) (seriesMember, bool) {
	for _, member := range group.Members {
		if member.SourceID == seriesSourceID {
			return member, true
		}
	}
	return seriesMember{}, false
}

// appendMembersIntoTarget 把组里其余分帖按章追加进已有 series 实体，然后删掉这些分帖。
// 已有章节一律不动，只追加缺的章（章号冲突就顺延到末尾，章名保留原帖编号）。
func appendMembersIntoTarget(ctx context.Context, client *apiClient, adapter *sis001.Adapter, target seriesMember, members []seriesMember) error {
	if target.Detail.Title == "" {
		detail, err := client.getArticle(ctx, target.ID)
		if err != nil {
			return fmt.Errorf("读取系列实体 %d 失败: %w", target.ID, err)
		}
		target.Detail = detail
	}
	chapters, err := client.getChapters(ctx, target.ID)
	if err != nil {
		return fmt.Errorf("读取系列实体章节 %d 失败: %w", target.ID, err)
	}
	existing := make(map[int]bool, len(chapters))
	maxChapterNo := 0
	for _, chapter := range chapters {
		existing[chapter.ChapterNo] = true
		if chapter.ChapterNo > maxChapterNo {
			maxChapterNo = chapter.ChapterNo
		}
	}
	wordCount := target.Detail.WordCount
	appended := 0
	for _, member := range members {
		if member.ID == target.ID {
			continue
		}
		detail, err := client.getArticle(ctx, member.ID)
		if err != nil {
			return fmt.Errorf("读取分帖 %d 失败: %w", member.ID, err)
		}
		memberChapters, err := client.getChapters(ctx, member.ID)
		if err != nil {
			return fmt.Errorf("读取分帖章节 %d 失败: %w", member.ID, err)
		}
		var builder strings.Builder
		for _, chapter := range memberChapters {
			content, err := client.getChapterContent(ctx, member.ID, chapter.ID)
			if err != nil {
				return fmt.Errorf("读取正文 %d/%d 失败: %w", member.ID, chapter.ID, err)
			}
			text := strings.TrimSpace(content)
			if text == "" {
				continue
			}
			if builder.Len() > 0 {
				builder.WriteString("\n\n")
			}
			builder.WriteString(text)
		}
		text := builder.String()
		if text == "" {
			continue
		}
		parsed := adapter.ParseSeriesChapterTitle(detail.Title)
		chapterNo := maxChapterNo + 1
		chapterTitle := strings.TrimSpace(detail.Title)
		if parsed != nil && parsed.ChapterTitle != "" {
			chapterTitle = fmt.Sprintf("%d %s", parsed.ChapterNo, parsed.ChapterTitle)
		}
		wordCount += htmltext.WordCount(text)
		article := saveRequest{
			SiteCode: target.Detail.SiteCode, SourceID: target.Detail.SourceID, SourceURL: target.Detail.SourceURL,
			Title: target.Detail.Title, Author: target.Detail.Author, Category: target.Detail.Category,
			ForumID: target.Detail.ForumID, ForumName: target.Detail.ForumName, Intro: target.Detail.Intro,
			CoverURL: target.Detail.CoverURL, Status: target.Detail.Status, WordCount: wordCount,
			ContentText: target.Detail.ContentText, ContentMarkdown: target.Detail.ContentText,
			Metadata: decodeMetadata(target.Detail.MetadataJSON),
		}
		payload := map[string]any{
			"article": article,
			"chapter": saveChapter{
				ChapterNo:       chapterNo,
				Title:           chapterTitle,
				ContentText:     text,
				ContentMarkdown: text,
				ContentHash:     htmltext.ContentHash(chapterTitle, target.Detail.Author, text),
				SourceURL:       detail.SourceURL,
			},
		}
		if err := client.postJSON(ctx, "/crawler/internal/articles/chapters", payload); err != nil {
			return fmt.Errorf("追加 %d 到系列失败: %w", member.ID, err)
		}
		existing[chapterNo] = true
		maxChapterNo = chapterNo
		appended++
		fmt.Printf("  [追加] %s：%s（来自 %d）\n", target.Detail.Title, chapterTitle, member.ID)
		if err := client.deleteJSON(ctx, fmt.Sprintf("/novels/%d", member.ID)); err != nil {
			return fmt.Errorf("删除分帖 %d 失败: %w", member.ID, err)
		}
	}
	fmt.Printf("  [完成] %s 追加 %d 章，现 %d 章\n", target.Detail.Title, appended, len(chapters)+appended)
	return nil
}

// seriesAppendMode 把若干「书名-章号」分帖追加进已有的系列实体：
// 章节按章号 upsert（后端 saveChapterFromWorker 就是 upsertChapter），不会覆盖已有章节；
// 追加完再删除这些分帖，避免库里同一章出现两份。
func seriesAppendMode(ctx context.Context, cfg config, client *apiClient, adapter *sis001.Adapter) error {
	targetID, err := strconv.ParseInt(strings.TrimSpace(cfg.appendTarget), 10, 64)
	if err != nil || targetID <= 0 {
		return fmt.Errorf("series-append 需要 -target 指定系列实体文章 id")
	}
	sources := parseIDSet(cfg.ids)
	if len(sources) == 0 {
		return fmt.Errorf("series-append 需要 -ids 指定要追加的分帖 id")
	}
	target, err := client.getArticle(ctx, targetID)
	if err != nil {
		return err
	}
	targetChapters, err := client.getChapters(ctx, targetID)
	if err != nil {
		return err
	}
	existing := make(map[int]bool, len(targetChapters))
	maxChapterNo := 0
	for _, chapter := range targetChapters {
		existing[chapter.ChapterNo] = true
		if chapter.ChapterNo > maxChapterNo {
			maxChapterNo = chapter.ChapterNo
		}
	}
	fmt.Printf("追加目标：%d %s（%d 章）\n", targetID, target.Title, len(targetChapters))

	wordCount := target.WordCount
	appended, skipped, failed := 0, 0, 0
	for sourceID := range sources {
		detail, err := client.getArticle(ctx, sourceID)
		if err != nil {
			failed++
			fmt.Printf("  [失败] 读取 %d: %v\n", sourceID, err)
			continue
		}
		parsed := adapter.ParseSeriesChapterTitle(detail.Title)
		if parsed == nil || parsed.ChapterNo <= 0 {
			skipped++
			fmt.Printf("  [跳过] %d 标题里没有章号: %s\n", sourceID, detail.Title)
			continue
		}
		chapterNo := parsed.ChapterNo
		chapterTitle := strings.TrimSpace(parsed.ChapterTitle)
		if existing[chapterNo] {
			// 章号已被占用：放到末尾，章名保留帖子里的原始编号（`251稚子生辰求口福…`）
			chapterNo = maxChapterNo + 1
			chapterTitle = fmt.Sprintf("%d %s", parsed.ChapterNo, chapterTitle)
		}
		chapters, err := client.getChapters(ctx, sourceID)
		if err != nil {
			failed++
			continue
		}
		var builder strings.Builder
		for _, chapter := range chapters {
			content, err := client.getChapterContent(ctx, sourceID, chapter.ID)
			if err != nil {
				failed++
				fmt.Printf("  [失败] 读取正文 %d/%d: %v\n", sourceID, chapter.ID, err)
				break
			}
			text := strings.TrimSpace(content)
			if text == "" {
				continue
			}
			if builder.Len() > 0 {
				builder.WriteString("\n\n")
			}
			builder.WriteString(text)
		}
		text := builder.String()
		if text == "" {
			skipped++
			continue
		}
		if chapterTitle == "" {
			chapterTitle = fmt.Sprintf("第%d章", chapterNo)
		}
		wordCount += htmltext.WordCount(text)
		article := saveRequest{
			SiteCode: target.SiteCode, SourceID: target.SourceID, SourceURL: target.SourceURL,
			Title: target.Title, Author: target.Author, Category: target.Category,
			ForumID: target.ForumID, ForumName: target.ForumName, Intro: target.Intro,
			CoverURL: target.CoverURL, Status: target.Status, WordCount: wordCount,
			ContentText: target.ContentText, ContentMarkdown: target.ContentText,
			Metadata: decodeMetadata(target.MetadataJSON),
		}
		payload := map[string]any{
			"article": article,
			"chapter": saveChapter{
				ChapterNo:       chapterNo,
				Title:           chapterTitle,
				ContentText:     text,
				ContentMarkdown: text,
				ContentHash:     htmltext.ContentHash(chapterTitle, target.Author, text),
				SourceURL:       detail.SourceURL,
			},
		}
		if err := client.postJSON(ctx, "/crawler/internal/articles/chapters", payload); err != nil {
			failed++
			fmt.Printf("  [失败] 追加 %d（第 %d 章）: %v\n", sourceID, chapterNo, err)
			continue
		}
		existing[chapterNo] = true
		if chapterNo > maxChapterNo {
			maxChapterNo = chapterNo
		}
		appended++
		fmt.Printf("  [追加] 第 %d 章 %s（来自 %d，%d 字）\n", chapterNo, chapterTitle, sourceID, htmltext.WordCount(text))
		if err := client.deleteJSON(ctx, fmt.Sprintf("/novels/%d", sourceID)); err != nil {
			fmt.Printf("  [警告] 删除分帖 %d 失败: %v\n", sourceID, err)
			continue
		}
	}
	fmt.Printf("\n系列追加完成：追加 %d 章，跳过 %d，失败 %d\n", appended, skipped, failed)
	return nil
}

// seriesMigrateMode 把「已经合并过、但还挂在某个 tid 上」的书迁到 `series-<key>` 实体：
// 抓取侧自动合并产出的就是 series-<key>，只有迁移过去，之后再抓才不会又新建一篇；
// 顺带把章名里重复的 `第N章` 重新顺序编号。
func seriesMigrateMode(ctx context.Context, cfg config, client *apiClient, adapter *sis001.Adapter) error {
	summaries, err := loadSummaries(ctx, cfg, client)
	if err != nil {
		return err
	}
	fmt.Printf("系列迁移：扫描 %d 篇\n", len(summaries))
	stamp := nowStamp()
	backupRoot := filepath.Join(cfg.backupDir, stamp)
	if err := os.MkdirAll(backupRoot, 0o755); err != nil {
		return err
	}
	migrated, skipped, failed := 0, 0, 0
	for _, summary := range summaries {
		detail, err := client.getArticle(ctx, summary.ID)
		if err != nil {
			failed++
			fmt.Printf("  [失败] 读取 %d: %v\n", summary.ID, err)
			continue
		}
		metadata := decodeMetadata(detail.MetadataJSON)
		_, merged := metadata["seriesMergedFrom"]
		isSeries := strings.HasPrefix(detail.SourceID, "series-")
		if !merged && !isSeries {
			continue
		}
		seriesKey := adapter.NormalizeSeriesKey(detail.Title)
		if seriesKey == "" {
			skipped++
			continue
		}
		seriesSourceID := "series-" + seriesKey
		if seriesSourceID == detail.SourceID {
			skipped++
			continue
		}
		chapters, err := client.getChapters(ctx, summary.ID)
		if err != nil {
			failed++
			fmt.Printf("  [失败] 读取章节 %d: %v\n", summary.ID, err)
			continue
		}
		items := make([]saveChapter, 0, len(chapters))
		used := make(map[string]bool, len(chapters))
		for _, chapter := range chapters {
			content, err := client.getChapterContent(ctx, summary.ID, chapter.ID)
			if err != nil {
				failed++
				fmt.Printf("  [失败] 读取正文 %d/%d: %v\n", summary.ID, chapter.ID, err)
				break
			}
			text := strings.TrimSpace(content)
			if text == "" {
				continue
			}
			no := len(items) + 1
			title := strings.TrimSpace(chapter.Title)
			if title == "" || chapterNoOnly(title) || used[title] {
				title = fmt.Sprintf("第%d章", no)
			}
			used[title] = true
			items = append(items, saveChapter{
				SourceID:        fmt.Sprintf("%s_s%d", seriesSourceID, no),
				ChapterNo:       no,
				Title:           title,
				ContentText:     text,
				ContentMarkdown: text,
				ContentHash:     htmltext.ContentHash(title, detail.Author, text),
				SourceURL:       fmt.Sprintf("%s#ch%d", detail.SourceURL, no),
			})
		}
		if len(items) == 0 {
			skipped++
			fmt.Printf("  [跳过] %d %s：没有可用章节\n", summary.ID, detail.Title)
			continue
		}
		backupPlan := articlePlan{
			ID: summary.ID, SourceID: detail.SourceID, SourceURL: detail.SourceURL,
			TitleBefore: detail.Title, Detail: detail,
		}
		backup, err := captureBackup(ctx, client, backupPlan)
		if err != nil {
			failed++
			fmt.Printf("  [失败] 备份 %d: %v\n", summary.ID, err)
			continue
		}
		if err := writeJSONFile(filepath.Join(backupRoot, fmt.Sprintf("%d.json", summary.ID)), backup); err != nil {
			failed++
			continue
		}
		migratePlan := articlePlan{
			ID: summary.ID, SourceID: seriesSourceID,
			SourceURL:   detail.SourceURL + "#" + seriesSourceID,
			TitleBefore: detail.Title, TitleAfter: detail.Title, Detail: detail,
		}
		metadata["seriesMigratedAt"] = nowISO()
		metadata["seriesMigratedFrom"] = detail.SourceID
		delete(metadata, "chaptersSavedIncrementally")
		payload := buildSaveRequest(migratePlan, true, metadata)
		payload.SourceID = seriesSourceID
		payload.SourceURL = migratePlan.SourceURL
		payload.Chapters = items
		payload.ContentText = strings.Join(chapterTexts(items), "\n\n")
		payload.ContentMarkdown = payload.ContentText
		payload.ContentHash = htmltext.ContentHash(detail.Title, detail.Author, payload.ContentText)
		if err := client.postJSON(ctx, "/crawler/internal/articles", payload); err != nil {
			failed++
			fmt.Printf("  [失败] 迁移 %d -> %s: %v\n", summary.ID, seriesSourceID, err)
			continue
		}
		if err := client.deleteJSON(ctx, fmt.Sprintf("/novels/%d", summary.ID)); err != nil {
			failed++
			fmt.Printf("  [失败] 删除旧实体 %d: %v\n", summary.ID, err)
			continue
		}
		migrated++
	}
	fmt.Printf("\n系列迁移完成：迁移 %d 篇，跳过 %d 篇，失败 %d 篇。备份目录 %s\n", migrated, skipped, failed, backupRoot)
	return nil
}

func chapterNoOnly(title string) bool {
	text := strings.TrimSpace(title)
	if text == "" {
		return true
	}
	return regexpChapterOnly.MatchString(text)
}

var regexpChapterOnly = regexp.MustCompile(`^第?\s*[0-9０-９零〇一二两兩三四五六七八九十百千]{1,6}\s*[章节節回]?$`)

func chapterTexts(items []saveChapter) []string {
	result := make([]string, 0, len(items))
	for _, item := range items {
		result = append(result, item.ContentText)
	}
	return result
}
func seriesReportMode(ctx context.Context, cfg config, client *apiClient, adapter *sis001.Adapter) error {
	summaries, err := loadSummaries(ctx, cfg, client)
	if err != nil {
		return err
	}
	groups := groupSeries(summaries, adapter)
	fmt.Printf("系列合并预演：%d 篇文章，%d 组同书名同作者\n", len(summaries), len(groups))
	rows := make([]seriesPlan, 0, len(groups))
	for index, group := range groups {
		plan, err := buildSeriesPlan(ctx, client, adapter, group)
		if err != nil {
			fmt.Printf("  [失败] %s / %s: %v\n", group.Title, group.Author, err)
			continue
		}
		rows = append(rows, plan)
		if (index+1)%20 == 0 {
			fmt.Printf("  已分析 %d/%d 组\n", index+1, len(groups))
		}
	}
	writeSeriesReports(cfg, rows)
	mergeCount, dedupeCount, skipCount := 0, 0, 0
	for _, row := range rows {
		switch row.Action {
		case "merge":
			mergeCount++
		case "dedupe":
			dedupeCount++
		default:
			skipCount++
		}
	}
	fmt.Printf("完成：可合并 %d 组、可去重 %d 组、跳过 %d 组\n", mergeCount, dedupeCount, skipCount)
	fmt.Printf("报告：%s\n", filepath.Join(filepath.Dir(cfg.reportPath), "sis001系列合并报告.md"))
	fmt.Printf("清单：%s\n", filepath.Join(filepath.Dir(cfg.csvPath), "sis001系列合并清单.csv"))
	return nil
}

func seriesApplyMode(ctx context.Context, cfg config, client *apiClient, adapter *sis001.Adapter) error {
	// -ids 只用来筛「要处理哪些组」，分组必须基于全量清单
	ids := parseIDSet(cfg.ids)
	cfg.ids = ""
	summaries, err := loadSummaries(ctx, cfg, client)
	if err != nil {
		return err
	}
	groups := groupSeries(summaries, adapter)
	if len(ids) > 0 {
		filtered := make([]seriesGroup, 0, len(groups))
		for _, group := range groups {
			for _, member := range group.Members {
				if _, ok := ids[member.ID]; ok {
					filtered = append(filtered, group)
					break
				}
				if _, ok := ids[tidOrder(member.SourceID)]; ok {
					filtered = append(filtered, group)
					break
				}
			}
		}
		groups = filtered
	} else if !cfg.applyAllSeries {
		return fmt.Errorf("series-apply 需要 -ids 指定要合并的文章 id/tid，或显式加 -all 处理全部 %d 组", len(groups))
	}
	fmt.Printf("系列合并：%d 组\n", len(groups))
	stamp := nowStamp()
	backupRoot := filepath.Join(cfg.backupDir, stamp)
	if err := os.MkdirAll(backupRoot, 0o755); err != nil {
		return err
	}
	applied, skipped, failed := 0, 0, 0
	for _, group := range groups {
		plan, err := buildSeriesPlan(ctx, client, adapter, group)
		if err != nil {
			failed++
			fmt.Printf("  [失败] %s / %s: %v\n", group.Title, group.Author, err)
			continue
		}
		if plan.Action == "skip" {
			skipped++
			fmt.Printf("  [跳过] %s / %s：%s\n", group.Title, group.Author, plan.Reason)
			continue
		}
		if err := applySeriesPlan(ctx, cfg, client, adapter, plan, backupRoot); err != nil {
			failed++
			fmt.Printf("  [失败] %s / %s: %v\n", group.Title, group.Author, err)
			continue
		}
		applied++
		fmt.Printf("  [%s] %s / %s：保留 id=%d（%d 章），删除 %d 篇\n",
			plan.Action, group.Title, group.Author, plan.Keep.ID, plan.MergedChapters, len(plan.Delete))
	}
	fmt.Printf("\n系列合并完成：处理 %d 组，跳过 %d 组，失败 %d 组。备份目录 %s\n", applied, skipped, failed, backupRoot)
	return nil
}

func writeSeriesReports(cfg config, plans []seriesPlan) {
	mdDir := filepath.Dir(cfg.reportPath)
	csvDir := filepath.Dir(cfg.csvPath)
	csvPath := filepath.Join(csvDir, "sis001系列合并清单.csv")
	if err := os.MkdirAll(csvDir, 0o755); err != nil {
		fmt.Printf("  [警告] 创建清单目录失败: %v\n", err)
	}
	file, err := os.Create(csvPath)
	if err != nil {
		fmt.Printf("  [警告] 写 CSV 失败: %v\n", err)
	} else {
		writer := csv.NewWriter(file)
		_ = writer.Write([]string{"title", "author", "action", "members", "keep_id", "keep_tid", "delete_ids", "merged_words", "merged_chapters", "reason"})
		for _, plan := range plans {
			deleted := make([]string, 0, len(plan.Delete))
			for _, member := range plan.Delete {
				deleted = append(deleted, strconv.FormatInt(member.ID, 10))
			}
			_ = writer.Write([]string{
				plan.Group.Title, plan.Group.Author, plan.Action, strconv.Itoa(len(plan.Group.Members)),
				strconv.FormatInt(plan.Keep.ID, 10), plan.Keep.SourceID, strings.Join(deleted, " "),
				strconv.Itoa(plan.MergedWords), strconv.Itoa(plan.MergedChapters), plan.Reason,
			})
		}
		writer.Flush()
		_ = file.Close()
	}

	mdPath := filepath.Join(mdDir, "sis001系列合并报告.md")
	var md strings.Builder
	md.WriteString("# SIS001 系列合并报告\n\n")
	md.WriteString(fmt.Sprintf("- 生成时间：%s`n- 分组口径：同站点 + 同书名（去空白/状态括号）+ 同作者；成员按 tid 升序拼接后重切`n`n", nowDisplay()))
	mergeCount, dedupeCount, skipCount := 0, 0, 0
	for _, plan := range plans {
		switch plan.Action {
		case "merge":
			mergeCount++
		case "dedupe":
			dedupeCount++
		default:
			skipCount++
		}
	}
	md.WriteString("## 汇总\n\n| 指标 | 数量 |\n|------|------|\n")
	md.WriteString(fmt.Sprintf("| 同书名同作者分组 | %d |\n| 可合并 | %d |\n| 可去重 | %d |\n| 跳过 | %d |\n\n", len(plans), mergeCount, dedupeCount, skipCount))
	md.WriteString("## 明细（按成员数倒序，前 200 组）\n\n")
	md.WriteString("| 书名 | 作者 | 成员数 | 动作 | 合并后章节 | 保留 id | 删除 id | 说明 |\n")
	md.WriteString("|------|------|--------|------|------------|---------|---------|------|\n")
	for index, plan := range plans {
		if index >= 200 {
			break
		}
		deleted := make([]string, 0, len(plan.Delete))
		for _, member := range plan.Delete {
			deleted = append(deleted, strconv.FormatInt(member.ID, 10))
		}
		md.WriteString(fmt.Sprintf("| %s | %s | %d | %s | %d | %d | %s | %s |\n",
			mdCell(plan.Group.Title), mdCell(plan.Group.Author), len(plan.Group.Members), plan.Action,
			plan.MergedChapters, plan.Keep.ID, mdCell(strings.Join(deleted, " ")), mdCell(plan.Reason)))
	}
	if err := os.MkdirAll(mdDir, 0o755); err == nil {
		_ = os.WriteFile(mdPath, []byte(md.String()), 0o644)
	}
}

func nowISO() string { return time.Now().Format(time.RFC3339) }

func nowStamp() string { return time.Now().Format("20060102-150405") }

func nowDisplay() string { return time.Now().Format("2006-01-02 15:04:05") }

func parseIDSet(value string) map[int64]struct{} {
	result := make(map[int64]struct{})
	for _, part := range strings.Split(value, ",") {
		part = strings.TrimSpace(part)
		if part == "" {
			continue
		}
		if number, err := strconv.ParseInt(part, 10, 64); err == nil {
			result[number] = struct{}{}
		}
	}
	return result
}
