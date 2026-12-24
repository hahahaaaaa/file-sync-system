package sis001

import (
	"regexp"
	"sync/atomic"
)

// 本文件把「文本格式规则」统一成可配置的正则键：
//   - 默认值就是内置正则（后端规则库不可用/规则被关闭时用它，行为与历史一致）；
//   - 后端 `/api/crawler/rules/pattern` 里同 key 的规则会覆盖默认值，worker 抓到规则后
//     不用改代码、不用重新发版就能调整解析口径。
// 新增规则的做法：这里加一个 key + 默认值，后端 `exportPatternRule.json` 里加同 key 的条目，
// 代码用 a.pattern(key) 取用即可。

const (
	// 书名（title）规则
	keyTitleLeadingTag          = "sis001.title.leadingTag"
	keyTitleAsciiTag            = "sis001.title.asciiTag"
	keyTitleDigitsTag           = "sis001.title.digitsTag"
	keyTitleWholeBracket        = "sis001.title.wholeBracket"
	keyTitleTrailingStatus      = "sis001.title.trailingStatus"
	keyTitleMainSubtitle        = "sis001.title.mainSubtitle"
	keyTitleCompletionPart      = "sis001.title.completionPart"
	keyTitleBracketNoise        = "sis001.title.bracketNoise"
	keyTitlePublisherTag        = "sis001.title.publisherTag"
	keyTitleActivityTag         = "sis001.title.activityTag"
	keyTitleSeriesChapterSuffix = "sis001.title.seriesChapterSuffix"
	keyTitleRangeSuffix         = "sis001.title.rangeSuffix"
	keyTitleAuthorSuffix        = "sis001.title.authorSuffix"
	keyTitleWeak                = "sis001.title.weak"
	keyTitleDateOnly            = "sis001.title.dateOnly"
	keyTitleSeriesNoise         = "sis001.title.seriesNoiseTag"

	// 章节（chapter）规则
	keyChapterHeading        = "sis001.chapter.heading"
	keyChapterStatusHeading  = "sis001.chapter.statusHeading"
	keyChapterBodySection    = "sis001.chapter.bodySectionMarker"
	keyChapterNumberedPrefix = "sis001.chapter.numberedPrefix"
	keyChapterVolumeChapter  = "sis001.chapter.volumeChapter"
	keyChapterVolumePrefixed = "sis001.chapter.volumePrefixed"
	keyChapterProseHint      = "sis001.chapter.proseHint"
	keyChapterVolumeHeading  = "sis001.chapter.volumeHeading"
	keyChapterWordLine       = "sis001.chapter.wordLine"
	keyChapterWordPrefix     = "sis001.chapter.wordPrefix"
	keyChapterNumberedList   = "sis001.chapter.numberedListEntry"
	keyChapterBodyNoHeading  = "sis001.chapter.bodyNoHeading"
	keyChapterBareHeading    = "sis001.chapter.bareHeading"
	keyChapterNumericHeading = "sis001.chapter.numericHeading"
	keyChapterPrefixed       = "sis001.chapter.prefixedHeading"
	keyChapterNoteLine       = "sis001.chapter.noteLine"
	keyChapterAuthorNote     = "sis001.chapter.authorNote"
	keyChapterDivider        = "sis001.chapter.divider"
	keyChapterSymbolOnly     = "sis001.chapter.symbolOnly"
	keyChapterNoOnly         = "sis001.chapter.chapterNoOnly"
	keyChapterBareMarker     = "sis001.chapter.bareMarker"
	keyChapterBodySectionNo  = "sis001.chapter.bodySectionNo"
)

