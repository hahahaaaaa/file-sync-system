//go:build manual

package sis001

import (
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"file-sync-system/crawler-worker-go/internal/model"
)

func readManual(t *testing.T, name string) string {
	t.Helper()
	path := filepath.Join("..", "..", "..", "..", ".tmp", "真实页面", "sis001", name)
	data, err := os.ReadFile(path)
	if err != nil {
		t.Fatalf("read %s: %v", path, err)
	}
	return string(data)
}

func TestManualListParse(t *testing.T) {
	adapter := New()
	raw := readManual(t, "322-列表-1.html")
	refs, err := adapter.ExtractDetailRefs(raw, "https://sis001.com/forum/forum-322-1.html",
		map[string]any{"scope": map[string]any{"filters": map[string]any{}}})
	if err != nil {
		t.Fatalf("extract: %v", err)
	}
	fmt.Printf("LIST refs=%d\n", len(refs))
	for i, ref := range refs {
		if i >= 4 {
			break
		}
		fmt.Printf("  [%d] tid=%s author=%q updated=%q title=%q\n", i, ref.SourceID, ref.Author, ref.SourceUpdatedText, ref.Title)
	}
	grouped := adapter.GroupDetailRefs(refs, map[string]any{})
	fmt.Printf("LIST after grouping=%d\n", len(grouped))
	for i, ref := range grouped {
		if i >= 4 {
			break
		}
		fmt.Printf("  g[%d] id=%s title=%q chapters=%d\n", i, ref.SourceID, ref.Title, len(ref.ChapterRefs))
	}
	for _, id := range []string{"12574268", "12573216"} {
		for _, ref := range refs {
			if ref.SourceID == id {
				parsed := adapter.ParseSeriesChapterTitle(ref.Title)
				fmt.Printf("  seriesParse %s -> %+v\n", id, parsed)
			}
		}
	}
}

func TestManualThreadParse(t *testing.T) {
	cases := []struct{ file, tid string }{
		{"文章内容.htm", "12573216"},
		{"文章内容-12574268.htm", "12574268"},
	}
	for _, c := range cases {
		adapter := New()
		raw := readManual(t, c.file)
		ref := model.DetailRef{
			SiteCode: SiteCode, SourceID: c.tid,
			SourceURL: "https://sis001.com/forum/thread-" + c.tid + "-1-1.html",
			ForumID:   "322", ForumName: "文学作者区",
		}
		articles, err := adapter.ParseSingleDetailHTML(ref, raw, []string{ref.SourceURL})
		if err != nil {
			t.Fatalf("parse %s: %v", c.tid, err)
		}
		if len(articles) == 0 {
			t.Fatalf("%s: no article", c.tid)
		}
		a := articles[0]
		paras := strings.Split(a.ContentText, "\n\n")
		fmt.Printf("\nTHREAD %s title=%q author=%q chars=%d paragraphs=%d chapters=%d\n",
			c.tid, a.Title, a.Author, len([]rune(a.ContentText)), len(paras), len(a.Chapters))
		fmt.Printf("  first: %q\n", truncRunes(paras[0], 120))
		if len(paras) > 1 {
			fmt.Printf("  second: %q\n", truncRunes(paras[1], 80))
		}
		fmt.Printf("  tail: %q\n", truncRunes(a.ContentText[len(a.ContentText)-min(160, len(a.ContentText)):], 0))
		for _, k := range []string{"是否首发", "AI辅助", "字数：", "版主提醒", "本帖最近评分", "作者的其他主题"} {
			if strings.Contains(a.ContentText, k) {
				fmt.Printf("  NOISE: %q\n", k)
			}
		}
		fmt.Printf("  ArticleTitleFromThreadTitle -> %q\n", adapter.ArticleTitleFromThreadTitle("【《官路风流》色改版】（79 杨柳的小窝）"))
		fmt.Printf("  html paragraphs=%d br=%d bytes=%d\n",
			strings.Count(a.ContentHTML, "<p>"), strings.Count(a.ContentHTML, "<br"), len(a.ContentHTML))
		for i, ch := range a.Chapters {
			fmt.Printf("  chapter[%d] no=%d title=%q sourceId=%s chars=%d\n", i, ch.ChapterNo, ch.Title, ch.SourceID, len([]rune(ch.ContentText)))
		}
	}
}

