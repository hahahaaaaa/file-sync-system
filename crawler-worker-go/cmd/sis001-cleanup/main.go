// Command sis001-cleanup 是 SIS001 存量章节/标题清理工具（计划 §4.3 P1–P3、P4′ 支撑）。
//
// 规则不在这里重写：切章、标题清洗全部复用 internal/adapter/sis001（R1–R15），
// 读写全部走 backend 现成接口（/api/novels、/api/crawler/internal/articles），不直连数据库、不访问站点。
//
// 用法：
//
//	go run ./cmd/sis001-cleanup -mode report                 # 只读预演，报告写 md/，CSV/清单写 .tmp/
//	go run ./cmd/sis001-cleanup -mode apply                  # 备份后写回（章节重切 + 本地标题修复）
//	go run ./cmd/sis001-cleanup -mode apply -ids 13004,13022 # 指定文章
//	go run ./cmd/sis001-cleanup -mode retitle -titles .tmp/sis001标题重抓.json  # P4′ 回填重抓的书名
//	go run ./cmd/sis001-cleanup -mode restore -backup .tmp/存量清理备份/20261023-170000
package main

import (
	"context"
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"os"
	"path/filepath"
	"sort"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"file-sync-system/crawler-worker-go/internal/adapter/sis001"
)

type config struct {
	mode           string
	baseURL        string
	siteCode       string
	reportPath     string
	csvPath        string
	backupDir      string
	titlesPath     string
	ids            string
	limit          int
	concurrency    int
	timeout        time.Duration
	force          bool
	applyAllSeries bool
	appendTarget   string
	dump           int
	dumpFrom       int
}

func (c config) scopeText() string {
	parts := []string{}
	if c.ids != "" {
		parts = append(parts, "ids="+c.ids)
	}
	if c.limit > 0 {
		parts = append(parts, fmt.Sprintf("前 %d 篇", c.limit))
	}
	if len(parts) == 0 {
		parts = append(parts, "全量")
	}
	return strings.Join(parts, "，")
}

func main() {
	cfg := parseConfig()
	if err := run(cfg); err != nil {
		fmt.Fprintf(os.Stderr, "错误：%v\n", err)
		os.Exit(1)
	}
}

func parseConfig() config {
	var cfg config
	flag.StringVar(&cfg.mode, "mode", "report", "执行模式：report|apply|retitle|restore")
	flag.StringVar(&cfg.baseURL, "base", "http://localhost:8080/api", "backend 接口地址")
	flag.StringVar(&cfg.siteCode, "site", "sis001", "站点代码")
	flag.StringVar(&cfg.reportPath, "out", filepath.Join("md", "sis001存量清理报告.md"), "Markdown 报告路径")
	flag.StringVar(&cfg.csvPath, "csv", filepath.Join(".tmp", "sis001存量清理清单.csv"), "CSV 清单路径（默认 .tmp/）")
	flag.StringVar(&cfg.backupDir, "backup", filepath.Join(".tmp", "存量清理备份"), "备份根目录（默认 .tmp/）")
	flag.StringVar(&cfg.titlesPath, "titles", "", "retitle 模式的标题 JSON（tid -> 书名）")
	flag.StringVar(&cfg.ids, "ids", "", "只处理这些文章 id（逗号分隔）")
	flag.IntVar(&cfg.limit, "limit", 0, "最多处理多少篇（0=全部）")
	flag.IntVar(&cfg.concurrency, "concurrency", 6, "并发数")
	flag.DurationVar(&cfg.timeout, "timeout", 90*time.Second, "单请求超时")
	flag.BoolVar(&cfg.force, "force", false, "apply 时连「看起来没问题」的文章也重切")
	flag.BoolVar(&cfg.applyAllSeries, "all", false, "series-apply 时处理全部分组（默认只处理 -ids 指定的）")
	flag.StringVar(&cfg.appendTarget, "target", "", "series-append 时追加到的目标文章 id（series 实体）")
	flag.IntVar(&cfg.dump, "dump", 0, "explain 模式下额外打印正文前 N 段的边界判定")
	flag.IntVar(&cfg.dumpFrom, "dump-from", 0, "explain 模式下从第 N 段开始打印（配合 -dump）")
	flag.Parse()
	if cfg.concurrency < 1 {
		cfg.concurrency = 1
	}
	// 工具通常在 crawler-worker-go 下执行，而文档放仓库根的 md/、产物放 .tmp/
	cfg.reportPath = resolveRepoPath(cfg.reportPath)
	cfg.csvPath = resolveRepoPath(cfg.csvPath)
	cfg.backupDir = resolveRepoPath(cfg.backupDir)
	if cfg.titlesPath != "" {
		cfg.titlesPath = resolveRepoPath(cfg.titlesPath)
	}
	return cfg
}

