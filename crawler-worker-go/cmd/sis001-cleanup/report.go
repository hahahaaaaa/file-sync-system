package main

import (
	"fmt"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"time"
)

// 报告输出：Markdown 汇总写仓库根 md/，全量 CSV 清单写仓库根 .tmp/。

type reportStats struct {
	Total        int
	TitleFix     int
	TitleRefetch int
	Resplit      int
	NeedWrite    int
	ChapterDelta int
	FetchFailed  int
}

func summarize(plans []articlePlan, failed int) reportStats {
	stats := reportStats{Total: len(plans), FetchFailed: failed}
	for _, plan := range plans {
		switch plan.TitleAction {
		case titleActionFix:
			stats.TitleFix++
		case titleActionRefetch:
			stats.TitleRefetch++
		}
		if plan.NeedsResplit() {
			stats.Resplit++
			stats.ChapterDelta += plan.NewChapters - plan.OldChapters
		}
		if plan.NeedsWrite() {
			stats.NeedWrite++
		}
	}
	return stats
}

func writeCSV(path string, plans []articlePlan) error {
	if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
		return err
	}
	var builder strings.Builder
	builder.WriteString("id,sourceId,title_before,title_after,title_action,author,word_count,chapters_before,chapters_after,bad_titles_before,duplicate_chapters,reasons\n")
	for _, plan := range plans {
		fmt.Fprintf(&builder, "%d,%s,%s,%s,%s,%s,%d,%d,%d,%d,%d,%s\n",
			plan.ID,
			csvCell(plan.SourceID),
			csvCell(plan.TitleBefore),
			csvCell(plan.TitleAfter),
			plan.TitleAction,
			csvCell(plan.Author),
			plan.WordCount,
			plan.OldChapters,
			plan.NewChapters,
			plan.BadOldTitles,
			plan.DuplicateOld,
			csvCell(strings.Join(plan.ChapterReasons, "；")),
		)
	}
	return os.WriteFile(path, []byte(builder.String()), 0o644)
}

func csvCell(value string) string {
	if strings.ContainsAny(value, ",\"\n") {
		return `"` + strings.ReplaceAll(value, `"`, `""`) + `"`
	}
	return value
}

