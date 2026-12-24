package sis001

import (
	"fmt"
	"regexp"
	"strings"

	"file-sync-system/crawler-worker-go/internal/model"
	htmltext "file-sync-system/crawler-worker-go/internal/text"
)

// 本文件实现《SIS001 章节质量治理与存量清理计划》的章节规则：
//   R1  纯标题段丢弃（正文 == 标题或为空）
//   R3  目录块识别（连续标题行之间没有正文）
//   R4  极短章节合并
//   R5  同内容章节去重
//   R14 分隔线不是章节边界
//   R15 文末 PS / 作者备注并入上一章
//
// 存量清理工具（cmd/sis001-cleanup）与爬虫走的是同一套函数，保证「重切」与
// 「新抓」结果一致。

const (
	// minChapterBodyRunes 章节正文下限：低于此值的章节视为广告/分隔/目录行。
	minChapterBodyRunes = 30
	// tocLeadMaxRunes 首章开头目录块的字符上限。
	tocLeadMaxRunes = 600
)

var (
	emptyBracketRe = regexp.MustCompile(`[\[【（(][\s　]*[\]】）)]`)
	// headingPrefixPatterns 用于把「章节标记 + 同段正文」拆开（`(五百)浓重的无力感…`）。
	headingPrefixPatterns = func() []*regexp.Regexp {
		return []*regexp.Regexp{
			regexp.MustCompile(`^[（(]\s*[0-9０-９零〇一二两兩三四五六七八九十百千万]{1,10}\s*[）)]`),
			patternFor(keyChapterHeading),
			regexp.MustCompile(`^[0-9０-９]{1,4}\s*[.．、]\s*`),
		}
	}
)

// stripNumberedHeadingPrefix 去掉 `1.第一章：xxx` 的目录序号前缀（保留「第一章」）。
func stripNumberedHeadingPrefix(text string) string {
	return patternFor(keyChapterNumberedPrefix).ReplaceAllString(text, "$1")
}

// chapterNoFromBareMarker 解析 `(五百)`、`第501章`、`501` 这类纯章号标记里的章号。
func (a *Adapter) chapterNoFromBareMarker(text string) int {
	cleaned := strings.TrimSpace(a.NormalizeContentWidth(text))
	cleaned = strings.Trim(cleaned, "（）()[]【】 ")
	cleaned = strings.TrimPrefix(cleaned, "第")
	for _, unit := range []rune("章节節卷部回集篇") {
		cleaned = strings.TrimSuffix(cleaned, string(unit))
	}
	cleaned = strings.TrimSpace(cleaned)
	if cleaned == "" {
		return 0
	}
	if !patternFor(keyChapterBareMarker).MatchString(text) {
		return 0
	}
	return parseChineseNumber(cleaned)
}

// sanitizeChapterTitle 兜底章节标题：清洗后仍不可用时用「第N章」。
func (a *Adapter) sanitizeChapterTitle(title string, fallbackNo int) string {
	clean := a.CleanChapterTitle(title)
	clean = a.StripCategoryTagPrefix(clean, "")
	clean = balanceBrackets(clean)
	if a.IsNonChapterLine(clean) || !HasHan(clean) || len([]rune(clean)) < 2 || strings.Contains(clean, "作者") {
		if fallbackNo > 0 {
			return fmt.Sprintf("第%d章", fallbackNo)
		}
		return "第一章"
	}
	return truncate(clean, 240)
}

// IsNonChapterLine 判断这一行永远不能作为章节边界（R14/R15）。
func (a *Adapter) IsNonChapterLine(value string) bool {
	text := strings.TrimSpace(a.NormalizeContentWidth(value))
	if text == "" {
		return true
	}
	if patternFor(keyChapterDivider).MatchString(text) || dividerLineRe.MatchString(text) {
		return true
	}
	if patternFor(keyChapterNoteLine).MatchString(text) || patternFor(keyChapterAuthorNote).MatchString(text) {
		return true
	}
	if a.IsModeratorNoticeText(text) || a.IsForumContentNoiseLine(text) {
		return true
	}
	if patternFor(keyChapterSymbolOnly).MatchString(text) {
		return true
	}
	if patternFor(keyChapterStatusHeading).MatchString(text) {
		return true
	}
	if a.isBodySectionMarker(text) {
		return true
	}
	return false
}