// resolveRepoPath 把相对路径解析到仓库根（含 md/ 的目录）下，md/ 与 .tmp/ 都以此为基准。
func resolveRepoPath(path string) string {
	if path == "" || filepath.IsAbs(path) {
		return path
	}
	dir, err := os.Getwd()
	if err != nil {
		return path
	}
	for depth := 0; depth < 4; depth++ {
		if info, err := os.Stat(filepath.Join(dir, "md")); err == nil && info.IsDir() {
			return filepath.Join(dir, path)
		}
		parent := filepath.Dir(dir)
		if parent == dir {
			break
		}
		dir = parent
	}
	return path
}

func run(cfg config) error {
	ctx := context.Background()
	client := newAPIClient(cfg.baseURL, cfg.timeout)
	adapter := sis001.New()

	switch cfg.mode {
	case "report":
		return reportMode(ctx, cfg, client, adapter)
	case "apply":
		return applyMode(ctx, cfg, client, adapter, false)
	case "retitle":
		return retitleMode(ctx, cfg, client, adapter)
	case "explain":
		return explainMode(ctx, cfg, client, adapter)
	case "series-report":
		return seriesReportMode(ctx, cfg, client, adapter)
	case "series-append":
		return seriesAppendMode(ctx, cfg, client, adapter)
	case "series-migrate":
		return seriesMigrateMode(ctx, cfg, client, adapter)
	case "series-apply":
		return seriesApplyMode(ctx, cfg, client, adapter)
	case "restore":
		return restoreMode(ctx, cfg, client)
	default:
		return fmt.Errorf("未知模式 %q（可选 report|apply|retitle|restore）", cfg.mode)
	}
}

// loadSummaries 拉取待处理文章清单。
func loadSummaries(ctx context.Context, cfg config, client *apiClient) ([]articleSummary, error) {
	if strings.TrimSpace(cfg.ids) != "" {
		return summariesByIDs(ctx, cfg, client)
	}
	pageSize := 200
	summaries := make([]articleSummary, 0, 1024)
	for page := 0; ; page++ {
		items, total, err := client.listArticles(ctx, cfg.siteCode, page, pageSize)
		if err != nil {
			return nil, err
		}
		summaries = append(summaries, items...)
		if cfg.limit > 0 && len(summaries) >= cfg.limit {
			summaries = summaries[:cfg.limit]
			break
		}
		if len(items) < pageSize || int64(len(summaries)) >= total {
			break
		}
	}
	return summaries, nil
}

func summariesByIDs(ctx context.Context, cfg config, client *apiClient) ([]articleSummary, error) {
	ids := strings.Split(cfg.ids, ",")
	result := make([]articleSummary, 0, len(ids))
	for _, raw := range ids {
		id, err := strconv.ParseInt(strings.TrimSpace(raw), 10, 64)
		if err != nil {
			return nil, fmt.Errorf("非法 id %q", raw)
		}
		detail, err := client.getArticle(ctx, id)
		if err != nil {
			return nil, err
		}
		result = append(result, articleSummary{
			ID: detail.ID, SiteCode: detail.SiteCode, SourceID: detail.SourceID,
			SourceURL: detail.SourceURL, ForumID: detail.ForumID, ForumName: detail.ForumName,
			Title: detail.Title, Author: detail.Author, WordCount: detail.WordCount,
		})
	}
	return result, nil
}

