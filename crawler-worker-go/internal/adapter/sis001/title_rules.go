package sis001

import (
	"regexp"
	"strings"
	"unicode"
)

// 本文件实现《SIS001 章节质量治理与存量清理计划》里的标题规则 R10–R13。
//
// 背景：SIS001 帖子 h1 的结构是「主题分类标签 <a>＋正文标题」，
// 分类标签常常就是作者名（如 `[mohuang321]`），而正文标题的主流写法又是
// `【书名】章节`。文本层面 `[标签]` 与 `【书名】` 无法区分，所以这里按
// 「标签内容像不像作者/分类」来判断，DOM 层（a[href*="typeid="]）由
// ExtractDetailPageParts 负责先剥。

var (
	openBracketRunes  = map[rune]rune{'【': '】', '[': ']', '（': '）', '(': ')'}
	closeBracketRunes = map[rune]rune{'】': '【', ']': '[', '）': '（', ')': '('}

	cjkRuneRe = regexp.MustCompile(`\p{Han}`)
)

// LooksLikeCategoryTag 判断方括号里的内容是不是「分类/作者标签」而不是书名。
// 只有明显像标签时才返回 true，避免把 `【亵渎补奸计划】七日之书` 这种真书名剥掉。
func (a *Adapter) LooksLikeCategoryTag(value, author string) bool {
	tag := strings.TrimSpace(value)
	if tag == "" {
		return true
	}
	if author != "" && strings.EqualFold(strings.TrimSpace(tag), strings.TrimSpace(author)) {
		return true
	}
	// 版本/连载状态/范围（原创全本、未删节全、1-450、更新至57章…）
	if a.isSeriesNoiseTag(tag) {
		return true
	}
	// 无空格的 ASCII ID（mohuang321 / snow_xefd / p.o.s / weilehaowan）；
	// 有空格的是书名（`[What If]假如我有好感值系统`）。
	if patternFor(keyTitleAsciiTag).MatchString(tag) {
		return true
	}
	if patternFor(keyTitleDigitsTag).MatchString(tag) {
		return true
	}
	return false
}

// StripCategoryTagPrefix 反复剥掉开头的分类/作者标签（R10）。
// 剩余部分为空时保留原样，避免把标题清空。
func (a *Adapter) StripCategoryTagPrefix(text, author string) string {
	current := strings.TrimSpace(text)
	for i := 0; i < 4; i++ {
		match := patternFor(keyTitleLeadingTag).FindStringSubmatch(current)
		if match == nil {
			break
		}
		if !a.LooksLikeCategoryTag(match[1], author) {
			break
		}
		rest := strings.TrimSpace(current[len(match[0]):])
		rest = strings.TrimLeft(rest, "　 、,，:：·-—")
		if rest == "" {
			break
		}
		if !cjkRuneRe.MatchString(rest) && len([]rune(rest)) < 2 {
			break
		}
		current = rest
	}
	return current
}

// balanceBrackets 配平括号（R12）：截掉以开括号结尾的未闭合残段，并去掉空括号。
func balanceBrackets(text string) string {
	value := strings.TrimSpace(text)
	for i := 0; i < 4; i++ {
		trimmed := strings.TrimRight(value, " \t　")
		if trimmed == "" {
			return ""
		}
		last := []rune(trimmed)
		if closer, ok := openBracketRunes[last[len(last)-1]]; ok && closer != 0 {
			// 以开括号结尾：从最后一个未被配对的同类开括号处截断
			opens := 0
			cut := -1
			for idx, r := range trimmed {
				if r == last[len(last)-1] {
					opens++
					cut = idx
				} else if r == closer {
					opens--
				}
			}
			if opens > 0 && cut > 0 {
				value = strings.TrimRight(trimmed[:cut], " \t　、,，:：")
				continue
			}
			value = strings.TrimRight(trimmed[:cut], " \t　、,，:：")
			if value == "" {
				return ""
			}
			continue
		}
		break
	}
	// 去掉空括号和只剩标点的括号
	value = emptyBracketRe.ReplaceAllString(value, "")
	return strings.TrimSpace(value)
}

// unwrapWholeBracket 如果整串就是一对括号包着的书名，则脱掉括号（`【灰】`→`灰`）。
// 状态词也照样脱（`【全文完】`→`全文完`）：脱完才会被 IsWeakArticleTitle 判弱并触发重抓。
func unwrapWholeBracket(text string) string {
	if match := patternFor(keyTitleWholeBracket).FindStringSubmatch(text); match != nil {
		inner := strings.TrimSpace(match[1])
		if inner != "" {
			return inner
		}
	}
	return text
}