// ShortenGluedTitle 处理「章节标记 + 标题 + 同段正文」粘在一起的标题行，
// 只保留章号后面紧跟的那一小段（`第1节风情万种一缕阳光透过…` → `第1节风情万种`）。
// 读不出可信标题时返回空串，由调用方退回「第N章」。
func ShortenGluedTitle(text string) string {
	trimmed := strings.TrimSpace(text)
	location := chapterHeadingRe.FindStringIndex(trimmed)
	if location == nil {
		return ""
	}
	marker := strings.TrimSpace(trimmed[:location[1]])
	rest := strings.TrimSpace(strings.TrimLeft(trimmed[location[1]:], " 　:：、，,.-—_"))
	runes := []rune(rest)
	if len(runes) == 0 {
		return marker
	}
	limit := 6
	if len(runes) < limit {
		limit = len(runes)
	}
	// 正文一般从「逗号/句号/引号/破折号」开始，遇到句读就停
	for index, char := range runes[:limit] {
		if strings.ContainsRune("。！？!?，,；;：:「」“”…—-", char) {
			limit = index
			break
		}
	}
	title := strings.TrimSpace(string(runes[:limit]))
	if title == "" || len([]rune(title)) < 2 {
		return ""
	}
	return truncate(strings.TrimSpace(marker+title), 40)
}

// splitNumberedListChapters 把「空章节」串并回正文：
// 当相邻若干章都只有标题、没有正文，且标题是 `0671 兽行人` 这种「编号 + 短名」时，
// 它们是合辑的目录，不是章节。返回被合并的段数与合并后的列表。
func splitNumberedListChapters(items []processedChapter) (int, []processedChapter) {
	if len(items) < 3 {
		return 0, items
	}
	result := make([]processedChapter, 0, len(items))
	mergedCount := 0
	run := make([]processedChapter, 0, len(items))
	flush := func() {
		if len(run) == 0 {
			return
		}
		if len(run) >= 3 {
			// 整段并成一段正文；标题留空交给「第N章」兜底，避免把目录条目当章名
			texts := make([]string, 0, len(run))
			for _, item := range run {
				texts = append(texts, strings.TrimSpace(item.heading))
			}
			result = append(result, processedChapter{
				heading:  "",
				body:     strings.Join(texts, "\n\n"),
				sourceNo: run[0].sourceNo,
			})
			mergedCount += len(run)
		} else {
			result = append(result, run...)
		}
		run = run[:0]
	}
	for _, item := range items {
		if isNumberedListHeading(item.heading) && strings.TrimSpace(item.body) == "" {
			run = append(run, item)
			continue
		}
		flush()
		result = append(result, item)
	}
	flush()
	return mergedCount, result
}

// isNumberedListHeading 判断 `0671 兽行人`、`12 观刑记` 这类「编号 + 短名」目录行。
func isNumberedListHeading(value string) bool {
	text := strings.TrimSpace(value)
	match := patternFor(keyChapterNumberedList).FindStringSubmatch(text)
	if match == nil {
		return false
	}
	rest := strings.TrimSpace(match[1])
	if len([]rune(rest)) < 2 || len([]rune(rest)) > 20 {
		return false
	}
	if sentenceCutRe.MatchString(rest) {
		return false
	}
	return HasHan(rest)
}

// foldEmptyVolumeChapters 把只有卷名、没有正文的「空章」（`第一部`、`第二部`）并进下一章，
// 卷名作为章标题的前缀，避免产出几百个字一节的空章节。
func foldEmptyVolumeChapters(items []processedChapter) (int, []processedChapter) {
	if len(items) < 2 {
		return 0, items
	}
	result := make([]processedChapter, 0, len(items))
	folded := 0
	for _, item := range items {
		if len(result) > 0 && strings.TrimSpace(item.body) == "" &&
			strings.TrimSpace(result[len(result)-1].heading) == "" {
			result = result[:len(result)-1]
			folded++
		}
		if len(result) > 0 && strings.TrimSpace(result[len(result)-1].body) == "" {
			previous := &result[len(result)-1]
			previous.heading = strings.TrimSpace(previous.heading + " " + item.heading)
			previous.body = item.body
			previous.sourceNo = item.sourceNo
			folded++
			continue
		}
		result = append(result, item)
	}
	return folded, result
}