// buildPlans 并发分析每篇文章（只读）。
func buildPlans(ctx context.Context, cfg config, client *apiClient, adapter *sis001.Adapter,
	summaries []articleSummary, keepPayload bool) ([]articlePlan, int) {
	type slot struct {
		plan articlePlan
		ok   bool
	}
	slots := make([]slot, len(summaries))
	var failed int64
	var processed int64
	sem := make(chan struct{}, cfg.concurrency)
	var wg sync.WaitGroup
	for index, summary := range summaries {
		wg.Add(1)
		sem <- struct{}{}
		go func(index int, summary articleSummary) {
			defer wg.Done()
			defer func() { <-sem }()
			plan, err := analyzeOne(ctx, client, adapter, summary, keepPayload)
			done := atomic.AddInt64(&processed, 1)
			if err != nil {
				atomic.AddInt64(&failed, 1)
				fmt.Printf("  [失败] id=%d tid=%s: %v\n", summary.ID, summary.SourceID, err)
				return
			}
			slots[index] = slot{plan: plan, ok: true}
			if done%200 == 0 {
				fmt.Printf("  已分析 %d/%d 篇\n", done, len(summaries))
			}
		}(index, summary)
	}
	wg.Wait()
	plans := make([]articlePlan, 0, len(slots))
	for _, item := range slots {
		if item.ok {
			plans = append(plans, item.plan)
		}
	}
	return plans, int(failed)
}

func analyzeOne(ctx context.Context, client *apiClient, adapter *sis001.Adapter,
	summary articleSummary, keepPayload bool) (articlePlan, error) {
	detail, err := client.getArticle(ctx, summary.ID)
	if err != nil {
		return articlePlan{}, err
	}
	chapters, err := client.getChapters(ctx, summary.ID)
	if err != nil {
		return articlePlan{}, err
	}
	plan := analyzeArticle(adapter, detail, chapters)
	if !keepPayload {
		// 只读预演：正文与章节正文都是内存大户，统计完就丢
		plan.Detail.ContentText = ""
		plan.Chapters = nil
	}
	return plan, nil
}

func reportMode(ctx context.Context, cfg config, client *apiClient, adapter *sis001.Adapter) error {
	started := time.Now()
	summaries, err := loadSummaries(ctx, cfg, client)
	if err != nil {
		return err
	}
	fmt.Printf("预演：共 %d 篇待分析（并发 %d）\n", len(summaries), cfg.concurrency)
	plans, failed := buildPlans(ctx, cfg, client, adapter, summaries, false)
	stats := summarize(plans, failed)
	sort.SliceStable(plans, func(i, j int) bool { return plans[i].ID < plans[j].ID })

	if err := os.MkdirAll(filepath.Dir(cfg.reportPath), 0o755); err != nil {
		return err
	}
	if err := writeCSV(cfg.csvPath, plans); err != nil {
		return err
	}
	if err := writeMarkdown(cfg.reportPath, plans, stats, started, cfg); err != nil {
		return err
	}
	refetchPath, err := writeRefetchList(cfg, plans)
	if err != nil {
		return err
	}
	fmt.Printf("\n完成：扫描 %d 篇｜标题可修 %d｜需重抓 %d｜章节重切 %d｜需写回 %d｜失败 %d\n",
		stats.Total, stats.TitleFix, stats.TitleRefetch, stats.Resplit, stats.NeedWrite, stats.FetchFailed)
	fmt.Printf("报告：%s\n清单：%s\n", cfg.reportPath, cfg.csvPath)
	if stats.TitleRefetch > 0 {
		fmt.Printf("P4′ 重抓清单：%s（交给 .tmp/sis001_title_fetch.mjs）\n", refetchPath)
	}
	return nil
}

