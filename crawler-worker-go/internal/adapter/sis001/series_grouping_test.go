package sis001

import (
	"regexp"
	"testing"

	"file-sync-system/crawler-worker-go/internal/model"
)

// 抓取阶段就要把「同书名同作者、但标题没有章号」的多帖并成一篇，
// 否则每抓一次就多出几篇同书（丝袜熟母的七夜游戏 之前就是这样变成 19 篇的）。
func TestGroupDetailRefsGroupsSameTitleThreads(t *testing.T) {
	adapter := New()
	refs := []model.DetailRef{
		{SiteCode: SiteCode, SourceID: "12404045", SourceURL: "https://sis001.com/forum/thread-12404045-1-1.html", Title: "【丝袜熟母的七夜游戏】：第七夜-04", Author: "沉默之丘", ForumID: "383", ForumName: "色城原创馆"},
		{SiteCode: SiteCode, SourceID: "12402192", SourceURL: "https://sis001.com/forum/thread-12402192-1-1.html", Title: "丝袜熟母的七夜游戏", Author: "沉默之丘", ForumID: "383", ForumName: "色城原创馆"},
		{SiteCode: SiteCode, SourceID: "12387322", SourceURL: "https://sis001.com/forum/thread-12387322-1-1.html", Title: "丝袜熟母的七夜游戏", Author: "沉默之丘", ForumID: "383", ForumName: "色城原创馆"},
		// 另一个作者写同名帖 → 不合并
		{SiteCode: SiteCode, SourceID: "12340000", SourceURL: "https://sis001.com/forum/thread-12340000-1-1.html", Title: "丝袜熟母的七夜游戏", Author: "别人", ForumID: "383", ForumName: "色城原创馆"},
	}

	grouped := adapter.GroupDetailRefs(refs, nil)
	if len(grouped) != 2 {
		t.Fatalf("应得到 1 个合并系列 + 1 个独立帖，实际 %d 个：%#v", len(grouped), grouped)
	}
	var series *model.DetailRef
	for index := range grouped {
		if len(grouped[index].ChapterRefs) > 0 {
			series = &grouped[index]
		}
	}
	if series == nil {
		t.Fatalf("没有生成系列引用：%#v", grouped)
	}
	if series.Title != "丝袜熟母的七夜游戏" || series.SeriesTitle != "丝袜熟母的七夜游戏" {
		t.Errorf("系列书名不对：%#v", series)
	}
	if len(series.ChapterRefs) != 3 {
		t.Fatalf("应并成 3 章，实际 %d：%#v", len(series.ChapterRefs), series.ChapterRefs)
	}
	// 章号按 tid 升序（发帖时间）
	wantOrder := []string{"12387322", "12402192", "12404045"}
	for index, chapter := range series.ChapterRefs {
		if chapter.SourceID != wantOrder[index] {
			t.Errorf("第 %d 章 tid = %s，期望 %s", index+1, chapter.SourceID, wantOrder[index])
		}
		if chapter.ChapterNo != index+1 {
			t.Errorf("第 %d 章章号 = %d", index+1, chapter.ChapterNo)
		}
		if chapter.ChapterTitle == "" || chapter.ChapterTitle == "丝袜熟母的七夜游戏" {
			t.Errorf("章名不能是书名或空：%q", chapter.ChapterTitle)
		}
	}
}

// 少于两帖时不合并，保持原有行为。
func TestGroupDetailRefsKeepsSingleThread(t *testing.T) {
	adapter := New()
	refs := []model.DetailRef{
		{SiteCode: SiteCode, SourceID: "100", SourceURL: "u1", Title: "某书", Author: "作者A"},
		{SiteCode: SiteCode, SourceID: "101", SourceURL: "u2", Title: "另一本", Author: "作者A"},
	}
	if grouped := adapter.GroupDetailRefs(refs, nil); len(grouped) != 2 {
		t.Fatalf("不同书名不应合并，实际 %d：%#v", len(grouped), grouped)
	}
}

