package text

import (
	"crypto/sha256"
	"encoding/hex"
	"regexp"
	"strings"

	"github.com/PuerkitoBio/goquery"
	"golang.org/x/text/unicode/norm"
)

var (
	spaceRe       = regexp.MustCompile(`[ \t\r\f\v]+`)
	lineSpaceRe   = regexp.MustCompile(` *\n *`)
	manyNewlineRe = regexp.MustCompile(`\n{3,}`)
	anySpaceRe    = regexp.MustCompile(`\s+`)
)

var (
	brRe        = regexp.MustCompile(`(?i)<br\s*/?>`)
	blockEndRe  = regexp.MustCompile(`(?i)</(p|div|summary|h[1-6]|li|tr)>`)
	tagRe       = regexp.MustCompile(`(?s)<[^>]*>`)
	entityPairs = strings.NewReplacer(
		"&nbsp;", " ", "&amp;", "&", "&lt;", "<", "&gt;", ">",
		"&quot;", "\"", "&#39;", "'", "&apos;", "'", "&hellip;", "…", "&mdash;", "—",
	)
)

// HTMLToText 把 HTML 正文转成纯文本：保留段落换行、去掉标签与实体。
// pixiv 章节正文是 HTML（<p>/<br>/<summary> + 实体），直接按字符数统计会把标签算进字数。
func HTMLToText(raw string) string {
	if strings.TrimSpace(raw) == "" {
		return ""
	}
	value := brRe.ReplaceAllString(raw, "\n")
	value = blockEndRe.ReplaceAllString(value, "\n\n")
	value = tagRe.ReplaceAllString(value, "")
	value = entityPairs.Replace(value)
	return CleanText(value)
}

var removeSelectors = []string{
	"script",
	"style",
	"iframe",
	"noscript",
	"form",
	".quote",
	".blockcode",
	".signatures",
	".attach_nopermission",
	".ad",
	".ads",
	".share",
	".comment",
	".comments",
}

func CleanHTML(raw string) (contentText, contentHTML, contentMarkdown string) {
	if strings.TrimSpace(raw) == "" {
		return "", "", ""
	}
	doc, err := goquery.NewDocumentFromReader(strings.NewReader(raw))
	if err != nil {
		return CleanText(raw), raw, CleanText(raw)
	}
	for _, selector := range removeSelectors {
		doc.Find(selector).Each(func(_ int, selection *goquery.Selection) {
			selection.Remove()
		})
	}
	doc.Find("font, span").Each(func(_ int, selection *goquery.Selection) {
		if CleanText(selection.Text()) == "" {
			selection.Remove()
		}
	})
	body := doc.Find("body")
	if body.Length() > 0 {
		contentHTML, _ = body.Html()
		contentText = body.Text()
	} else {
		contentHTML, _ = doc.Html()
		contentText = doc.Text()
	}
	contentHTML = NormalizeHTML(contentHTML)
	contentText = CleanText(strings.ReplaceAll(contentText, "\n\n", "\n"))
	return contentText, contentHTML, contentText
}

func CleanText(raw string) string {
	if raw == "" {
		return ""
	}
	value := norm.NFKC.String(raw)
	value = strings.ReplaceAll(value, "\u00a0", " ")
	value = strings.ReplaceAll(value, "\u3000", " ")
	value = spaceRe.ReplaceAllString(value, " ")
	value = lineSpaceRe.ReplaceAllString(value, "\n")
	value = manyNewlineRe.ReplaceAllString(value, "\n\n")
	return strings.TrimSpace(value)
}

func NormalizeHTML(raw string) string {
	return strings.TrimSpace(manyNewlineRe.ReplaceAllString(raw, "\n\n"))
}

func ContentHash(title, author, content string) string {
	source := strings.Join([]string{CleanText(title), CleanText(author), CleanText(content)}, "\n")
	sum := sha256.Sum256([]byte(source))
	return hex.EncodeToString(sum[:])
}

func WordCount(raw string) int {
	if raw == "" {
		return 0
	}
	return len([]rune(anySpaceRe.ReplaceAllString(raw, "")))
}

func FirstText(root *goquery.Selection, selectors []string) string {
	for _, selector := range selectors {
		node := root.Find(selector).First()
		if node.Length() == 0 {
			continue
		}
		if text := CleanText(node.Text()); text != "" {
			return text
		}
	}
	return ""
}

func Attr(root *goquery.Selection, selectors []string, name string) string {
	for _, selector := range selectors {
		node := root.Find(selector).First()
		if node.Length() == 0 {
			continue
		}
		if value, ok := node.Attr(name); ok && strings.TrimSpace(value) != "" {
			return strings.TrimSpace(value)
		}
	}
	return ""
}