// isBodySectionMarker 判断 `正文风情万种` 这类栏目行：它只是分节提示，
// 真正的章节标题要么紧跟其后（`正文 第3章 xxx`），要么在下一段。
// `正文001楔子`、`正文第75章` 这种带流水号/章号的是真章节行，不算栏目行。
func (a *Adapter) isBodySectionMarker(text string) bool {
	trimmed := strings.TrimSpace(text)
	match := patternFor(keyChapterBodySection).FindStringSubmatch(trimmed)
	if match == nil {
		return false
	}
	rest := strings.TrimSpace(match[1])
	if rest == "" {
		return true
	}
	if patternFor(keyChapterBodyNoHeading).MatchString(trimmed) || patternFor(keyChapterWordLine).MatchString(rest) {
		// 带流水号/章号 → 由边界规则去归一，不算噪声
		return false
	}
	return len([]rune(rest)) <= 8
}

// stripBodySectionPrefix 去掉 `正文` / `正文001` 前缀，把其后的真实标题还回来。
func (a *Adapter) StripBodySectionPrefix(text string) string {
	trimmed := strings.TrimSpace(text)
	match := patternFor(keyChapterBodySection).FindStringSubmatch(trimmed)
	if match == nil {
		return text
	}
	rest := strings.TrimSpace(match[1])
	if rest == "" {
		return text
	}
	if index := patternFor(keyChapterBodySectionNo).FindStringIndex(rest); index != nil && index[1] < len(rest) && index[1] > 0 {
		// `正文001楔子`：拿掉行首的章号，保留「楔子」，章号由 SanitizeTitle 的序号统一处理
		return strings.TrimSpace(rest[index[1]:])
	}
	return rest
}

// BuildChaptersFromContent 把整篇正文切成章节，并做 R1/R3/R4/R5/R15 后处理。
// 返回章节列表与可能被调整过的正文（单章帖会剥掉正文首行的章节标题）。
func (a *Adapter) BuildChaptersFromContent(ref model.DetailRef, title, author, contentText string) ([]model.Chapter, string) {
	parsedChapter := a.ParseSeriesChapterTitle(title)
	splits := a.postProcessSplits(a.SplitContentByChapter(contentText))
	bookTitle := a.bookTitleForChapters(title)

	chapters := make([]model.Chapter, 0, len(splits))
	if len(splits) > 0 {
		for _, split := range splits {
			chapterID := fmt.Sprintf("%s_ch%d", ref.SourceID, split.SequenceNo)
			chapterURL := fmt.Sprintf("%s#ch%d", ref.SourceURL, split.SequenceNo)
			// `我的姐姐是美女-I正第001章-~小无赖~正`：书名已经在文章标题里，章节名不再重复。
			chapterTitle := a.StripBookTitlePrefix(split.Title, bookTitle)
			chapters = append(chapters, model.Chapter{
				SourceID:        chapterID,
				ChapterNo:       split.ChapterNo,
				Title:           chapterTitle,
				ContentText:     split.ContentText,
				ContentHTML:     split.ContentHTML,
				ContentMarkdown: split.ContentText,
				ContentHash:     htmltext.ContentHash(chapterTitle, author, split.ContentText),
				SourceURL:       chapterURL,
			})
		}
		return chapters, contentText
	}

	// 单章帖：正文里的章节行会被单独成段，剥离后章节标题由章节表承载，
	// 避免正文开头重复一遍标题或把标题粘到正文首句上。
	heading := a.LeadingChapterHeading(contentText)
	chapterNo, chapterTitle := a.SingleChapterFromTitle(heading, parsedChapter)
	if chapterNo > 0 {
		if stripped := a.StripLeadingChapterHeading(contentText, parsedChapter); stripped != contentText {
			contentText = stripped
		}
	}
	if chapterNo > 0 && chapterTitle != "" {
		cleanTitle := a.StripBookTitlePrefix(a.sanitizeChapterTitle(chapterTitle, chapterNo), bookTitle)
		chapters = append(chapters, model.Chapter{
			SourceID:        fmt.Sprintf("%s_ch1", ref.SourceID),
			ChapterNo:       chapterNo,
			Title:           cleanTitle,
			ContentText:     contentText,
			ContentHTML:     a.ContentTextToHTML(contentText),
			ContentMarkdown: contentText,
			ContentHash:     htmltext.ContentHash(cleanTitle, author, contentText),
			SourceURL:       fmt.Sprintf("%s#ch1", ref.SourceURL),
		})
	}
	if len(chapters) == 0 {
		chapters = a.FallbackChapters(ref, contentText, author)
	}
	return chapters, contentText
}

type processedChapter struct {
	heading  string
	body     string
	sourceNo int
}