func TestManualTitleParse(t *testing.T) {
	adapter := New()
	files := []struct{ file, tid string }{
		{"文章内容.htm", "12573216"},
		{"文章内容-12574268.htm", "12574268"},
	}
	for _, f := range files {
		raw := readManual(t, f.file)
		pageTitle, author, _, err := adapter.ExtractDetailPageParts(raw, "")
		if err != nil {
			t.Fatalf("parts: %v", err)
		}
		fmt.Printf("\n[%s] pageTitle=%q author=%q\n", f.tid, pageTitle, author)
		fmt.Printf("  ArticleTitleFromThreadTitle = %q\n", adapter.ArticleTitleFromThreadTitle(pageTitle))
		parsed := adapter.ParseSeriesChapterTitle(pageTitle)
		fmt.Printf("  ParseSeriesChapterTitle      = %+v\n", parsed)
		// 模拟缺失 h1 时回退到 <title>（带站点后缀）的情况
		titleTag := strings.TrimSpace(pageTitle) + " - 文学作者区 -  SiS001! Board  - [第一会所 关闭注册] "
		fmt.Printf("  [title fallback] raw=%q\n", titleTag)
		fmt.Printf("    ArticleTitleFromThreadTitle = %q\n", adapter.ArticleTitleFromThreadTitle(titleTag))
		fmt.Printf("    ParseSeriesChapterTitle     = %+v\n", adapter.ParseSeriesChapterTitle(titleTag))
	}
	fmt.Println("\n-- 列表标题解析 --")
	for _, title := range []string{
		"【绿手套】71 资本魔术",
		"【《官路风流》色改版】（79 杨柳的小窝）",
		"【葬花吟】第二十七章(权力、胁迫、家族沦陷、深绿、深乱、大杂烩!主角最后通吃)",
		"【无间地狱之妻奴】73",
		"【毫末生】第十卷 醉宿层云 第九章 如胶似漆",
		"[原创] 官路风流 第七十九章 杨柳的小窝",
		"绿手套 71 资本魔术",
		"【绿手套】71 资本魔术 - 文学作者区 -  SiS001! Board  - [第一会所 关闭注册] ",
	} {
		parsed := adapter.ParseSeriesChapterTitle(title)
		if parsed == nil {
			fmt.Printf("  %q\n    -> (未识别为系列章节) ArticleTitleFromThreadTitle=%q\n", title, adapter.ArticleTitleFromThreadTitle(title))
			continue
		}
		fmt.Printf("  %q\n    -> 小说名=%q 章号=%d 文章名=%q\n", title, parsed.SeriesTitle, parsed.ChapterNo, parsed.ChapterTitle)
	}
}

func truncRunes(s string, n int) string {
	r := []rune(s)
	if n > 0 && len(r) > n {
		return string(r[:n])
	}
	if n == 0 && len(r) > 200 {
		return string(r[:200])
	}
	return s
}

func min(a, b int) int {
	if a < b {
		return a
	}
	return b
}