// writeRefetchList 输出「需要回站点取 h1」的 tid 列表，可直接喂给 .tmp/sis001_title_fetch.mjs。
func writeRefetchList(cfg config, plans []articlePlan) (string, error) {
	path := filepath.Join(filepath.Dir(cfg.csvPath), "sis001标题重抓清单.txt")
	var builder strings.Builder
	builder.WriteString("# 由 sis001-cleanup -mode report 生成：这些文章的正确书名只在站点 h1 上\n")
	builder.WriteString("# 用法：node .tmp/sis001_title_fetch.mjs .tmp/sis001标题重抓清单.txt .tmp/sis001标题重抓.json\n")
	builder.WriteString("# 然后：go run ./cmd/sis001-cleanup -mode retitle -titles .tmp/sis001标题重抓.json\n")
	count := 0
	for _, plan := range plans {
		if plan.TitleAction != titleActionRefetch {
			continue
		}
		fmt.Fprintf(&builder, "%d,%s\n", plan.ID, plan.SourceID)
		count++
	}
	if count == 0 {
		return "", nil
	}
	if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
		return path, err
	}
	if err := os.WriteFile(path, []byte(builder.String()), 0o644); err != nil {
		return path, err
	}
	return path, nil
}

func applyMode(ctx context.Context, cfg config, client *apiClient, adapter *sis001.Adapter, _ bool) error {
	summaries, err := loadSummaries(ctx, cfg, client)
	if err != nil {
		return err
	}
	fmt.Printf("写回：共 %d 篇待分析（并发 %d）\n", len(summaries), cfg.concurrency)
	plans, _ := buildPlans(ctx, cfg, client, adapter, summaries, true)

	targets := filterPlans(plans, func(plan articlePlan) bool {
		return cfg.force || plan.NeedsWrite()
	})
	if len(targets) == 0 {
		fmt.Println("没有需要写回的文章。")
		return nil
	}
	stamp := time.Now().Format("20060102-150405")
	backupRoot := filepath.Join(cfg.backupDir, stamp)
	if err := os.MkdirAll(backupRoot, 0o755); err != nil {
		return err
	}
	fmt.Printf("需要写回 %d 篇，备份目录 %s\n", len(targets), backupRoot)

	var written, failed int64
	sem := make(chan struct{}, cfg.concurrency)
	var wg sync.WaitGroup
	for _, plan := range targets {
		wg.Add(1)
		sem <- struct{}{}
		go func(plan articlePlan) {
			defer wg.Done()
			defer func() { <-sem }()
			if err := applyOne(ctx, cfg, client, plan, backupRoot); err != nil {
				atomic.AddInt64(&failed, 1)
				fmt.Printf("  [失败] id=%d tid=%s: %v\n", plan.ID, plan.SourceID, err)
				return
			}
			done := atomic.AddInt64(&written, 1)
			if done%50 == 0 {
				fmt.Printf("  已写回 %d/%d 篇\n", done, len(targets))
			}
		}(plan)
	}
	wg.Wait()
	fmt.Printf("\n写回完成：成功 %d 篇，失败 %d 篇。回滚：-mode restore -backup %s\n", written, failed, backupRoot)
	return nil
}

func applyOne(ctx context.Context, cfg config, client *apiClient, plan articlePlan, backupRoot string) error {
	// 1) 先备份原状（含每章正文），失败就不写库
	backup, err := captureBackup(ctx, client, plan)
	if err != nil {
		return fmt.Errorf("备份失败: %w", err)
	}
	if err := writeJSONFile(filepath.Join(backupRoot, fmt.Sprintf("%d.json", plan.ID)), backup); err != nil {
		return fmt.Errorf("写备份文件失败: %w", err)
	}
	// 2) 组装请求（完整字段，避免覆盖丢封面/标签/状态）
	metadata := decodeMetadata(plan.Detail.MetadataJSON)
	metadata["resplitAt"] = time.Now().Format(time.RFC3339)
	metadata["resplitBy"] = "sis001-cleanup"
	delete(metadata, "chaptersSavedIncrementally")
	payload := buildSaveRequest(plan, plan.NeedsResplit(), metadata)
	if !plan.NeedsResplit() {
		// 只改标题：告知后端章节已在库内，避免误删
		metadata["chaptersSavedIncrementally"] = true
		payload.Metadata = metadata
	}
	return client.postJSON(ctx, "/crawler/internal/articles", payload)
}