// postProcessSplits 过滤/合并/去重章节，并重排章号与兜底标题。
func (a *Adapter) postProcessSplits(splits []SplitChapter) []SplitChapter {
	if len(splits) == 0 {
		return nil
	}
	items := make([]processedChapter, 0, len(splits))
	for _, split := range splits {
		heading, body := a.splitChapterBody(split.ContentText, split.Title)
		if a.IsNonChapterLine(heading) {
			// 分隔线 / PS 备注行：不作为章节，正文并入相邻章节。
			if len(items) == 0 {
				if len(splits) > 0 {
					// 暂存到 pending，稍后并入下一章
					items = append(items, processedChapter{heading: "", body: strings.TrimSpace(body + "\n\n" + heading), sourceNo: 0})
				}
				continue
			}
			items[len(items)-1].body = joinBody(items[len(items)-1].body, heading)
			items[len(items)-1].body = joinBody(items[len(items)-1].body, body)
			continue
		}
		items = append(items, processedChapter{heading: heading, body: body, sourceNo: split.SourceChapterNo})
	}
	if len(items) == 0 {
		return nil
	}

	// 相邻两段同标题：多半是翻页时标题又出现一次（`(5)歌坛新星` 在第二页开头重复），
	// 合并成一章，避免产出重复章节标题。
	sameHeadingMerged := make([]processedChapter, 0, len(items))
	for _, item := range items {
		if len(sameHeadingMerged) > 0 {
			previous := &sameHeadingMerged[len(sameHeadingMerged)-1]
			key := normalizeHeadingKey(previous.heading)
			if key != "" && key == normalizeHeadingKey(item.heading) {
				previous.body = joinBody(previous.body, item.body)
				continue
			}
			// 栏目行（`正文风情万种`）后面紧跟的那一章：栏目名当章标题，不单列一章
			if a.isBodySectionMarker(previous.heading) && strings.TrimSpace(previous.body) == "" {
				previous.heading = item.heading
				previous.body = item.body
				previous.sourceNo = item.sourceNo
				continue
			}
			// 卷标题（`第一卷 风起`）后面紧跟的那一章：卷名并入章标题，不单列一章
			if patternFor(keyChapterVolumeHeading).MatchString(strings.TrimSpace(previous.heading)) &&
				len([]rune(strings.TrimSpace(previous.body))) < minChapterBodyRunes {
				previous.heading = strings.TrimSpace(previous.heading + " " + item.heading)
				previous.body = item.body
				previous.sourceNo = item.sourceNo
				continue
			}
		}
		sameHeadingMerged = append(sameHeadingMerged, item)
	}
	items = sameHeadingMerged

	// R4：极短章节并入上一章（首章则并入下一章）。
	merged := make([]processedChapter, 0, len(items))
	for _, item := range items {
		body := strings.TrimSpace(item.body)
		if len([]rune(body)) < minChapterBodyRunes {
			if len(merged) > 0 {
				merged[len(merged)-1].body = joinBody(merged[len(merged)-1].body, body)
				continue
			}
			// 首章极短：先建一个占位，等后续章节把它吞掉
			merged = append(merged, processedChapter{heading: item.heading, body: body, sourceNo: item.sourceNo})
			continue
		}
		if len(merged) == 1 && len([]rune(strings.TrimSpace(merged[0].body))) < minChapterBodyRunes {
			// 上一章是极短首章：把它并入当前章
			body = joinBody(merged[0].body, body)
			merged = merged[:0]
		}
		merged = append(merged, processedChapter{heading: item.heading, body: body, sourceNo: item.sourceNo})
	}

	// R5：正文重复的章节只保留第一份。
	seen := make(map[string]bool, len(merged))
	deduped := make([]processedChapter, 0, len(merged))
	for _, item := range merged {
		key := hashChapterBody(item.body)
		if key != "" && seen[key] {
			continue
		}
		seen[key] = true
		deduped = append(deduped, item)
	}
	if len(deduped) == 0 {
		deduped = merged
	}

	// 相邻的「编号 + 短名」行（`0671 兽行人`、`0670 美人之用`）成串出现时，
	// 是合辑的目录列表而不是章节：并成一段正文，避免把目录当成几百个空章节。
	if list, rest := splitNumberedListChapters(deduped); list > 0 {
		deduped = rest
	}

	// 相邻的空章（`第一部`、`第二部`）后面紧跟的那章：卷名并入章标题，不单列一章。
	if folded, rest := foldEmptyVolumeChapters(deduped); folded > 0 {
		deduped = rest
	}

	// 首章开头如果是整本书的目录列表，去掉这部分（R3）。
	if len(deduped) > 0 {
		deduped[0].body = a.stripTocLead(deduped[0].body)
	}

	result := make([]SplitChapter, 0, len(deduped))
	for index, item := range deduped {
		chapterNo := index + 1
		text := strings.TrimSpace(joinBody(item.heading, item.body))
		if text == "" {
			continue
		}
		title := a.CleanChapterTitle(item.heading)
		if a.IsNonChapterLine(title) || !HasHan(title) || len([]rune(title)) < 2 {
			title = fmt.Sprintf("第%d章", chapterNo)
		}
		if patternFor(keyChapterNoOnly).MatchString(title) && item.sourceNo > 0 {
			title = fmt.Sprintf("第%d章", item.sourceNo)
		}
		result = append(result, SplitChapter{
			ChapterNo:       chapterNo,
			SourceChapterNo: item.sourceNo,
			SequenceNo:      chapterNo,
			Title:           truncate(title, 240),
			ContentText:     text,
			ContentHTML:     a.ContentTextToHTML(text),
		})
	}
	return result
}