// 合并后的文章要保留各帖子自己的章节结构（帖子内部已切出多章时不能压成一章）。
func TestBuildGroupedArticleKeepsInnerChapters(t *testing.T) {
	adapter := New()
	ref := model.DetailRef{
		SiteCode: SiteCode, SourceID: "series-某书", SourceURL: "https://sis001.com/forum/thread-1-1-1.html",
		Title: "某书", SeriesTitle: "某书", SeriesKey: "某书", GroupedByTitle: true, Author: "作者A", ForumID: "383", ForumName: "色城原创馆",
		ChapterRefs: []model.DetailRef{
			{SiteCode: SiteCode, SourceID: "2", SourceURL: "u2", ChapterNo: 1, ChapterTitle: "第1章"},
			{SiteCode: SiteCode, SourceID: "3", SourceURL: "u3", ChapterNo: 2, ChapterTitle: "第2章"},
		},
	}
	sources := []groupedChapterSource{
		{
			Ref: ref.ChapterRefs[0],
			Article: model.Article{
				Title:       "某书",
				ContentText: "第一帖正文一\n\n第一帖正文二",
				Chapters: []model.Chapter{
					{ChapterNo: 1, Title: "楔子", ContentText: "第一帖正文一"},
					{ChapterNo: 2, Title: "老黄牛学生", ContentText: "第一帖正文二"},
				},
			},
		},
		{
			Ref: ref.ChapterRefs[1],
			Article: model.Article{
				Title:       "某书",
				ContentText: "第二帖正文",
			},
		},
	}
	article := adapter.BuildGroupedArticle(ref, sources)
	if article.Title != "某书" {
		t.Fatalf("书名 = %q", article.Title)
	}
	if len(article.Chapters) != 3 {
		t.Fatalf("应保留帖子内部分章：期望 3 章，实际 %d：%#v", len(article.Chapters), article.Chapters)
	}
	wantTitles := []string{"楔子", "老黄牛学生", "第2章"}
	for index, want := range wantTitles {
		if article.Chapters[index].Title != want {
			t.Errorf("第 %d 章标题 = %q，期望 %q", index+1, article.Chapters[index].Title, want)
		}
		if article.Chapters[index].ChapterNo != index+1 {
			t.Errorf("第 %d 章章号 = %d", index+1, article.Chapters[index].ChapterNo)
		}
	}
}

// `【书名】【更新至第N章】作者：X` 里的「更新至」是更新状态，不是系列名。
// 旧逻辑把它当成书名，几十本互不相关的书被并进 series-更新至，
// 正文拼成 20MB 的伪系列后整篇保存失败，整个采集任务也跟着挂掉。
func TestGroupDetailRefsIgnoresUpdateStatusAsSeriesTitle(t *testing.T) {
	adapter := New()
	if parsed := adapter.ParseSeriesChapterTitle("更新至第102章 某书"); parsed != nil {
		t.Fatalf("「更新至」不能作为系列名：%#v", parsed)
	}

	refs := []model.DetailRef{
		{SiteCode: SiteCode, SourceID: "1", SourceURL: "u1", Title: "【甲书】【更新至第12章】作者：作者A", Author: "作者A"},
		{SiteCode: SiteCode, SourceID: "2", SourceURL: "u2", Title: "【乙书】【更新至第3章】作者：作者B", Author: "作者B"},
	}
	grouped := adapter.GroupDetailRefs(refs, nil)
	for _, ref := range grouped {
		if ref.SeriesKey == "更新至" || ref.SourceID == "series-更新至" {
			t.Fatalf("不应生成 series-更新至：%#v", ref)
		}
	}

	// 同一本书的多个更新帖仍然要并成系列，书名取真正的书名。
	sameBook := []model.DetailRef{
		{SiteCode: SiteCode, SourceID: "11", SourceURL: "u11", Title: "【甲书】【更新至第12章】作者：作者A", Author: "作者A"},
		{SiteCode: SiteCode, SourceID: "12", SourceURL: "u12", Title: "【甲书】【更新至第13章】作者：作者A", Author: "作者A"},
	}
	grouped = adapter.GroupDetailRefs(sameBook, nil)
	if len(grouped) != 1 || len(grouped[0].ChapterRefs) != 2 {
		t.Fatalf("同一本书应并成 2 章：%#v", grouped)
	}
	if grouped[0].SeriesKey != "甲书" {
		t.Fatalf("系列名 = %q，期望 甲书", grouped[0].SeriesKey)
	}
}