// defaultPatterns 是各规则键的内置默认正则（与历史实现逐字一致）。
var defaultPatterns = map[string]*regexp.Regexp{
	keyTitleLeadingTag:     regexp.MustCompile(`^[\s　]*[\[【]([^\[\]【】]{1,24})[\]】][\s　]*`),
	keyTitleAsciiTag:       regexp.MustCompile(`^[A-Za-z][A-Za-z0-9._\-]{0,15}$`),
	keyTitleDigitsTag:      regexp.MustCompile(`^[0-9]{1,10}$`),
	keyTitleWholeBracket:   regexp.MustCompile(`^[\s　]*[\[【]([^\[\]【】]{1,80})[\]】][\s　]*$`),
	keyTitleTrailingStatus: regexp.MustCompile(`[\s　]*[（(【\[]?(?:全|全文完|完结|完結|已完结|已完結|完本|全本|连载中|連載中)[）)】\]]?[\s　]*$`),
	keyTitleMainSubtitle:   regexp.MustCompile(`^(.{2,80}?)[\s　]*(?:--|——|—|－)[\s　]*(.{1,80})$`),
	keyTitleCompletionPart: regexp.MustCompile(`^第?[0-9一二三四五六七八九十百]+[部卷](?:完|完结|完結|全)?$`),
	keyTitleBracketNoise:   regexp.MustCompile(`^(?:更新.*|连载.*|連載.*|已?完结|已?完結|全文完|完本|全本|大?结局|终章|終章|带插图.*|帶插圖.*|优化版.*|優化版.*|未删节.*|未刪節.*|[0-9]{4}\s*年.*|全|txt.*|作者.*)$`),
	keyTitlePublisherTag:   regexp.MustCompile(`^(?:河图|河圖|鲜网|鮮網|晋江|晉江|起点|起點|纵横|縱橫|塔读|番茄|掌阅|简书|龍馬|龙马)`),
	keyTitleActivityTag:    regexp.MustCompile(`^(?:[0-9]{2,4}\s*)?(?:文心雕龙|文心雕龍|岁末征文|歲末征文|征文|活動|活动|大赛|大賽|评文|評文|第[0-9一二三四五六七八九十]{1,3}届)`),
	// `海外母子系列-251稚子生辰求口福 慈亲含笑奉唇香`：书名 + 横杠 + 章号（可选章名）。
	// 书名部分必须以汉字/书名号结尾，避免把 `我的处女是抽奖礼物03-04` 这种范围当成章号。
	keyTitleSeriesChapterSuffix: regexp.MustCompile(`^(.{2,40}?[\p{Han}》】」』])\s*[-－—–_]\s*([0-9]{1,4})\s*[.．、:：]?\s*(.{0,60})$`),
	keyTitleRangeSuffix:         regexp.MustCompile(`[\s　]*[（(]\s*[0-9０-９零〇一二两兩三四五六七八九十百千万]+\s*[-~～至到]\s*[0-9０-９零〇一二两兩三四五六七八九十百千万]+\s*[）)]\s*$`),
	keyTitleAuthorSuffix:        regexp.MustCompile(`\s*作者\s*[:：].*$`),
	keyTitleWeak:                regexp.MustCompile(`^(?:[0-9０-９]{1,5}\s*[-~～至到—–_]{1,3}\s*[0-9０-９]{1,5}(?:章|节|完|全)?|\d{4}[-/年]\d{1,2}[-/月]\d{1,2}日?|更新至.*|.*完本|\d+)$`),
	keyTitleDateOnly:            regexp.MustCompile(`^(?:[0-9]{2,4}\s*年\s*)?[0-9]{1,2}\s*月\s*[0-9]{1,2}\s*日?(?:更新|更)?$`),
	keyTitleSeriesNoise: regexp.MustCompile(
		`^(?:` +
			`(?:原创|原創|转帖|轉帖)?最?全(?:本)?` +
			`|(?:未删节|未刪節|无删节|無刪節)全(?:本)?` +
			`|作者[:：]?.*` +
			`|全\d+帖` +
			`|[0-9０-９零〇一二两兩三四五六七八九十百千万]+[-~～至到—–_]{1,3}\s*[0-9０-９零〇一两兩三四五六七八九十百千万]+(?:章|节|節|帖|集|回)?(?:完结|完結|完|全)?` +
			`|更新至.*` +
			`|\d{4}\.\d{1,2}\.\d{1,2}更新.*完` +
			`)$`),

	keyChapterHeading:        regexp.MustCompile(`^[【\[]?\s*(?:第[\p{Han}0-9]+[章节卷部回集篇]|序章|楔子|番外|后记|完结|未完待续)`),
	keyChapterStatusHeading:  regexp.MustCompile(`^(?:未完待续|未完待續|待续|待續|全文完|全书完|全書完|完本|完结|完結|已完结|已完結|终章|終章|大结局|大結局|the\s*end|待更新|更新中)[\s…\.。!！?？~～\-—:：]*$`),
	keyChapterBodySection:    regexp.MustCompile(`^正文\s*[:：]?\s*(.{0,16})$`),
	keyChapterNumberedPrefix: regexp.MustCompile(`^[0-9０-９]{1,4}\s*[.．、]\s*(第\s*[0-9０-９零〇一二两兩三四五六七八九十百千]{1,6}\s*[章节節回]|[序楔番])`),
	keyChapterVolumeChapter:  regexp.MustCompile(`^[0-9０-９]{1,3}\s*[-－—–]\s*[0-9０-９]{1,4}$`),
	keyChapterVolumePrefixed: regexp.MustCompile(`^[\p{Han}A-Za-z0-9·]{1,10}第\s*[0-9０-９零〇一二两兩三四五六七八九十百千]{1,6}\s*[章节節回篇][\p{Han}A-Za-z0-9·]{0,14}$`),
	keyChapterProseHint:      regexp.MustCompile(`[的了是我他她你说在有你们个这那就都很会到去来着]`),
	keyChapterVolumeHeading:  regexp.MustCompile(`^第[0-9０-９零〇一二两兩三四五六七八九十百千]{1,4}[卷部篇][\s　:：、.\-—]{0,2}[\p{Han}A-Za-z0-9《》【】]{1,20}$`),
	keyChapterWordLine:       regexp.MustCompile(`^(?:正文\s*)?第\s*[0-9０-９零〇一二两兩三四五六七八九十百千]{1,6}\s*[章节節回]\s*[:：、.．]?$`),
	keyChapterWordPrefix:     regexp.MustCompile(`^(?:正文\s*)?第\s*[0-9０-９]{1,6}\s*[章节節回]`),
	keyChapterNumberedList:   regexp.MustCompile(`^[0-9]{2,4}\s{1,3}(\S.{0,20})$`),
	keyChapterBodyNoHeading:  regexp.MustCompile(`^正文\s*(?:[0-9]{3}|第\s*[0-9０-９零〇一二两兩三四五六七八九十百千]{1,6}\s*[章节節回])\s*[\p{Han}A-Za-z《【（(][^。！？!?，,；;]{0,15}$`),
	keyChapterBareHeading:    regexp.MustCompile(`^[0-9]{1,4}\s*[\p{Han}A-Za-z《【（(][^。！？!?，,；;]{0,15}$`),
	keyChapterNumericHeading: regexp.MustCompile(`^[\s　]*(?:[（(]\s*[0-9０-９零〇一二两兩三四五六七八九十百千万]+\s*[）)]\s*[\p{Han}A-Za-z0-9《》【】（）()·:：、，,.\-_—\s]{1,80}|[0-9０-９]{1,4}\s*[.．、]\s*[\p{Han}A-Za-z0-9].{0,80})$`),
	// 前缀放宽到 24 字并允许书名里的横杠/间隔号：`我的姐姐是美女-I正第001章-~小无赖~正`
	// 这类「书名+分部+第N章+章名」的标题原先只允许 4 个纯汉字前缀，导致整本书一章都切不出来。
	keyChapterPrefixed:      regexp.MustCompile(`^[\p{Han}A-Za-z0-9\-－—_·]{0,24}[ 　]*第[\p{Han}0-9]{1,6}[章节卷部回集篇](?:$|[ 　]*[:：、.\-—~～][ 　]*.{0,60}$|[ 　]+.{1,60}$)`),
	keyChapterNoteLine:      regexp.MustCompile(`(?i)^(?:ps\s*\d{0,2}|p\.s\.)\s*[:：]`),
	keyChapterAuthorNote:    regexp.MustCompile(`^(?:作者的话|作者的話|写在前面的?话|寫在前面的?話|写在最后|写在末尾|后记|後記|完本感言|题外话|题外話|以下是作者|说明一下)`),
	keyChapterDivider:       regexp.MustCompile(`^[\s=＝*＊※_~～\-—―─━+＋#＃]{3,}$`),
	keyChapterSymbolOnly:    regexp.MustCompile(`^[\s\p{P}\p{S}]+$`),
	keyChapterNoOnly:        regexp.MustCompile(`^第?\s*[0-9０-９零〇一二两兩三四五六七八九十百千]{1,6}\s*[章节節卷部回集篇]?$`),
	keyChapterBareMarker:    regexp.MustCompile(`^[（(]?\s*(?:第\s*)?[0-9０-９零〇一二两兩三四五六七八九十百千]{1,8}\s*[）)]?\s*[章节節卷部回集篇]?$`),
	keyChapterBodySectionNo: regexp.MustCompile(`^[0-9]{3,4}`),
}

// activePatterns 是后端规则库下发的覆盖值（key -> 正则）。进程级共享：
// 规则按站点命名空间（`sis001.` 前缀）区分，worker 每次抓取任务开始时会刷新一次。
var activePatterns atomic.Value

// patternFor 取生效的正则：后端规则（`pattern` 类型、同 key）优先，缺失时用内置默认值。
// 返回 nil 表示该 key 没有配置也没有默认值，调用方必须容忍。
func patternFor(key string) *regexp.Regexp {
	if value := activePatterns.Load(); value != nil {
		if overrides, ok := value.(map[string]*regexp.Regexp); ok {
			if pattern, ok := overrides[key]; ok && pattern != nil {
				return pattern
			}
		}
	}
	return defaultPatterns[key]
}

// setActivePatterns 用后端下发的规则替换当前生效的正则集合（传 nil 恢复内置默认）。
func setActivePatterns(overrides map[string]*regexp.Regexp) {
	if overrides == nil {
		activePatterns.Store(map[string]*regexp.Regexp(nil))
		return
	}
	activePatterns.Store(overrides)
}
