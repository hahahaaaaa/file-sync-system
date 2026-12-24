package main

import (
	"context"
	"encoding/json"
	"flag"
	"fmt"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"strings"

	"file-sync-system/crawler-worker-go/internal/adapter/sis001"
	"file-sync-system/crawler-worker-go/internal/model"
)

// 用 sis001 适配器把留档的帖子 HTML 转成可阅读/可导入的 txt。
// 支持单篇（-html）和批量离线复算（-manifest + -outdir）。
func main() {
	htmlPath := flag.String("html", "", "单篇：帖子 HTML 文件")
	tid := flag.String("tid", "", "单篇：帖子 tid")
	sourceURL := flag.String("url", "", "单篇：帖子地址")
	outPath := flag.String("out", "", "单篇：输出 txt 路径")
	manifestPath := flag.String("manifest", "", "批量：清单 JSON（[{tid,url,fid,forum,pages:[...]}]）")
	outDir := flag.String("outdir", "", "批量：输出目录")
	rulesURL := flag.String("rules", "", "后端目录规则接口，例如 http://host/api/crawler/rules/toc；不填则只用适配器内置规则")
	forumID := flag.String("fid", "334", "版块 id（清单未指定时使用）")
	forumName := flag.String("forum", "长篇收藏区", "版块名称（清单未指定时使用）")
	flag.Parse()

	adapter := sis001.New()
	if *rulesURL != "" {
		if err := loadTocRules(adapter, *rulesURL); err != nil {
			fail("加载目录规则失败: %v", err)
		}
		fmt.Println("已加载后端目录规则:", *rulesURL)
	}

	if *manifestPath != "" {
		if *outDir == "" {
			fail("批量模式需要 -outdir")
		}
		batch(adapter, *manifestPath, *outDir, *forumID, *forumName)
		return
	}

	if *htmlPath == "" || *outPath == "" {
		fail("单篇模式需要 -html 和 -out；批量模式需要 -manifest 和 -outdir")
	}
	ref := model.DetailRef{
		SiteCode:  sis001.SiteCode,
		SourceID:  *tid,
		SourceURL: *sourceURL,
		ForumID:   *forumID,
		ForumName: *forumName,
	}
	data, err := os.ReadFile(*htmlPath)
	if err != nil {
		fail("读取 HTML 失败: %v", err)
	}
	articles, err := adapter.ParseThreadPages(ref, []sis001.ThreadPage{{URL: ref.SourceURL, RawHTML: string(data)}})
	if err != nil {
		fail("解析失败: %v", err)
	}
	if len(articles) == 0 {
		fail("没有解析出正文")
	}
	if err := os.WriteFile(*outPath, []byte(renderArticle(articles[0])), 0o644); err != nil {
		fail("写入失败: %v", err)
	}
	fmt.Printf("输出: %s\n书名: %s\n作者: %s\n字数: %d\n章节: %d\n",
		*outPath, articles[0].Title, articles[0].Author, articles[0].WordCount, len(articles[0].Chapters))
}

type manifestEntry struct {
	TID   string   `json:"tid"`
	URL   string   `json:"url"`
	FID   string   `json:"fid"`
	Forum string   `json:"forum"`
	Title string   `json:"title"`
	Pages []string `json:"pages"`
}

func batch(adapter *sis001.Adapter, manifestPath, outDir, defaultFID, defaultForum string) {
	raw, err := os.ReadFile(manifestPath)
	if err != nil {
		fail("读取清单失败: %v", err)
	}
	var entries []manifestEntry
	if err := json.Unmarshal(raw, &entries); err != nil {
		fail("解析清单失败: %v", err)
	}
	if err := os.MkdirAll(outDir, 0o755); err != nil {
		fail("创建输出目录失败: %v", err)
	}
	fmt.Printf("批量复算: %d 篇\n\n", len(entries))
	okCount, failCount, chapterTotal := 0, 0, 0
	for _, entry := range entries {
		ref := model.DetailRef{
			SiteCode:  sis001.SiteCode,
			SourceID:  entry.TID,
			SourceURL: entry.URL,
			ForumID:   firstNonEmpty(entry.FID, defaultFID),
			ForumName: firstNonEmpty(entry.Forum, defaultForum),
		}
		pages := make([]sis001.ThreadPage, 0, len(entry.Pages))
		missing := ""
		for _, pagePath := range entry.Pages {
			data, readErr := os.ReadFile(pagePath)
			if readErr != nil {
				missing = fmt.Sprintf("%s: %v", pagePath, readErr)
				break
			}
			pages = append(pages, sis001.ThreadPage{URL: entry.URL, RawHTML: string(data)})
		}
		if missing != "" {
			fmt.Printf("  [失败] tid=%s 读取页面失败: %s\n", entry.TID, missing)
			failCount++
			continue
		}
		articles, parseErr := adapter.ParseThreadPages(ref, pages)
		if parseErr != nil || len(articles) == 0 {
			fmt.Printf("  [失败] tid=%s 解析失败: %v\n", entry.TID, parseErr)
			failCount++
			continue
		}
		article := articles[0]
		name := sanitizeFileName(firstNonEmpty(article.Title, entry.Title, "未命名")) + ".txt"
		if writeErr := os.WriteFile(filepath.Join(outDir, name), []byte(renderArticle(article)), 0o644); writeErr != nil {
			fmt.Printf("  [失败] tid=%s 写入失败: %v\n", entry.TID, writeErr)
			failCount++
			continue
		}
		okCount++
		chapterTotal += len(article.Chapters)
		fmt.Printf("  [成功] %-26s 章节=%-3d 字数=%-7d 页数=%d -> %s\n",
			truncate(article.Title, 26), len(article.Chapters), article.WordCount, len(pages), name)
	}
	fmt.Printf("\n完成: 成功 %d 篇，失败 %d 篇，章节合计 %d，输出目录 %s\n", okCount, failCount, chapterTotal, outDir)
}