type backupFile struct {
	ArticleID int64       `json:"articleId"`
	SourceID  string      `json:"sourceId"`
	Title     string      `json:"title"`
	CreatedAt string      `json:"createdAt"`
	Payload   saveRequest `json:"payload"`
}

// captureBackup 记录还原所需的一切：文章全字段 + 现有章节（含正文）。
func captureBackup(ctx context.Context, client *apiClient, plan articlePlan) (backupFile, error) {
	chapters, err := client.getChapters(ctx, plan.ID)
	if err != nil {
		return backupFile{}, err
	}
	restore := saveRequest{
		SiteCode:        plan.Detail.SiteCode,
		SourceID:        plan.Detail.SourceID,
		SourceURL:       plan.Detail.SourceURL,
		ForumID:         plan.Detail.ForumID,
		ForumName:       plan.Detail.ForumName,
		Title:           plan.Detail.Title,
		Author:          plan.Detail.Author,
		Category:        plan.Detail.Category,
		Intro:           plan.Detail.Intro,
		CoverURL:        plan.Detail.CoverURL,
		Status:          plan.Detail.Status,
		WordCount:       plan.Detail.WordCount,
		PornRate:        plan.Detail.PornRate,
		SourceUpdatedAt: plan.Detail.SourceUpdatedAt,
		Metadata:        decodeMetadata(plan.Detail.MetadataJSON),
		Tags:            plan.Detail.Tags,
	}
	if len(chapters) > 0 {
		restore.Chapters = make([]saveChapter, 0, len(chapters))
		for _, summary := range chapters {
			content, err := client.getChapterContent(ctx, plan.ID, summary.ID)
			if err != nil {
				return backupFile{}, err
			}
			restore.Chapters = append(restore.Chapters, saveChapter{
				SourceID:    summary.SourceID,
				ChapterNo:   summary.ChapterNo,
				Title:       summary.Title,
				ContentText: content,
				ContentHash: summary.ContentHash,
				SourceURL:   summary.SourceURL,
			})
		}
	} else {
		restore.ContentText = plan.Detail.ContentText
		restore.ContentMarkdown = plan.Detail.ContentText
	}
	return backupFile{
		ArticleID: plan.ID,
		SourceID:  plan.SourceID,
		Title:     plan.TitleBefore,
		CreatedAt: time.Now().Format(time.RFC3339),
		Payload:   restore,
	}, nil
}