// 生产环境的规则文件是持久化的，部署新 worker 后可能仍是旧正则；
// 代码里的纯状态词兜底要保证「更新至」不会再被当成书名。
func TestParseSeriesChapterTitleIgnoresUpdateStatusWithLegacyRule(t *testing.T) {
	setActivePatterns(map[string]*regexp.Regexp{
		keyTitleSeriesNoise: regexp.MustCompile(`^(?:更新至[0-9]+章|全|作者[:：]?.*)$`),
	})
	t.Cleanup(func() { setActivePatterns(nil) })

	adapter := New()
	parsed := adapter.ParseSeriesChapterTitle("【甲书】【更新至第12章】作者：作者A")
	if parsed == nil {
		t.Fatal("应解析出章节")
	}
	if parsed.SeriesTitle != "甲书" {
		t.Fatalf("系列名 = %q，期望 甲书", parsed.SeriesTitle)
	}
	if parsed.ChapterNo != 12 {
		t.Fatalf("章号 = %d，期望 12", parsed.ChapterNo)
	}
}

// 旧 checkpoint 里已经存下来的伪系列（series-更新至）要能自动展开重归，
// 否则续跑时即使修好了归并规则，旧的 79 章合并结果仍会原样保留。
func TestGroupDetailRefsExpandsPoisonedCheckpointGroup(t *testing.T) {
	adapter := New()
	poisoned := model.DetailRef{
		SiteCode: SiteCode, SourceID: "series-更新至", SourceURL: "u1#series-更新至",
		Title: "更新至", SeriesTitle: "更新至", SeriesKey: "更新至",
		ChapterRefs: []model.DetailRef{
			{SiteCode: SiteCode, SourceID: "1", SourceURL: "u1", Title: "【甲书】【更新至第12章】作者：作者A", Author: "作者A", ChapterNo: 1, ChapterTitle: "第12章"},
			{SiteCode: SiteCode, SourceID: "2", SourceURL: "u2", Title: "【乙书】【更新至第3章】作者：作者B", Author: "作者B", ChapterNo: 2, ChapterTitle: "第3章"},
		},
	}

	grouped := adapter.GroupDetailRefs([]model.DetailRef{poisoned}, nil)
	if len(grouped) != 2 {
		t.Fatalf("伪系列应展开成 2 个独立帖子，实际 %d：%#v", len(grouped), grouped)
	}
	for _, ref := range grouped {
		if ref.SeriesKey == "更新至" || ref.SourceID == "series-更新至" || len(ref.ChapterRefs) > 0 {
			t.Fatalf("不应保留伪系列：%#v", ref)
		}
	}
}

// 帖子标题里的小节/版本信息要保留成章名（`：惊鸿凌云下部-04` → `惊鸿凌云下部-04`），
// 否则合并后看不出每章对应帖子的版本。
func TestGroupDetailRefsKeepsThreadSubtitleAsChapterTitle(t *testing.T) {
	adapter := New()
	refs := []model.DetailRef{
		{SiteCode: SiteCode, SourceID: "2", SourceURL: "u2", Title: "【《烈火凤凰》外传】：南有佳人-05", Author: "幻想3000"},
		{SiteCode: SiteCode, SourceID: "3", SourceURL: "u3", Title: "【《烈火凤凰》外传】：惊鸿凌云下部-04", Author: "幻想3000"},
		{SiteCode: SiteCode, SourceID: "4", SourceURL: "u4", Title: "【《烈火凤凰》外传】：惊鸿凌云下部-10", Author: "幻想3000"},
	}
	grouped := adapter.GroupDetailRefs(refs, nil)
	if len(grouped) != 1 {
		t.Fatalf("应合并成 1 篇，实际 %d：%#v", len(grouped), grouped)
	}
	series := grouped[0]
	if series.Title != "《烈火凤凰》外传" {
		t.Errorf("书名 = %q", series.Title)
	}
	want := []string{"南有佳人-05", "惊鸿凌云下部-04", "惊鸿凌云下部-10"}
	if len(series.ChapterRefs) != len(want) {
		t.Fatalf("章节数 = %d，期望 %d", len(series.ChapterRefs), len(want))
	}
	for index, expected := range want {
		if series.ChapterRefs[index].ChapterTitle != expected {
			t.Errorf("第 %d 章名 = %q，期望 %q", index+1, series.ChapterRefs[index].ChapterTitle, expected)
		}
	}
}
