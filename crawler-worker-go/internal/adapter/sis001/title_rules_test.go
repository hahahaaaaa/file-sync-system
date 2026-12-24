package sis001

import (
	"strings"
	"testing"

	"file-sync-system/crawler-worker-go/internal/model"
)

// 回归用例来自《SIS001 章节质量治理与存量清理计划》§2.6 / 附录 A：
// 线上实际存错的 6 个样本，必须解析成正确的小说名。
func TestArticleTitleFromThreadTitleFixesStockDefects(t *testing.T) {
	adapter := New()
	cases := map[string]string{
		// E1：分类标签就是作者名，被当成书名
		"[mohuang321] 名侦探柯南伪造剧场版--【潘神之宴】上": "名侦探柯南伪造剧场版",
		// E2：书名内部还带 ASCII 标签
		"[snow_xefd] 【[p.o.s]淫奇抄之锁情咒】(大结局)(极其惨烈,不喜勿入)": "淫奇抄之锁情咒",
		// E3：括号未闭合导致书名被截成 `【三个快枪手】【`
		"[转帖最全] 【三个快枪手】【第一部完】作者:快枪手陆洲": "三个快枪手",
		// E4：单字书名被判弱标题，回退到正文首段变成 `【全文完】`
		"[原创全本] 【灰】(全) 作者:hui239": "灰",
		// 正例：不能被"修复"规则误伤
		"【绿手套】71 资本魔术":                         "绿手套",
		"【《官路风流》色改版】(79 杨柳的小窝)":                "《官路风流》色改版",
		"【亵渎补奸计划】七日之书":                         "亵渎补奸计划",
		"[其他作者]【[What If]假如我有好感值系统】（突如其来的完结草）": "[What If]假如我有好感值系统",
	}
	for rawTitle, expected := range cases {
		if got := adapter.ArticleTitleFromThreadTitle(rawTitle); got != expected {
			t.Errorf("title %q => %q, want %q", rawTitle, got, expected)
		}
	}
}

// 存量清理时暴露出来的 7 类新格式（R16–R18），抓取链路必须自动处理，
// 否则新抓的帖子会继续写进 `更新至后续`、`[修真仙侠] 【书名】[带插图全文]#4 …` 这类书名。
func TestArticleTitleFromThreadTitleHandlesBracketChains(t *testing.T) {
	adapter := New()
	cases := map[string]string{
		// 多括号链：状态括号（更新至/更新总/全文完/第N部完）不是书名
		"[转帖最全] 【书剑恩丑录后传】【更新至后续】作者：不详":                        "书剑恩丑录后传",
		"[转帖全本] 【仙童下地狱】【全文完】作者：猎枪":                            "仙童下地狱",
		"[转帖全本] 【都市春潮】【更新至最终篇章】作者：alizee521":                  "都市春潮",
		"[转帖最全] 【奇兽淫虐】【更新至21幕】作者：不详":                          "奇兽淫虐",
		"[转帖最全] 【天堂书柜另类作品合辑系列】【更新总180篇】【2011年8月2日更新30篇】作者：多人": "天堂书柜另类作品合辑系列",
		// 出版方品牌括号 + 书名括号
		"[转帖全本] 【河图】【西游艳记】【全文完】": "西游艳记",
		// ASCII 汉字分类标签 + 状态括号 + 裸标题
		"[都市情缘] 【优化版】我的处女是抽奖礼物03-04": "我的处女是抽奖礼物03-04",
		// 分类标签 + 书名 + 版本标记 + 章节号（连载作品）
		"[修真仙侠] 【欲尘堕仙录·东域篇】[带插图全文]#4 血恨难偿,清冷剑首堕凡尘": "欲尘堕仙录·东域篇",
		"[修真仙侠] 【欲尘堕仙录·东域篇】[带插图]#1 青木劫灰,欲染素衣情根种":   "欲尘堕仙录·东域篇",
		// 状态词直接当书名（历史存量写成 `【全文完】`）
		"【全文完】": "全文完",
	}
	for rawTitle, expected := range cases {
		if got := adapter.ArticleTitleFromThreadTitle(rawTitle); got != expected {
			t.Errorf("ArticleTitleFromThreadTitle(%q) = %q, want %q", rawTitle, got, expected)
		}
	}
	// `【全文完】` 本身要被判成弱标题，抓取链路才会回站点重抓/回退正文
	if !adapter.IsWeakArticleTitle(adapter.ArticleTitleFromThreadTitle("【全文完】")) {
		t.Errorf("`【全文完】` 必须判弱，否则会继续当书名写库")
	}
}