func retitleMode(ctx context.Context, cfg config, client *apiClient, adapter *sis001.Adapter) error {
	if strings.TrimSpace(cfg.titlesPath) == "" {
		return errors.New("retitle 需要 -titles 指定标题 JSON（sis001_title_fetch.mjs 的输出）")
	}
	rawTitles, err := loadRefetchedTitles(cfg.titlesPath)
	if err != nil {
		return err
	}
	// -ids 只是限定范围；retitle 也支持直接跑重抓结果里的全部 tid
	summaries, err := loadSummaries(ctx, cfg, client)
	if err != nil {
		return err
	}
	stamp := time.Now().Format("20060102-150405")
	backupRoot := filepath.Join(cfg.backupDir, stamp)
	if err := os.MkdirAll(backupRoot, 0o755); err != nil {
		return err
	}
	updated, skipped, unchanged := 0, 0, 0
	for _, summary := range summaries {
		rawTitle, ok := rawTitles[summary.SourceID]
		if !ok || strings.TrimSpace(rawTitle) == "" {
			skipped++
			continue
		}
		detail, err := client.getArticle(ctx, summary.ID)
		if err != nil {
			return err
		}
		// 用抓取链路的同一套规则把原始 h1 算成书名：h1 走详情页标题管线。
		title := adapter.ArticleTitleFromThreadTitle(rawTitle)
		weak := strings.TrimSpace(title) == "" || !sis001.HasHan(title) || adapter.IsWeakArticleTitle(title)
		if weak {
			fmt.Printf("  [跳过] id=%d tid=%s 原始标题仍不可用：%q\n", detail.ID, detail.SourceID, rawTitle)
			skipped++
			continue
		}
		if strings.TrimSpace(title) == strings.TrimSpace(detail.Title) {
			unchanged++
			continue
		}
		plan := articlePlan{
			ID: detail.ID, SourceID: detail.SourceID, SourceURL: detail.SourceURL,
			ForumID: detail.ForumID, ForumName: detail.ForumName, Author: detail.Author,
			WordCount: detail.WordCount, TitleBefore: detail.Title, TitleAfter: title,
			TitleAction: titleActionFix, Detail: detail,
		}
		backup, err := captureBackup(ctx, client, plan)
		if err != nil {
			return err
		}
		if err := writeJSONFile(filepath.Join(backupRoot, fmt.Sprintf("%d.json", plan.ID)), backup); err != nil {
			return err
		}
		metadata := decodeMetadata(detail.MetadataJSON)
		metadata["chaptersSavedIncrementally"] = true
		metadata["retitledAt"] = time.Now().Format(time.RFC3339)
		metadata["retitledFrom"] = detail.Title
		metadata["retitledRawTitle"] = rawTitle
		payload := buildSaveRequest(plan, false, metadata)
		if err := client.postJSON(ctx, "/crawler/internal/articles", payload); err != nil {
			return fmt.Errorf("id=%d 写回失败: %w", plan.ID, err)
		}
		updated++
		fmt.Printf("  已改书名 id=%d tid=%s：%s → %s\n", plan.ID, plan.SourceID, detail.Title, plan.TitleAfter)
	}
	fmt.Printf("retitle 完成：更新 %d 篇，无需修改 %d 篇，跳过 %d 篇。备份：%s\n",
		updated, unchanged, skipped, backupRoot)
	return nil
}

// loadRefetchedTitles 读取重抓结果：支持
// {"tid": {"rawTitle": "..."}}（sis001_title_fetch.mjs 输出）与 {"tid": "书名"} 两种写法。
func loadRefetchedTitles(path string) (map[string]string, error) {
	raw, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}
	var parsed map[string]json.RawMessage
	if err := json.Unmarshal(raw, &parsed); err != nil {
		return nil, fmt.Errorf("解析 %s 失败: %w", path, err)
	}
	titles := make(map[string]string, len(parsed))
	for tid, value := range parsed {
		var text string
		if err := json.Unmarshal(value, &text); err == nil {
			titles[tid] = text
			continue
		}
		var record struct {
			RawTitle string `json:"rawTitle"`
			Title    string `json:"title"`
		}
		if err := json.Unmarshal(value, &record); err != nil {
			continue
		}
		if record.RawTitle != "" {
			titles[tid] = record.RawTitle
		} else if record.Title != "" {
			titles[tid] = record.Title
		}
	}
	return titles, nil
}