func TestManualMultiPageFiltersComments(t *testing.T) {
	adapter := New()
	page1 := readManual(t, "11428469-第1页.html")
	page2 := readManual(t, "11428469-第2页.html")
	ref := model.DetailRef{
		SiteCode: SiteCode, SourceID: "11428469",
		SourceURL: "https://sis001.com/forum/thread-11428469-1-1.html",
		ForumID:   "334", ForumName: "长篇收藏区",
	}
	pages := []detailPage{
		{URL: ref.SourceURL, RawHTML: page1},
		{URL: "https://sis001.com/forum/thread-11428469-2-1.html", RawHTML: page2},
	}
	articles, err := adapter.ParseSingleDetailPages(ref, pages)
	if err != nil {
		t.Fatalf("parse pages: %v", err)
	}
	if len(articles) != 1 {
		t.Fatalf("unexpected articles: %d", len(articles))
	}
	article := articles[0]
	fmt.Printf("MULTIPAGE 字数=%d 段落=%d 章节=%d\n", article.WordCount, strings.Count(article.ContentText, "\n\n")+1, len(article.Chapters))
	for _, comment := range []string{"这结局", "挺有深意", "感谢分享", "楼主辛苦"} {
		if strings.Contains(article.ContentText, comment) {
			t.Fatalf("comment leaked into content: %q", comment)
		}
	}
	head := []rune(article.ContentText)
	if len(head) > 60 {
		head = head[:60]
	}
	tail := []rune(article.ContentText)
	if len(tail) > 60 {
		tail = tail[len(tail)-60:]
	}
	fmt.Printf("  开头=%q\n  结尾=%q\n", string(head), string(tail))
}

func TestManualCommentHeavyThread(t *testing.T) {
	adapter := New()
	page1 := readManual(t, "9655445-第1页.html")
	page110 := readManual(t, "9655445-第110页.html")
	ref := model.DetailRef{
		SiteCode: SiteCode, SourceID: "9655445",
		SourceURL: "https://sis001.com/forum/thread-9655445-1-1.html",
		ForumID:   "334", ForumName: "长篇收藏区",
	}

	single, err := adapter.ParseSingleDetailHTML(ref, page1, []string{ref.SourceURL})
	if err != nil || len(single) == 0 {
		t.Fatalf("parse page1: %v", err)
	}
	fmt.Printf("第1页单独解析: 字数=%d 段落=%d\n", single[0].WordCount, strings.Count(single[0].ContentText, "\n\n")+1)

	merged, err := adapter.ParseSingleDetailPages(ref, []detailPage{
		{URL: ref.SourceURL, RawHTML: page1},
		{URL: "https://sis001.com/forum/thread-9655445-110-1.html", RawHTML: page110},
	})
	if err != nil || len(merged) == 0 {
		t.Fatalf("parse merged pages: %v", err)
	}
	article := merged[0]
	fmt.Printf("第1页+第110页合并: 字数=%d 段落=%d\n", article.WordCount, strings.Count(article.ContentText, "\n\n")+1)
	if article.WordCount != single[0].WordCount {
		t.Fatalf("comment page leaked into content: single=%d merged=%d", single[0].WordCount, article.WordCount)
	}
	for _, comment := range []string{"每一个人的选择造就了现在的局面", "小说里每个人的选择都是最坏的那个"} {
		if strings.Contains(article.ContentText, comment) {
			t.Fatalf("comment leaked: %q", comment)
		}
	}

	authorPage := readManual(t, "9655445-作者页-1.html")
	authorRef := ref
	authorRef.SourceURL = "https://sis001.com/forum/viewthread.php?tid=9655445&authorid=12343552&page=1"
	fromAuthor, err := adapter.ParseSingleDetailHTML(authorRef, authorPage, []string{authorRef.SourceURL})
	if err != nil || len(fromAuthor) == 0 {
		t.Fatalf("parse author page: %v", err)
	}
	fmt.Printf("作者页解析: 字数=%d 段落=%d 开头=%q\n", fromAuthor[0].WordCount,
		strings.Count(fromAuthor[0].ContentText, "\n\n")+1, truncRunes(fromAuthor[0].ContentText, 20))
	if !strings.HasPrefix(fromAuthor[0].ContentText, "第一章") {
		t.Fatalf("unexpected author page start: %q", truncRunes(fromAuthor[0].ContentText, 40))
	}
	next, err := adapter.NextThreadPageURL(authorPage, authorRef.SourceURL, "9655445")
	if err != nil {
		t.Fatalf("next page: %v", err)
	}
	fmt.Printf("作者页下一页: %s\n", next)
	if !strings.Contains(next, "authorid=12343552") {
		t.Fatalf("authorid lost on pagination: %q", next)
	}
}