// 列表页 subject 与详情 h1 共用同一套清洗：NormalizeThreadTitle 也必须认这些格式。
func TestNormalizeThreadTitleHandlesBracketChains(t *testing.T) {
	adapter := New()
	cases := []struct{ raw, author, want string }{
		{"[都市情缘] 【优化版】我的处女是抽奖礼物03-04", "", "我的处女是抽奖礼物03-04"},
		{"[修真仙侠] 【欲尘堕仙录·东域篇】[带插图全文]#4 血恨难偿", "", "欲尘堕仙录·东域篇"},
		{"[转帖最全] 【书剑恩丑录后传】【更新至后续】作者：不详", "不详", "书剑恩丑录后传"},
		{"[转帖全本] 【河图】【西游艳记】【全文完】", "", "西游艳记"},
		{"[mohuang321] 名侦探柯南伪造剧场版--【潘神之宴】上", "mohuang321", "名侦探柯南伪造剧场版"},
	}
	for _, item := range cases {
		got, weak := adapter.NormalizeThreadTitle(item.raw, item.author)
		if weak {
			t.Errorf("NormalizeThreadTitle(%q) 判弱，期望 %q", item.raw, item.want)
			continue
		}
		if got != item.want {
			t.Errorf("NormalizeThreadTitle(%q) = %q, want %q", item.raw, got, item.want)
		}
	}
}

func TestIsWeakArticleTitleKeepsSingleHanTitle(t *testing.T) {
	adapter := New()
	for _, title := range []string{"灰", "活埋"} {
		if adapter.IsWeakArticleTitle(title) {
			t.Fatalf("单字书名 %q 不应判弱", title)
		}
	}
	for _, title := range []string{"", "全文完", "1-300", "完本", "__"} {
		if !adapter.IsWeakArticleTitle(title) {
			t.Fatalf("%q 应判弱标题", title)
		}
	}
}

// 分隔线 / PS 备注不能当章节边界（R14、R15）：article 13004 的 5 个 "章节"
// 全都是 `==============`、`PS2 :…` 这类行。
func TestSplitContentByChapterIgnoresDividerAndNoteLines(t *testing.T) {
	adapter := New()
	text := `第一章 初见

正文甲。这里是一段正常的章节正文，用来满足长度要求，避免被极短章节规则合并掉。

==============

继续正文甲的第二段，同样是正常内容，不含任何章节标题，长度足够。

PS2 : 本章完，明天更新下一章，请大家多多支持，谢谢。

第二章 再见

正文乙。第二章的正文，长度同样要足够，避免被当成广告或空章节处理。
`
	chapters := adapter.SplitContentByChapter(text)
	if len(chapters) != 2 {
		t.Fatalf("期望 2 章，实际 %d 章: %+v", len(chapters), splitTitles(chapters))
	}
	if chapters[0].Title != "第一章 初见" || chapters[1].Title != "第二章 再见" {
		t.Fatalf("章节标题不对: %v", splitTitles(chapters))
	}
}

// 纯标题章节（正文与标题相同）应被丢弃，而不是留下空章节（R1）。
func TestPostProcessSplitsDropsTitleOnlyChapters(t *testing.T) {
	adapter := New()
	splits := []SplitChapter{
		{ChapterNo: 1, SequenceNo: 1, Title: "第一章", ContentText: "第一章"},
		{ChapterNo: 2, SequenceNo: 2, Title: "第二章", ContentText: "第二章\n\n这是第二章的正文内容，长度足够长，不会被合并掉，用来验证纯标题章节的丢弃规则。"},
	}
	result := adapter.postProcessSplits(splits)
	if len(result) != 1 {
		t.Fatalf("期望合并成 1 章，实际 %d 章", len(result))
	}
	if result[0].Title != "第二章" {
		t.Fatalf("保留的章节标题应是第二章，实际 %q", result[0].Title)
	}
}

// 章号与正文写在同一段（`(五百)浓重的无力感…`）时要拆开，标题只留章号（R14）。
func TestSplitHeadingAndBodySeparatesInlineProse(t *testing.T) {
	adapter := New()
	head, body := adapter.SplitHeadingAndBody("(五百)浓重的无力感像一个沼泽,把赵涛的身体缓慢的吞噬进去,拉扯着他沉重的")
	if head != "(五百)" {
		t.Fatalf("标题部分应为 (五百)，实际 %q", head)
	}
	if !strings.HasPrefix(body, "浓重的无力感") {
		t.Fatalf("正文部分不对: %q", body)
	}
	// 标记后面紧跟短标题时不能拆
	for _, line := range []string{"第一章 初见", "第500章(上)", "(5)歌坛新星"} {
		head, body := adapter.SplitHeadingAndBody(line)
		if body != "" || head != line {
			t.Fatalf("%q 不应被拆分，得到 head=%q body=%q", line, head, body)
		}
	}
}