// explainMode 逐篇打印「旧章节 vs 重切结果」，用于人工抽查（只读）。
func explainMode(ctx context.Context, cfg config, client *apiClient, adapter *sis001.Adapter) error {
	summaries, err := loadSummaries(ctx, cfg, client)
	if err != nil {
		return err
	}
	if len(summaries) > 60 {
		summaries = summaries[:60]
	}
	for _, summary := range summaries {
		detail, err := client.getArticle(ctx, summary.ID)
		if err != nil {
			return err
		}
		chapters, err := client.getChapters(ctx, summary.ID)
		if err != nil {
			return err
		}
		plan := analyzeArticle(adapter, detail, chapters)
		fmt.Printf("\n===== id=%d tid=%s 《%s》 作者=%s 字数=%d 正文长度=%d\n",
			plan.ID, plan.SourceID, plan.TitleAfter, plan.Author, plan.WordCount, len([]rune(detail.ContentText)))
		fmt.Printf("  标题：%s -> %s（%s）\n", plan.TitleBefore, plan.TitleAfter, plan.TitleAction)
		fmt.Printf("  旧章节 %d 章：%s\n", plan.OldChapters, strings.Join(limitStrings(plan.OldTitles, 6), " | "))
		fmt.Printf("  新章节 %d 章：%s\n", plan.NewChapters, strings.Join(limitStrings(plan.NewTitles, 6), " | "))
		if len(plan.ChapterReasons) > 0 {
			fmt.Printf("  原因：%s（坏标题 %d，重复 %d）\n",
				strings.Join(plan.ChapterReasons, "；"), plan.BadOldTitles, plan.DuplicateOld)
		}
		for index, chapter := range plan.Chapters {
			if index >= 3 {
				break
			}
			fmt.Printf("    ch%d %q 正文 %d 字\n", chapter.ChapterNo, chapter.Title, len([]rune(chapter.ContentText)))
		}
		if cfg.dump > 0 {
			paragraphs := strings.Split(detail.ContentText, "\n\n")
			// 可选：只看某个段落下标附近（-dump-from 4500）
			from := cfg.dumpFrom
			if from < 0 || from > len(paragraphs) {
				from = 0
			}
			to := from + cfg.dump
			if cfg.dumpFrom > 0 && to > len(paragraphs) {
				to = len(paragraphs)
			}
			preciseCount, looseCount := 0, 0
			for _, paragraph := range paragraphs {
				text := strings.TrimSpace(paragraph)
				if adapter.IsPreciseChapterBoundary(text) {
					preciseCount++
				}
				if adapter.IsChapterBoundary(text) {
					looseCount++
				}
			}
			fmt.Printf("  段落 %d，明确边界 %d，宽松边界 %d\n", len(paragraphs), preciseCount, looseCount)
			for index := from; index < to; index++ {
				text := strings.TrimSpace(paragraphs[index])
				precise := adapter.IsPreciseChapterBoundary(text)
				loose := adapter.IsChapterBoundary(text)
				mark := "body "
				if precise {
					mark = "PRECS"
				} else if loose {
					mark = "LOOSE"
				}
				fmt.Printf("      [%03d] %s %q\n", index, mark, truncateText(text, 60))
			}
		}
	}
	return nil
}

func limitStrings(values []string, limit int) []string {
	if len(values) <= limit {
		return values
	}
	return values[:limit]
}

func restoreMode(ctx context.Context, cfg config, client *apiClient) error {
	dir := cfg.backupDir
	if strings.TrimSpace(cfg.titlesPath) != "" {
		dir = cfg.titlesPath
	}
	entries, err := os.ReadDir(dir)
	if err != nil {
		return err
	}
	restored, failed := 0, 0
	for _, entry := range entries {
		if entry.IsDir() || !strings.HasSuffix(entry.Name(), ".json") {
			continue
		}
		raw, err := os.ReadFile(filepath.Join(dir, entry.Name()))
		if err != nil {
			return err
		}
		var backup backupFile
		if err := json.Unmarshal(raw, &backup); err != nil {
			fmt.Printf("  [跳过] %s: %v\n", entry.Name(), err)
			continue
		}
		if err := client.postJSON(ctx, "/crawler/internal/articles", backup.Payload); err != nil {
			failed++
			fmt.Printf("  [失败] %s: %v\n", entry.Name(), err)
			continue
		}
		restored++
	}
	fmt.Printf("回滚完成：还原 %d 篇，失败 %d 篇（目录 %s）\n", restored, failed, dir)
	return nil
}

func decodeMetadata(raw string) map[string]any {
	result := map[string]any{}
	if strings.TrimSpace(raw) == "" {
		return result
	}
	if err := json.Unmarshal([]byte(raw), &result); err != nil {
		return map[string]any{"metadataJsonRaw": raw}
	}
	return result
}

func writeJSONFile(path string, value any) error {
	if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
		return err
	}
	body, err := json.MarshalIndent(value, "", "  ")
	if err != nil {
		return err
	}
	return os.WriteFile(path, body, 0o644)
}