func looksLikeStatusWord(text string) bool {
	switch strings.TrimSpace(text) {
	case "全文完", "完本", "完结", "完結", "全", "全本", "已完结", "连载中":
		return true
	}
	return false
}

// bracketGroup 表示标题开头的一对括号及其内容、结束位置与括号种类。
type bracketGroup struct {
	inner string
	end   int
	ascii bool // 用 `[...]` 写的（站点分类标签的写法）
}

// leadingBracketGroupRe 匹配标题开头的一对括号（中英文方括号/圆括号）。
var leadingBracketGroupRe = regexp.MustCompile(`^[\s　]*(?:【([^】]{1,60})】|\[([^\[\]]{1,60})\]|（([^）]{1,60})）|\(([^()]{1,60})\))`)

// splitLeadingBracketGroups 解析标题开头连续的括号组（`【A】【B】C` → A、B）。
func splitLeadingBracketGroups(text string) []bracketGroup {
	groups := make([]bracketGroup, 0, 3)
	rest := text
	offset := 0
	for range 6 {
		match := leadingBracketGroupRe.FindStringSubmatch(rest)
		if match == nil {
			break
		}
		inner := ""
		ascii := false
		for index, candidate := range match[1:] {
			if strings.TrimSpace(candidate) != "" {
				inner = candidate
				ascii = index == 1 // match[2] 是 `\[([^\[\]]{1,60})\]`
				break
			}
		}
		if strings.TrimSpace(inner) == "" {
			break
		}
		end := offset + len(rest) - len(rest[len(match[0]):])
		groups = append(groups, bracketGroup{inner: strings.TrimSpace(inner), end: end, ascii: ascii})
		offset = end
		rest = text[end:]
	}
	return groups
}

// looksLikeHanCategoryTag 判断 `[都市情缘]`、`[修真仙侠]` 这类站点分类标签：
// ASCII 方括号 + 2~6 个纯汉字。
func looksLikeHanCategoryTag(text string) bool {
	runes := []rune(strings.TrimSpace(text))
	if len(runes) < 2 || len(runes) > 6 {
		return false
	}
	for _, char := range runes {
		if !unicode.Is(unicode.Han, char) {
			return false
		}
	}
	return true
}

// isNoiseBracketGroup 判断括号里是不是状态/修饰词而不是书名。
func isNoiseBracketGroup(inner string) bool {
	tag := strings.TrimSpace(inner)
	if tag == "" {
		return true
	}
	if looksLikeStatusWord(tag) || patternFor(keyTitleCompletionPart).MatchString(tag) {
		return true
	}
	return patternFor(keyTitleBracketNoise).MatchString(tag) || patternFor(keyTitlePublisherTag).MatchString(tag)
}

// TitleFromLeadingBrackets 按「开头括号链」取书名（R12 的多括号写法）：
// `【书剑恩丑录后传】【更新至后续】` → `书剑恩丑录后传`；
// `【欲尘堕仙录·东域篇】[带插图全文]#4 …` → `欲尘堕仙录·东域篇`。
// 第一个非状态括号里的内容就是书名；读不出来时返回空串，由调用方走原逻辑。
func (a *Adapter) TitleFromLeadingBrackets(text string) string {
	groups := splitLeadingBracketGroups(text)
	if len(groups) == 0 {
		return ""
	}
	tailStart := -1
	for _, group := range groups {
		if group.ascii && looksLikeHanCategoryTag(group.inner) {
			// `[都市情缘]`、`[修真仙侠]`：站点分类标签，不是书名
			tailStart = group.end
			continue
		}
		// `[绿意盎然] 【2026文心雕龙一一风月长明】【规则怪谈：月夜】【013】…`：
		// 活动名括号后面还有括号时它只是活动抬头，真正的书名在后面的括号里。
		if len(groups) >= 2 && patternFor(keyTitleActivityTag).MatchString(strings.TrimSpace(group.inner)) {
			tailStart = group.end
			continue
		}
		if isNoiseBracketGroup(group.inner) {
			// `【优化版】我的处女是抽奖礼物`：状态词后面的裸标题才是书名
			tailStart = group.end
			continue
		}
		title := strings.TrimSpace(a.StripCategoryTagPrefix(group.inner, ""))
		title = strings.TrimSpace(balanceBrackets(title))
		if title == "" || !HasHan(title) || a.IsWeakArticleTitle(title) {
			return ""
		}
		return title
	}
	// 开头全是标签/状态词：把括号链去掉，用后面剩下的裸标题
	if tailStart > 0 && tailStart < len(text) {
		tail := strings.TrimSpace(text[tailStart:])
		tail = strings.TrimSpace(a.stripTrailingStatus(tail))
		tail = strings.TrimSpace(patternFor(keyTitleRangeSuffix).ReplaceAllString(tail, ""))
		tail = strings.Trim(tail, " 　-—:：,，、")
		if tail != "" && HasHan(tail) && !a.IsWeakArticleTitle(tail) {
			return a.cleanSeriesTitle(tail)
		}
	}
	return ""
}