// `第二节课是语文,老师让我们朗读课文…` 是正文，不能当章节行（R2）。
func TestIsChapterBoundaryRejectsProseBeginningWithChapterWord(t *testing.T) {
	adapter := New()
	prose := "第二节课是语文,老师让我们朗读课文,我就跟他低着头说悄悄话。「接吻"
	if adapter.IsChapterBoundary(prose) || adapter.IsPreciseChapterBoundary(prose) {
		t.Fatalf("正文句子不应被判为章节边界: %q", prose)
	}
	for _, heading := range []string{"第二节 语文课", "第二章", "第十六章 大结局"} {
		if !adapter.IsPreciseChapterBoundary(heading) {
			t.Fatalf("%q 应判为章节边界", heading)
		}
	}
}

func TestChapterNoFromBareMarker(t *testing.T) {
	adapter := New()
	cases := map[string]int{
		"(五百)":   500,
		"（五百零一）": 501,
		"第501章":  501,
		"501":    501,
		"第12节":   12,
		"(上)":    0,
	}
	for marker, expected := range cases {
		if got := adapter.chapterNoFromBareMarker(marker); got != expected {
			t.Errorf("chapterNoFromBareMarker(%q) = %d, want %d", marker, got, expected)
		}
	}
}

// 存量里「标题就是一个完本状态」的（id 3656 `【全文完】`）必须标成需重抓，
// 不能让报告把它算成 ok。
func TestCleanArticleTitleLocalFlagsStatusOnlyTitle(t *testing.T) {
	adapter := New()
	for _, title := range []string{"【全文完】", "全文完", "1-300", "更新至第50章", "带插图全文"} {
		clean, needsRefetch := adapter.CleanArticleTitleLocal(title, "藏经阁收录员")
		if !needsRefetch {
			t.Errorf("%q 应标记为需重抓，实际 clean=%q needsRefetch=false", title, clean)
		}
	}
}

// 抓取链路（BuildChaptersFromContent）对存量里踩过的 4 种章节格式必须自动处理。
func TestBuildChaptersFromContentHandlesStockFormats(t *testing.T) {
	adapter := New()
	ref := model.DetailRef{SiteCode: SiteCode, SourceID: "1", SourceURL: "https://sis001.com/forum/thread-1-1-1.html"}
	base := strings.Repeat("这是一段足够长的正文内容,用来避免被并进相邻章节。", 3)
	// 每章正文必须不同，否则会被 R5 按内容 hash 去重
	body := func(tag string) string { return tag + base }

	// 1) `正文001楔子` 流水号标题（id 1780）：每个都是真章节，标题去掉 `正文NNN`
	content := "正文001楔子\n\n" + body("一") + "\n\n正文002老黄牛学生\n\n" + body("二") + "\n\n正文003越来越不正常\n\n" + body("三")
	chapters, _ := adapter.BuildChaptersFromContent(ref, "重生特工艳美录", "知客", content)
	if len(chapters) != 3 {
		t.Fatalf("流水号标题应切出 3 章，实际 %d：%v", len(chapters), chapterTitlesOf(chapters))
	}
	want := []string{"楔子", "老黄牛学生", "越来越不正常"}
	for index, expected := range want {
		if chapters[index].Title != expected {
			t.Errorf("第 %d 章标题 = %q，期望 %q", index+1, chapters[index].Title, expected)
		}
	}

	// 2) 标题与正文粘连（id 4426）：`第1节风情万种一缕阳光透过…` 仍要切成章，标题截短
	content = "第1节风情万种一缕阳光透过乳白色的落地窗帘射进卧室,一对约莫三十岁\n\n" + body("一") +
		"\n\n第2节上班迟到男人在她耳边轻声问:「请问小姐,你在哪里上班呢?」\n\n" + body("二")
	chapters, _ = adapter.BuildChaptersFromContent(ref, "桃色漩涡", "vampire518", content)
	if len(chapters) != 2 {
		t.Fatalf("粘连标题应切出 2 章，实际 %d：%v", len(chapters), chapterTitlesOf(chapters))
	}
	for _, chapter := range chapters {
		if len([]rune(chapter.Title)) > 20 {
			t.Errorf("粘连标题未截短: %q", chapter.Title)
		}
	}

	// 3) 合辑目录行（id 4975）：`0671 兽行人` 成串出现是目录，不能切成几百个空章
	//    正文要够长（≥500 字），否则会走"内容太少不切章"分支
	longBody := strings.Repeat("合辑正文内容,用来避免触发内容过短的兜底判定。", 40)
	content = "0671 兽行人\n\n0670 美人之用\n\n0669 牝妖传\n\n0668 黑钻石\n\n" + longBody
	chapters, _ = adapter.BuildChaptersFromContent(ref, "天堂书柜另类作品合辑系列", "多人", content)
	if len(chapters) != 1 {
		t.Fatalf("目录行应并成 1 章，实际 %d：%v", len(chapters), chapterTitlesOf(chapters))
	}
	if chapters[0].Title == "0671 兽行人" {
		t.Errorf("目录行不能当章标题: %q", chapters[0].Title)
	}

	// 4) 卷名空章（id 4975 的 `第一部`）：卷名可以并入下一章，也可以自己成一章，
	//    但不能产出"只有标题没有正文"的空章。
	content = "第一部\n\n" + body("一") + "\n\n第一章 毒计\n\n" + body("二")
	chapters, _ = adapter.BuildChaptersFromContent(ref, "某书", "某作者", content)
	if len(chapters) == 0 {
		t.Fatalf("卷名段落不应把正文吞掉")
	}
	foundChapter := false
	for _, chapter := range chapters {
		if strings.TrimSpace(chapter.ContentText) == "" {
			t.Errorf("出现空正文的章节: %#v", chapter)
		}
		if strings.Contains(chapter.Title, "毒计") {
			foundChapter = true
		}
	}
	if !foundChapter {
		t.Errorf("章名丢失，实际标题 %v", chapterTitlesOf(chapters))
	}
}