func writeMarkdown(path string, plans []articlePlan, stats reportStats, started time.Time, cfg config) error {
	var builder strings.Builder
	fmt.Fprintf(&builder, "# SIS001 存量清理报告\n\n")
	fmt.Fprintf(&builder, "- 生成时间：%s\n", time.Now().Format("2006-01-02 15:04:05"))
	fmt.Fprintf(&builder, "- 接口：`%s`（siteCode=`%s`）\n", cfg.baseURL, cfg.siteCode)
	fmt.Fprintf(&builder, "- 范围：%s\n", cfg.scopeText())
	fmt.Fprintf(&builder, "- 耗时：%s\n", time.Since(started).Round(time.Second))
	fmt.Fprintf(&builder, "- 规则：`internal/adapter/sis001` R1–R15（与本报告同一次构建）\n\n")

	fmt.Fprintf(&builder, "## 1. 汇总\n\n")
	builder.WriteString("| 指标 | 数量 |\n|------|------|\n")
	fmt.Fprintf(&builder, "| 扫描文章 | %d |\n", stats.Total)
	fmt.Fprintf(&builder, "| 标题可本地修复 | %d |\n", stats.TitleFix)
	fmt.Fprintf(&builder, "| 标题需回站点重抓（P4′） | %d |\n", stats.TitleRefetch)
	fmt.Fprintf(&builder, "| 章节需重切 | %d |\n", stats.Resplit)
	fmt.Fprintf(&builder, "| 需要写回 | %d |\n", stats.NeedWrite)
	fmt.Fprintf(&builder, "| 章节数变化合计 | %+d |\n", stats.ChapterDelta)
	fmt.Fprintf(&builder, "| 拉取失败 | %d |\n\n", stats.FetchFailed)

	titleFixes := filterPlans(plans, func(plan articlePlan) bool { return plan.TitleAction == titleActionFix })
	fmt.Fprintf(&builder, "## 2. 标题可本地修复（%d 篇）\n\n", len(titleFixes))
	builder.WriteString("| id | tid | 修复前 | 修复后 |\n|----|-----|--------|--------|\n")
	for _, plan := range limitPlans(titleFixes, 60) {
		fmt.Fprintf(&builder, "| %d | %s | %s | %s |\n", plan.ID, plan.SourceID,
			mdCell(plan.TitleBefore), mdCell(plan.TitleAfter))
	}
	if len(titleFixes) > 60 {
		fmt.Fprintf(&builder, "\n> 其余 %d 篇见 CSV。\n", len(titleFixes)-60)
	}

	refetch := filterPlans(plans, func(plan articlePlan) bool { return plan.TitleAction == titleActionRefetch })
	fmt.Fprintf(&builder, "\n## 3. 标题需回站点重抓（%d 篇，P4′）\n\n", len(refetch))
	builder.WriteString("| id | tid | 作者 | 当前书名 |\n|----|-----|------|----------|\n")
	for _, plan := range limitPlans(refetch, 80) {
		fmt.Fprintf(&builder, "| %d | %s | %s | %s |\n", plan.ID, plan.SourceID,
			mdCell(plan.Author), mdCell(plan.TitleBefore))
	}
	if len(refetch) > 80 {
		fmt.Fprintf(&builder, "\n> 其余 %d 篇见 CSV。\n", len(refetch)-80)
	}

	resplits := filterPlans(plans, func(plan articlePlan) bool { return plan.NeedsResplit() })
	sort.SliceStable(resplits, func(i, j int) bool {
		return resplits[i].OldChapters-resplits[i].NewChapters >
			resplits[j].OldChapters-resplits[j].NewChapters
	})
	fmt.Fprintf(&builder, "\n## 4. 章节需重切（%d 篇）\n\n", len(resplits))
	builder.WriteString("| id | tid | 书名 | 章数 前→后 | 坏标题 | 重复 | 原因 |\n|----|-----|------|-----------|--------|------|------|\n")
	for _, plan := range limitPlans(resplits, 120) {
		fmt.Fprintf(&builder, "| %d | %s | %s | %d→%d | %d | %d | %s |\n",
			plan.ID, plan.SourceID, mdCell(plan.TitleAfter),
			plan.OldChapters, plan.NewChapters, plan.BadOldTitles, plan.DuplicateOld,
			mdCell(strings.Join(plan.ChapterReasons, "；")))
	}
	if len(resplits) > 120 {
		fmt.Fprintf(&builder, "\n> 其余 %d 篇见 CSV。\n", len(resplits)-120)
	}

	fmt.Fprintf(&builder, "\n## 5. 写回说明\n\n")
	builder.WriteString("```powershell\n")
	builder.WriteString("# 预演（本报告，不写库）\n")
	fmt.Fprintf(&builder, "go run ./cmd/sis001-cleanup -mode report\n\n")
	builder.WriteString("# 备份 + 写回（每篇先落 .tmp/存量清理备份/<时间戳>/<id>.json）\n")
	fmt.Fprintf(&builder, "go run ./cmd/sis001-cleanup -mode apply\n\n")
	builder.WriteString("# 回滚（按备份目录逐篇还原）\n")
	fmt.Fprintf(&builder, "go run ./cmd/sis001-cleanup -mode restore -backup %s\n", filepath.Join(".tmp", "存量清理备份", "<时间戳>"))
	builder.WriteString("```\n\n")
	builder.WriteString("**注意**：写回走 `POST /api/crawler/internal/articles`，章节为「先删后插」，章节 ID 会变化，阅读进度会停留在原章节 ID 上（计划 §4.3 P3 迁移进度时一并处理）。\n")
	return os.WriteFile(path, []byte(builder.String()), 0o644)
}

func filterPlans(plans []articlePlan, keep func(articlePlan) bool) []articlePlan {
	result := make([]articlePlan, 0, len(plans))
	for _, plan := range plans {
		if keep(plan) {
			result = append(result, plan)
		}
	}
	return result
}

func limitPlans(plans []articlePlan, limit int) []articlePlan {
	if len(plans) <= limit {
		return plans
	}
	return plans[:limit]
}

func mdCell(value string) string {
	value = strings.TrimSpace(value)
	value = strings.ReplaceAll(value, "|", `\|`)
	if value == "" {
		return "—"
	}
	return value
}
