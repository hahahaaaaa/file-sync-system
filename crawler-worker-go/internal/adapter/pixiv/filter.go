package pixiv

import (
	"strings"
	"unicode"
)

// DefaultPurchaseKeywords 是「付费引流作品」的默认关键词（§B3.9）。
// 客户可在站点设置里改；出现误判（例如「全文完」「感谢赞助」）时直接从这里或页面移除。
var DefaultPurchaseKeywords = []string{
	"购买", "付费", "收费", "爱发电", "afdian", "fanbox", "fantia", "patreon",
	"完整版", "全文", "后续请到", "订阅", "赞助",
}

// Filter 只保留简体中文 + R-18（按 xRestrictMax 控制是否收录 R-18G），
// 并可按系列/作品简介过滤付费引流作品。
type Filter struct {
	RequireSimplifiedChinese bool
	RequireR18               bool
	MaxXRestrict             int
	SkipPurchaseIntro        bool
	PurchaseKeywords         []string
	// SkipTitles 书名黑名单（站点参数 skipTitles / 任务参数同名字段，逗号分隔）：
	// 命中就整本不抓。用于「五等分的雨姐」这类站内被大量套用、内容与书名无关的引流系列，
	// 它们的 sourceId 各不相同（实测同名 29 个系列、作者各异），逐个 sourceId 拉黑不现实。
	SkipTitles []string
}

// AcceptTitle 判断书名是否命中黑名单。匹配前统一去空白、转小写：
// 「五等分的雨姐」「五等分的 雨姐」「五等分的雨姐 1」都会命中「五等分的雨姐」。
func (f Filter) AcceptTitle(title string) (bool, string) {
	if len(f.SkipTitles) == 0 {
		return true, ""
	}
	normalized := normalizeTitleText(title)
	if normalized == "" {
		return true, ""
	}
	for _, banned := range f.SkipTitles {
		key := normalizeTitleText(banned)
		if key == "" {
			continue
		}
		if normalized == key || strings.Contains(normalized, key) {
			return false, banned
		}
	}
	return true, ""
}

// normalizeTitleText 去掉所有空白与不可见字符并转小写，用于书名比对。
func normalizeTitleText(value string) string {
	var b strings.Builder
	for _, r := range strings.ToLower(value) {
		switch r {
		case ' ', '\t', '\n', '\r', '\u3000', '\u00a0', '\u200b', '\ufeff':
			continue
		default:
			b.WriteRune(r)
		}
	}
	return b.String()
}

// Accept 返回 (ok, reason)。reason 用于统计与日志，不含标题/正文。
func (f Filter) Accept(language string, xRestrict int) (bool, string) {
	if f.RequireSimplifiedChinese && !strings.EqualFold(strings.TrimSpace(language), "zh-cn") {
		return false, "lang"
	}
	if f.RequireR18 && xRestrict < 1 {
		return false, "r18"
	}
	max := f.MaxXRestrict
	if max <= 0 {
		max = 2
	}
	if xRestrict > max {
		return false, "xrestrict_max"
	}
	return true, ""
}

// AcceptIntro 判断系列/作品简介是否命中付费引流关键词。
// 返回 (ok, reason, keyword)：ok=false 时 reason="purchase_intro"，keyword 是命中的词（只记关键词，不记全文）。
func (f Filter) AcceptIntro(intro string) (bool, string, string) {
	if !f.SkipPurchaseIntro {
		return true, "", ""
	}
	text := strings.ToLower(stripHTML(intro))
	if strings.TrimSpace(text) == "" {
		return true, "", ""
	}
	keywords := f.PurchaseKeywords
	if len(keywords) == 0 {
		keywords = DefaultPurchaseKeywords
	}
	for _, keyword := range keywords {
		keyword = strings.TrimSpace(keyword)
		if keyword == "" {
			continue
		}
		if strings.Contains(text, strings.ToLower(keyword)) {
			return false, "purchase_intro", keyword
		}
	}
	return true, "", ""
}

// SkipError 表示适配器主动跳过（不是失败）。pipeline 会据此标记 skipped 并写入具体原因，
// 避免把「付费引流作品」误显示成「已有文章」。
type SkipError struct {
	Reason  string
	Message string
	Keyword string
}

func (e *SkipError) Error() string {
	if e.Message != "" {
		return e.Message
	}
	return "skipped: " + e.Reason
}

func (f Filter) fromRequest(request map[string]any) Filter {
	return filterFromOptions(request)
}

// hasNovelTitle 判断标题里有没有「正式书名」：至少含一个字母、数字或汉字。
// 只由标点/空白/括号/省略号组成的标题（「.」「…」「《》」「??」「——」）视为没有正式书名，
// 列表与详情两层都直接跳过，避免把「《.》」这种占位条目建进任务与书库。
func hasNovelTitle(title string) bool {
	for _, r := range title {
		if unicode.IsLetter(r) || unicode.IsDigit(r) {
			return true
		}
	}
	return false
}