func renderArticle(article model.Article) string {
	var builder strings.Builder
	builder.WriteString(article.Title + "\r\n")
	builder.WriteString("作者：" + article.Author + "\r\n")
	builder.WriteString("来源：" + article.SourceURL + "\r\n\r\n")
	if len(article.Chapters) > 0 {
		for _, chapter := range article.Chapters {
			heading := chapterHeading(chapter.ChapterNo, chapter.Title)
			if heading == "" {
				heading = fmt.Sprintf("第%d章", chapter.ChapterNo)
			}
			builder.WriteString(heading + "\r\n\r\n")
			writeChapterBody(&builder, chapter.ContentText, heading)
		}
		return builder.String()
	}
	writeBody(&builder, article.ContentText)
	return builder.String()
}

// writeChapterBody 跳过章节正文开头重复的章节行，以及它前面的前言/推荐语。
func writeChapterBody(builder *strings.Builder, text, heading string) {
	paragraphs := strings.Split(text, "\n\n")
	start := 0
	want := strings.ReplaceAll(strings.TrimSpace(heading), " ", "")
	for i, paragraph := range paragraphs {
		value := strings.ReplaceAll(strings.TrimSpace(paragraph), " ", "")
		if value != "" && value == want {
			start = i + 1
			break
		}
	}
	writeBody(builder, strings.Join(paragraphs[start:], "\n\n"))
}

func writeBody(builder *strings.Builder, text string) {
	for _, paragraph := range strings.Split(text, "\n\n") {
		value := strings.TrimSpace(paragraph)
		if value == "" {
			continue
		}
		builder.WriteString(value + "\r\n\r\n")
	}
}

var (
	leadingChapterNoRe      = regexp.MustCompile(`^\s*[0-9０-９]+\s*`)
	illegalFileNameRe       = regexp.MustCompile(`[\\/:*?"<>|\x00-\x1f]+`)
	chapterMarkerAnywhereRe = regexp.MustCompile(`第[\p{Han}0-9]{1,6}[章节回卷集部篇]`)
)

// chapterHeading 统一成 “第71章 资本魔术” 这种可被 txt 导入识别的章节行。
func chapterHeading(chapterNo int, chapterTitle string) string {
	title := strings.TrimSpace(chapterTitle)
	if title == "" {
		return ""
	}
	if strings.ContainsAny(title, "章节回卷集部篇") && chapterMarkerAnywhereRe.MatchString(title) {
		return title
	}
	rest := strings.TrimSpace(leadingChapterNoRe.ReplaceAllString(title, ""))
	if chapterNo <= 0 {
		return title
	}
	if rest == "" {
		return fmt.Sprintf("第%d章", chapterNo)
	}
	return fmt.Sprintf("第%d章 %s", chapterNo, rest)
}

func sanitizeFileName(name string) string {
	value := illegalFileNameRe.ReplaceAllString(strings.TrimSpace(name), "_")
	value = strings.Trim(value, " .")
	if value == "" {
		return "未命名"
	}
	if len([]rune(value)) > 80 {
		value = string([]rune(value)[:80])
	}
	return value
}

func truncate(text string, limit int) string {
	runes := []rune(text)
	if len(runes) > limit {
		return string(runes[:limit])
	}
	return text
}

// loadTocRules 从后端拉取目录规则并注入适配器，与 worker 运行时的行为保持一致。
func loadTocRules(adapter *sis001.Adapter, endpoint string) error {
	response, err := http.Get(endpoint)
	if err != nil {
		return err
	}
	defer response.Body.Close()
	var payload struct {
		Data []map[string]any `json:"data"`
	}
	if err := json.NewDecoder(response.Body).Decode(&payload); err != nil {
		return err
	}
	request := map[string]any{
		"_rule_loader": func(_ context.Context, ruleType string) ([]map[string]any, error) {
			if ruleType == "toc" {
				return payload.Data, nil
			}
			return nil, nil
		},
	}
	return adapter.RefreshRules(context.Background(), request)
}

func firstNonEmpty(values ...string) string {
	for _, value := range values {
		if strings.TrimSpace(value) != "" {
			return value
		}
	}
	return ""
}

func fail(format string, args ...any) {
	fmt.Fprintf(os.Stderr, format+"\n", args...)
	os.Exit(1)
}