func chapterTitlesOf(chapters []model.Chapter) []string {
	titles := make([]string, 0, len(chapters))
	for _, chapter := range chapters {
		titles = append(titles, chapter.Title)
	}
	return titles
}

func splitTitles(chapters []SplitChapter) []string {
	titles := make([]string, 0, len(chapters))
	for _, chapter := range chapters {
		titles = append(titles, chapter.Title)
	}
	return titles
}

// 活动/征文抬头不是书名：`【2026文心雕龙一一风月长明】【规则怪谈：月夜】【013】…`
// 真正的书名在第二组括号里；只有一组括号时（合辑帖）仍按原样保留。
func TestArticleTitleFromThreadTitleSkipsActivityHeader(t *testing.T) {
	adapter := New()
	cases := map[string]string{
		"【2026文心雕龙一一风月长明】【规则怪谈：月夜】【013】（10月23日，68楼更新）":           "规则怪谈:月夜",
		"【2026文心雕龙一一风月长明】【风月永明——校花把我当男友，我却把她当校妓】【018】（10月21日更新）": "风月永明——校花把我当男友,我却把她当校妓",
		"【2026文心雕龙一一风月长明】【隐妻，瘾妻】【017】（10月18日十八楼已更新）":             "隐妻,瘾妻",
		// 合辑帖：活动名本身是书名，不能剥掉
		"【色城2010岁末征文·文心雕龙第三届(人妻)】": "色城2010岁末征文·文心雕龙第三届(人妻)",
	}
	for rawTitle, expected := range cases {
		if got := adapter.ArticleTitleFromThreadTitle(rawTitle); got != expected {
			t.Errorf("title %q => %q, want %q", rawTitle, got, expected)
		}
	}
}

// `书名-251章名` / `【书名】-244章名` 也是章节：系列=书名，章号=横杠后的数字，章名=剩余部分。
func TestParseSeriesChapterTitleHandlesDashChapterSuffix(t *testing.T) {
	adapter := New()
	cases := []struct {
		raw       string
		series    string
		chapterNo int
		chapter   string
	}{
		{"海外母子系列-251稚子生辰求口福 慈亲含笑奉唇香", "海外母子系列", 251, "稚子生辰求口福 慈亲含笑奉唇香"},
		{"【海外母子系列】-244慈母承欢甘作犬 娇儿兴业广招财", "海外母子系列", 244, "慈母承欢甘作犬 娇儿兴业广招财"},
	}
	for _, item := range cases {
		parsed := adapter.ParseSeriesChapterTitle(item.raw)
		if parsed == nil {
			t.Fatalf("%q 没有被识别成章节", item.raw)
		}
		if parsed.SeriesTitle != item.series || parsed.ChapterNo != item.chapterNo || parsed.ChapterTitle != item.chapter {
			t.Errorf("%q => %#v", item.raw, parsed)
		}
	}
	// 范围写法不能被当成章号
	if parsed := adapter.ParseSeriesChapterTitle("我的处女是抽奖礼物03-04"); parsed != nil {
		t.Errorf("范围写法被误判: %#v", parsed)
	}
}