// splitChapterBody 把章节文本拆成「标题行」与「正文」。
func (a *Adapter) splitChapterBody(text, title string) (string, string) {
	clean := strings.TrimSpace(text)
	first, rest := splitFirstParagraph(clean)
	if strings.TrimSpace(first) == strings.TrimSpace(title) || a.CleanChapterTitle(first) == strings.TrimSpace(title) {
		return stripNumberedHeadingPrefix(first), strings.TrimSpace(rest)
	}
	return strings.TrimSpace(title), clean
}

// isVolumePrefixedHeading 判断「卷名 + 第N章 + 短标题」这种行，并排除正文句子。
func (a *Adapter) isVolumePrefixedHeading(text string) bool {
	trimmed := strings.TrimSpace(text)
	if !patternFor(keyChapterVolumePrefixed).MatchString(trimmed) {
		return false
	}
	if patternFor(keyChapterProseHint).MatchString(trimmed) {
		// `他翻到第3章`、`我看了第2章` 这类是正文
		return false
	}
	return true
}

// normalizeHeadingKey 归一化标题，用于「相邻同标题」判定（去序号前缀、去空白）。
func normalizeHeadingKey(text string) string {
	clean := strings.TrimSpace(balanceBrackets(stripNumberedHeadingPrefix(strings.TrimSpace(text))))
	clean = strings.ReplaceAll(clean, " ", "")
	return strings.ReplaceAll(clean, "　", "")
}

func splitFirstParagraph(text string) (string, string) {
	if index := strings.Index(text, "\n\n"); index >= 0 {
		return strings.TrimSpace(text[:index]), text[index+2:]
	}
	return strings.TrimSpace(text), ""
}

func joinBody(head, tail string) string {
	head = strings.TrimSpace(head)
	tail = strings.TrimSpace(tail)
	switch {
	case head == "":
		return tail
	case tail == "":
		return head
	default:
		return head + "\n\n" + tail
	}
}

func hashChapterBody(body string) string {
	trimmed := strings.TrimSpace(body)
	if len([]rune(trimmed)) < minChapterBodyRunes {
		return ""
	}
	return htmltext.ContentHash("", "", trimmed)
}

// stripTocLead 去掉正文首章开头那段「整本书目录」（连续标题行、无正文）。
func (a *Adapter) stripTocLead(body string) string {
	paragraphs := strings.Split(body, "\n\n")
	consumed := 0
	total := 0
	for _, paragraph := range paragraphs {
		text := strings.TrimSpace(paragraph)
		if text == "" {
			consumed++
			continue
		}
		if !a.looksLikeTocLine(text) {
			break
		}
		total += len([]rune(text))
		if total > tocLeadMaxRunes {
			break
		}
		consumed++
	}
	if consumed < 3 || consumed >= len(paragraphs) {
		return body
	}
	return strings.TrimSpace(strings.Join(paragraphs[consumed:], "\n\n"))
}

// looksLikeTocLine 判断一行是否像目录项：章节标题、短标题、无句末标点。
func (a *Adapter) looksLikeTocLine(text string) bool {
	if len([]rune(text)) > 40 || sentenceEndRe.MatchString(text) {
		return false
	}
	normalized := a.NormalizeContentWidth(text)
	if chapterHeadingRe.MatchString(normalized) || patternFor(keyChapterPrefixed).MatchString(normalized) {
		return true
	}
	if patternFor(keyChapterNumericHeading).MatchString(normalized) || starHeadingRe.MatchString(normalized) {
		return true
	}
	if titleNumberColonRe.MatchString(normalized) {
		return true
	}
	return false
}