// SplitMainSubtitle 拆分 `主名--副题` 结构（R11）。只拆不并，展示时可拼回全串。
func SplitMainSubtitle(title string) (string, string) {
	match := patternFor(keyTitleMainSubtitle).FindStringSubmatch(strings.TrimSpace(title))
	if match == nil {
		return strings.TrimSpace(title), ""
	}
	main := strings.TrimSpace(match[1])
	sub := strings.TrimSpace(match[2])
	if main == "" || sub == "" {
		return strings.TrimSpace(title), ""
	}
	return main, sub
}

// NormalizeThreadTitle 是抓取链路上统一的标题清洗入口（列表 ref.Title 与详情 h1 共用）。
// 返回清洗后的标题与「是否必须回站点重抓」标记。
func (a *Adapter) NormalizeThreadTitle(rawTitle, author string) (string, bool) {
	original := strings.TrimSpace(rawTitle)
	if original == "" {
		return "", true
	}
	text := a.CleanThreadTitle(original)
	text = patternFor(keyTitleAuthorSuffix).ReplaceAllString(text, "")
	text = patternFor(keyTitleRangeSuffix).ReplaceAllString(text, "")
	text = a.StripCategoryTagPrefix(text, author)
	text = a.stripHanCategoryTagPrefix(text)
	text = balanceBrackets(text)
	// R18：`【书名】【更新至…】`、`【书名】[带插图全文]#4 …` 只取第一个非状态括号
	if title := a.TitleFromLeadingBrackets(text); title != "" {
		text = title
	} else {
		for i := 0; i < 2; i++ {
			trimmed := strings.TrimSpace(patternFor(keyTitleTrailingStatus).ReplaceAllString(text, ""))
			if trimmed == "" || trimmed == text {
				break
			}
			text = trimmed
		}
		text = strings.TrimSpace(text)
		text = unwrapWholeBracket(text)
	}
	text = strings.Trim(text, " 　-—:：,，、")
	// R11：`主名--副题` 只拆不并，书名取主名
	if main, _ := SplitMainSubtitle(text); main != "" && len([]rune(main)) >= 2 && !a.IsWeakArticleTitle(main) {
		text = main
	}
	if text == "" {
		return original, true
	}
	// 书名等同于作者名（`mohuang321` / `mohuang321`）→ 说明拿到的还是标签
	if author != "" && strings.EqualFold(text, strings.TrimSpace(author)) {
		return original, true
	}
	if a.IsWeakArticleTitle(text) {
		return original, true
	}
	return text, false
}

// stripHanCategoryTagPrefix 剥掉 `[都市情缘]`、`[修真仙侠]` 这类「ASCII 方括号 + 2~6 个汉字」
// 的站点分类标签前缀（它和书名同形，但括号种类不同）。
func (a *Adapter) stripHanCategoryTagPrefix(text string) string {
	current := strings.TrimSpace(text)
	for range 3 {
		groups := splitLeadingBracketGroups(current)
		if len(groups) == 0 {
			break
		}
		first := groups[0]
		if !first.ascii || !looksLikeHanCategoryTag(first.inner) {
			break
		}
		rest := strings.TrimSpace(current[first.end:])
		if rest == "" {
			break
		}
		current = rest
	}
	return current
}

// CleanArticleTitleLocal 只做能本地判定的标题修复（存量清理用，不联网）。
// needsRefetch=true 表示正确书名只存在于站点 h1，必须重抓才能修。
func (a *Adapter) CleanArticleTitleLocal(title, author string) (string, bool) {
	clean, weak := a.NormalizeThreadTitle(title, author)
	if weak {
		return strings.TrimSpace(title), true
	}
	return clean, false
}

// HasHan 判断字符串里是否有汉字（标题有效性下限，见 R13）。
func HasHan(text string) bool {
	for _, r := range text {
		if unicode.Is(unicode.Han, r) {
			return true
		}
	}
	return false
}
