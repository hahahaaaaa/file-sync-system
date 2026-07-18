package sis001

import (
	"context"
	"strings"
	"testing"

	"github.com/PuerkitoBio/goquery"

	"file-sync-system/crawler-worker-go/internal/model"
	"file-sync-system/crawler-worker-go/internal/verification"
)

func TestArticleTitleFromThreadTitleUsesBracketedNovelName(t *testing.T) {
	adapter := New()
	cases := map[string]string{
		"[幻想3000] 【烈火凤凰】外传：惊鸿凌云下部-99":                "烈火凤凰",
		"[其他作者] [共享娇妻] 1-3章（浮萍/NTR/乱伦）":              "共享娇妻",
		"[其他作者] [邻居家的榨汁姬] 5（6）":                      "邻居家的榨汁姬",
		"[菁提之王] [闪点孽缘]（第一百一十四章 雪山救……）":               "闪点孽缘",
		"[其他作者] [穿越成郡] 第11章-第14章":                    "穿越成郡",
		"[其他作者] 【天国王朝：第三十四章】仙子女奴皆一体":                 "天国王朝",
		"[清凉本阔] [苏练仙子女奴调教录] （上）破庙淫劫":                 "苏练仙子女奴调教录",
		"[虚无至尊] [约会大作战：关于Bad End线的五河士道重生的那些事]（55）":   "约会大作战:关于Bad End线的五河士道重生的那些事",
		"[其他作者] 【从绿开始的轮回仙道】 第二十八章 动外之劫":              "从绿开始的轮回仙道",
		"[SSE] [圈妻] 淫女修仙傅 第四十三章":                     "圈妻",
		"[Fr33]【我的清纯校花女友才没那么容易白给】 六、骚珠经理篇 part1":     "我的清纯校花女友才没那么容易白给",
		"[其他作者]【[What If]假如我有好感值系统】（突如其来的完结草）":       "[What If]假如我有好感值系统",
		"[黑落骑士]【转职调教师后过上纵欲人生】第八十四章 美奈兄弟发现隐藏防空洞（轻SM）": "转职调教师后过上纵欲人生",
		"[weilehaowan]【色路风流】色改版（53 杨森林上任）":           "色路风流",
		"[逛大臣]【少女的RPG冒险】18：深渊赶海却被肉棒包围":               "少女的RPG冒险",
		"[淋浴堂]【此中人语】：迷失快乐屋":                          "此中人语",
	}
	for rawTitle, expected := range cases {
		if got := adapter.ArticleTitleFromThreadTitle(rawTitle); got != expected {
			t.Fatalf("title %q => %q, want %q", rawTitle, got, expected)
		}
	}
}

func TestArticleTitleFromThreadTitleIgnoresCompletionStatusTokens(t *testing.T) {
	adapter := New()
	cases := map[string]string{
		"【色即是空】【全】作者：一生清弹":                     "色即是空",
		"[原创全本] 回忆高中H事（1-4） 作者：52HGAME":        "回忆高中H事",
		"【熟女情怀的归属】【未删节全】作者：aa1456":             "熟女情怀的归属",
		"【老婆的两个表妹】【三部曲全】作者：小半农":                "老婆的两个表妹",
		"[原创全本] 【我最逍遥】【全本】作者：":                 "我最逍遥",
		"家里的欲望（1-8） 作者：生石":                     "家里的欲望",
		"【我的天下】【2012.3.6更新，全文完】作者：michanll+英雄": "我的天下",
		"[转帖最全] 飘飘欲仙（1-335）作者：狼太郎":             "飘飘欲仙",
		"【大学生交换女友】【两卷全】作者：tsz30（KS）":           "大学生交换女友",
		"【身有千千劫】【全14帖】作者：范晓莲":                  "身有千千劫",
		"【香色女人】【未删节全】作者：纡余":                    "香色女人",
		"【枫之情缘】【更新至五十七章】作者：不詳":                 "枫之情缘",
		"【圈套：娇妻沦陷】【1-38完结】【作者：woyewunai】":      "圈套:娇妻沦陷",
	}
	for rawTitle, expected := range cases {
		if got := adapter.ArticleTitleFromThreadTitle(rawTitle); got != expected {
			t.Fatalf("title %q => %q, want %q", rawTitle, got, expected)
		}
	}
}

func TestParseSeriesChapterTitleAcceptsSIS001TitleShapes(t *testing.T) {
	adapter := New()
	cases := []struct {
		rawTitle string
		title    string
		no       int
	}{
		{"[其他作者] [共享娇妻] 1-3章（浮萍/NTR/乱伦）", "共享娇妻", 1},
		{"[其他作者] [穿越成郡] 第11章-第14章", "穿越成郡", 11},
		{"[其他作者] 【天国王朝：第三十四章】仙子女奴皆一体", "天国王朝", 34},
		{"[其他作者] [邻居家的榨汁姬] 5（6）", "邻居家的榨汁姬", 5},
		{"[虚无至尊] [约会大作战：关于Bad End线的五河士道重生的那些事]（55）", "约会大作战:关于Bad End线的五河士道重生的那些事", 55},
		{"[其他作者] 【从绿开始的轮回仙道】 第二十八章 动外之劫", "从绿开始的轮回仙道", 28},
		{"[SSE] [圈妻] 淫女修仙傅 第四十三章", "圈妻", 43},
		{"[Fr33]【我的清纯校花女友才没那么容易白给】 六、骚珠经理篇 part1", "我的清纯校花女友才没那么容易白给", 6},
		{"[黑落骑士]【转职调教师后过上纵欲人生】第八十四章 美奈兄弟发现隐藏防空洞（轻SM）", "转职调教师后过上纵欲人生", 84},
		{"[逛大臣]【少女的RPG冒险】18：深渊赶海却被肉棒包围", "少女的RPG冒险", 18},
		{"[weilehaowan]【色路风流】色改版（53 杨森林上任）", "色路风流", 53},
		{"[其他作者]【魔域降临，变成美少女的我才不会被污染】（32 双赢，既收获了少女母狗又赢得了组织提拔的英毛走向人生巅峰）（AI配图）", "魔域降临,变成美少女的我才不会被污染", 32},
	}
	for _, tt := range cases {
		parsed := adapter.ParseSeriesChapterTitle(tt.rawTitle)
		if parsed == nil {
			t.Fatalf("expected parsed title for %q", tt.rawTitle)
		}
		if parsed.SeriesTitle != tt.title || parsed.ChapterNo != tt.no {
			t.Fatalf("parsed %q => %#v, want title=%q no=%d", tt.rawTitle, parsed, tt.title, tt.no)
		}
	}
}

func TestGroupDetailRefsGroupsChapterThreadsUnderNovelTitle(t *testing.T) {
	adapter := New()
	refs := []model.DetailRef{
		{
			SiteCode: "sis001", SourceID: "1001", SourceURL: "https://sis001.com/forum/thread-1001-1-1.html",
			Title: "[其他作者] [共享娇妻] 1章", ForumID: "322", ForumName: "文学作者区",
			SourceUpdatedAt: "2026-05-07T10:00+08:00", SourceUpdatedText: "2026-5-7 10:00", SourceUpdatedKind: "lastpost",
		},
		{
			SiteCode: "sis001", SourceID: "1002", SourceURL: "https://sis001.com/forum/thread-1002-1-1.html",
			Title: "[其他作者] [共享娇妻] 2章", ForumID: "322", ForumName: "文学作者区",
			SourceUpdatedAt: "2026-05-07T11:00+08:00", SourceUpdatedText: "2026-5-7 11:00", SourceUpdatedKind: "lastpost",
		},
	}
	grouped := adapter.GroupDetailRefs(refs, map[string]any{})
	if len(grouped) != 1 {
		t.Fatalf("unexpected grouped count: %d", len(grouped))
	}
	group := grouped[0]
	if group.Title != "共享娇妻" || group.SourceID != "series-共享娇妻" {
		t.Fatalf("unexpected group: %#v", group)
	}
	if group.SourceUpdatedAt != "2026-05-07T11:00+08:00" {
		t.Fatalf("unexpected updated at: %s", group.SourceUpdatedAt)
	}
	if len(group.ChapterRefs) != 2 || group.ChapterRefs[0].SourceID != "1001" || group.ChapterRefs[1].SourceID != "1002" {
		t.Fatalf("unexpected chapter refs: %#v", group.ChapterRefs)
	}
}

func TestExtractDetailRefsReadsListUpdatedAt(t *testing.T) {
	adapter := New()
	html := `
		<table>
		  <tbody id="normalthread_12345678">
		    <tr>
		      <th><span id="thread_12345678"><a href="thread-12345678-1-1.html">主题标题</a></span></th>
		      <td class="author"><cite><a>作者A</a></cite><em>2026-5-7</em></td>
		      <td class="lastpost"><em><a>2026-5-7 15:54</a></em></td>
		    </tr>
		  </tbody>
		</table>
	`
	refs, err := adapter.ExtractDetailRefs(html, "https://sis001.com/forum/forum-322-1.html", map[string]any{"scope": map[string]any{"filters": map[string]any{}}})
	if err != nil {
		t.Fatalf("extract detail refs: %v", err)
	}
	if len(refs) != 1 {
		t.Fatalf("unexpected ref count: %d", len(refs))
	}
	ref := refs[0]
	if ref.SourceID != "12345678" || ref.Author != "作者A" || ref.SourceUpdatedText != "2026-5-7 15:54" {
		t.Fatalf("unexpected ref: %#v", ref)
	}
	if ref.SourceUpdatedAt != "2026-05-07T15:54+08:00" || ref.SourceUpdatedKind != "lastpost" {
		t.Fatalf("unexpected update fields: %#v", ref)
	}
}

func TestExtractDetailRefsReadsRecommendedTopicRowsOnForumHome(t *testing.T) {
	adapter := New()
	html := `
		<table id="forum_322">
		  <tr><td>推荐主题</td></tr>
		  <tr>
		    <th><span id="thread_111"><a href="thread-111-1-1.html">推荐标题</a></span></th>
		    <td class="author"><cite><a>作者A</a></cite><em>2026-5-7</em></td>
		    <td class="lastpost"><em><a>2026-5-7 15:54</a></em></td>
		  </tr>
		  <tr><td>普通主题</td></tr>
		  <tr>
		    <th><span id="thread_222"><a href="thread-222-1-1.html">普通标题</a></span></th>
		    <td class="author"><cite><a>作者B</a></cite><em>2026-5-8</em></td>
		    <td class="lastpost"><em><a>2026-5-8 15:54</a></em></td>
		  </tr>
		</table>
	`
	refs, err := adapter.ExtractDetailRefs(html, "https://sis001.com/forum/forum-322-1.html", map[string]any{"scope": map[string]any{"filters": map[string]any{}}})
	if err != nil {
		t.Fatalf("extract detail refs: %v", err)
	}
	if len(refs) != 1 || refs[0].SourceID != "111" || refs[0].Title != "推荐标题" {
		t.Fatalf("unexpected refs: %#v", refs)
	}
}

func TestNextForumPageAndMaxPageParseDiscuzLinks(t *testing.T) {
	adapter := New()
	html := `
		<script>var maxpage = 554;</script>
		<div class="pages">
		  <a href="forum-322-2.html" class="next">››</a>
		  <a href="forum-322-554.html">554</a>
		</div>
	`
	nextURL, err := adapter.NextForumPageURL(html, "https://sis001.com/forum/forum-322-1.html")
	if err != nil {
		t.Fatalf("next forum page: %v", err)
	}
	if nextURL != "https://sis001.com/forum/forum-322-2.html" {
		t.Fatalf("unexpected next url: %s", nextURL)
	}
	maxPage, err := adapter.MaxForumPageNo(html)
	if err != nil {
		t.Fatalf("max forum page: %v", err)
	}
	if maxPage != 554 {
		t.Fatalf("unexpected max page: %d", maxPage)
	}
}

func TestNextThreadPageParsesDiscuzLinks(t *testing.T) {
	adapter := New()
	html := `
		<div class="pages">
		  <a href="thread-12345678-2-1.html" class="nxt">下一页</a>
		  <a href="thread-12345678-9-1.html">9</a>
		</div>
	`
	nextURL, err := adapter.NextThreadPageURL(html, "https://sis001.com/forum/thread-12345678-1-1.html", "12345678")
	if err != nil {
		t.Fatalf("next thread page: %v", err)
	}
	if nextURL != "https://sis001.com/forum/thread-12345678-2-1.html" {
		t.Fatalf("unexpected next url: %s", nextURL)
	}
}

func TestNormalizeForumContentTextRemovesSIS001ForumNoise(t *testing.T) {
	adapter := New()
	raw := `
作者：沉默之余 文学作者 积分 825 金币 13845 枚 威望 57 点 金镑 85 个 银币 148 枚 注册时间 2024-3-2 最后登录 2026-5-5 个人空间 发短消息 加为好友 当前离线

版主提醒:阅文前请点击右边小手给作者点赞!

版主评语:【温馨提示】欢迎来到色城作者区观光。

阅读文章前,请点击页面右边的小手图标支持楼主。

字数:41514 72.乌龙竹影(完)乌龙竹影这一大章节本来还得有个三四章才能结束。

温热强臭的液体糊满了宇雨昔的鼻腔,灌进了肖青璇张开的红唇里。

大华最尊贵的两个女人,在这荒野的竹楼里,被几个番邦奴才当成了破旧的夜壶。

版主提醒:阅文后请用你的认真回复支持作者!点击右边的小手同样可以给作者点赞!

[ 本帖最后由 qwer___12 于 2026-5-5 03:50(GMT+8) 编辑 ]

2026-5-5 03:51 qwer___12原创+1原创光荣,造福淫民!

2026-5-5 03:51 qwer___12金币+45原创光荣,造福淫民!
`
	text := adapter.NormalizeForumContentText(raw)
	for _, want := range []string{"温热强臭的液体糊满了宇雨昔的鼻腔", "大华最尊贵的两个女人"} {
		if !strings.Contains(text, want) {
			t.Fatalf("missing body %q in %q", want, text)
		}
	}
	for _, forbidden := range []string{"作者：沉默之余", "版主提醒", "版主评语", "字数:41514", "本帖最后由", "原创光荣"} {
		if strings.Contains(text, forbidden) {
			t.Fatalf("unexpected noise %q in %q", forbidden, text)
		}
	}
}

func TestNormalizeForumContentTextRemovesSplitRatingRowsAndAuthorProfile(t *testing.T) {
	adapter := New()
	raw := `
作者：沉默之余
文学作者
积分 825
金币 13845 枚
威望 57 点
注册时间 2024-3-2
最后登录 2026-5-5
个人空间 发短消息 加为好友 当前离线

这是第一段真正正文,需要保留下来。

2026-5-5 03:51
qwer___12
原创+1
原创光荣,造福淫民!

这是第二段真正正文,也需要保留下来。
`
	text := adapter.NormalizeForumContentText(raw)
	for _, want := range []string{"这是第一段真正正文", "这是第二段真正正文"} {
		if !strings.Contains(text, want) {
			t.Fatalf("missing body %q in %q", want, text)
		}
	}
	for _, forbidden := range []string{"作者：沉默之余", "积分 825", "注册时间", "qwer___12", "原创+1", "原创光荣"} {
		if strings.Contains(text, forbidden) {
			t.Fatalf("unexpected noise %q in %q", forbidden, text)
		}
	}
}

func TestCleanAuthorNameAndNodeAuthor(t *testing.T) {
	adapter := New()
	rawAuthor := "作者：沉默之余 文学作者 积分 825 金币 13845 枚 威望 57 点 注册时间 2024-3-2"
	if got := adapter.CleanAuthorName(rawAuthor); got != "沉默之余" {
		t.Fatalf("unexpected author: %q", got)
	}
	doc, err := goquery.NewDocumentFromReader(strings.NewReader(`
		<table>
		  <tr>
		    <td class="postauthor">沉默之余 文学作者 积分 825 金币 13845 枚 注册时间 2024-3-2</td>
		    <td><div id="postmessage_1">正文</div></td>
		  </tr>
		</table>
	`))
	if err != nil {
		t.Fatalf("parse doc: %v", err)
	}
	if got := adapter.NodeAuthor(doc.Find("#postmessage_1").First()); got != "沉默之余" {
		t.Fatalf("unexpected node author: %q", got)
	}
}

func TestRemoveForumNoiseNodesDeletesNoticeAndRatingBlocks(t *testing.T) {
	adapter := New()
	doc, err := goquery.NewDocumentFromReader(strings.NewReader(`
		<div id="postmessage_1">
		  <div class="notice">版主提醒:阅文前请点击右边小手给作者点赞!</div>
		  <table><tr><td>2026-5-5 03:51 qwer___12金币+45原创光荣,造福淫民!</td></tr></table>
		  <p>真正正文第一段。</p>
		  <p>真正正文第二段。</p>
		</div>
	`))
	if err != nil {
		t.Fatalf("parse doc: %v", err)
	}
	node := doc.Find("#postmessage_1").First()
	adapter.RemoveForumNoiseNodes(node)
	text := node.Text()
	for _, want := range []string{"真正正文第一段", "真正正文第二段"} {
		if !strings.Contains(text, want) {
			t.Fatalf("missing body %q in %q", want, text)
		}
	}
	for _, forbidden := range []string{"版主提醒", "原创光荣"} {
		if strings.Contains(text, forbidden) {
			t.Fatalf("unexpected noise %q in %q", forbidden, text)
		}
	}
}

func TestPickBodyNodesKeepsLongPostsAndFiltersShortReplies(t *testing.T) {
	adapter := New()
	longText := strings.Repeat("这是正文内容。", 260)
	doc, err := goquery.NewDocumentFromReader(strings.NewReader(`
		<div id="postmessage_intro">作者：测试 字数：100</div>
		<div id="postmessage_1">` + longText + `</div>
		<div id="postmessage_reply">感谢分享，太精彩了。</div>
		<div id="postmessage_2">` + longText + `</div>
	`))
	if err != nil {
		t.Fatalf("parse doc: %v", err)
	}
	selected := adapter.PickBodyNodes(doc.Selection, doc.Find("div[id^='postmessage_']"), "", true)
	ids := selectionIDs(selected)
	if strings.Join(ids, ",") != "postmessage_1,postmessage_2" {
		t.Fatalf("unexpected selected ids: %#v", ids)
	}
}

func TestChapterBoundaryAndSplitMatchesStarHeadings(t *testing.T) {
	adapter := New()
	headings := []string{"☆、弟弟的女友（微Ｈ）", "☆、弟弟的女友（二）Ｈ", "☆、弟弟的女友（三）"}
	for _, heading := range headings {
		if !adapter.IsChapterBoundary(heading) {
			t.Fatalf("expected chapter boundary: %q", heading)
		}
	}
	body := strings.Repeat("这是正文内容。", 90)
	chapters := adapter.SplitContentByChapter(`
☆、弟弟的女友（微Ｈ）

` + body + `

☆、弟弟的女友（二）Ｈ

` + body + `

☆、弟弟的女友（三）

` + body)
	if len(chapters) != 3 {
		t.Fatalf("unexpected chapters: %#v", chapters)
	}
	wantTitles := []string{"☆、弟弟的女友（微H）", "☆、弟弟的女友（二）H", "☆、弟弟的女友（三）"}
	for i, want := range wantTitles {
		if chapters[i].Title != want || chapters[i].SequenceNo != i+1 {
			t.Fatalf("chapter %d => %#v, want title %q", i, chapters[i], want)
		}
	}
}

func TestNormalizeForumContentTextKeepsHeadingsSeparateAndConvertsFullwidthAlnumOnly(t *testing.T) {
	adapter := New()
	text := adapter.NormalizeForumContentText(`
这个１８号新来的，一级棒啊！

　　　　　　　　　　　　☆、弟弟的女友（微Ｈ）

　　「小羽，今天我妈不在，来我家玩吧。」
`)
	if !strings.Contains(text, "这个18号新来的，一级棒啊！") || strings.Contains(text, "１８号") {
		t.Fatalf("unexpected fullwidth digit normalization: %q", text)
	}
	paragraphs := strings.Split(text, "\n\n")
	if len(paragraphs) != 3 {
		t.Fatalf("unexpected paragraphs: %#v", paragraphs)
	}
	if paragraphs[1] != "☆、弟弟的女友（微H）" || paragraphs[2] != "「小羽，今天我妈不在，来我家玩吧。」" {
		t.Fatalf("unexpected paragraphs: %#v", paragraphs)
	}
}

func TestRefreshRulesLoadsBackendReplaceAndTocRules(t *testing.T) {
	adapter := New()
	request := map[string]any{
		"_rule_loader": func(_ context.Context, ruleType string) ([]map[string]any, error) {
			switch ruleType {
			case "replace":
				return []map[string]any{{"isEnabled": true, "scopeContent": true, "pattern": "占位词", "replacement": "替换后"}}, nil
			case "toc":
				return []map[string]any{{"enable": true, "serialNumber": 1, "name": "自定义目录", "rule": "^自定义标题。$"}}, nil
			default:
				return nil, nil
			}
		},
	}
	if err := adapter.RefreshRules(context.Background(), request); err != nil {
		t.Fatalf("refresh rules: %v", err)
	}
	if got := adapter.ApplyContentRules("占位词"); got != "替换后" {
		t.Fatalf("unexpected replace result: %q", got)
	}
	if !adapter.IsChapterBoundary("自定义标题。") {
		t.Fatal("expected backend toc rule to override sentence-ending filter")
	}
}

func TestNormalizeForumContentTextRemovesRelatedTopicTailAndKeepsDividerHeadingSeparate(t *testing.T) {
	adapter := New()
	text := adapter.NormalizeForumContentText(`
我感觉,可能有很多读者觉得第二卷开始非常拖沓。所以我的解决方法之一
就是以后都不硬凑每一次的更新到万字以上了。

＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊

　　　　　　　　　　　　　　（18）壁隙窃音

看到了聚集在城堡外墙下的居民数量之后,妮芙丝一时间有些脑袋发懵。

搜索更多相关主题的帖子:仙侠古风纯爱恶堕后宫一个L的平方金币+690原创光荣,造福淫民!

一个L的平方原创+6原创光荣,造福淫民!
`)
	for _, want := range []string{
		"我感觉,可能有很多读者觉得第二卷开始非常拖沓。所以我的解决方法之一就是以后都不硬凑每一次的更新到万字以上了。",
		"＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊",
		"（18）壁隙窃音",
		"看到了聚集在城堡外墙下的居民数量之后,妮芙丝一时间有些脑袋发懵。",
	} {
		if !strings.Contains(text, want) {
			t.Fatalf("missing %q in %q", want, text)
		}
	}
	for _, forbidden := range []string{"搜索更多相关主题", "一个L的平方", "原创光荣", "＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊＊（18）壁隙窃音", "（18）壁隙窃音看到了聚集"} {
		if strings.Contains(text, forbidden) {
			t.Fatalf("unexpected %q in %q", forbidden, text)
		}
	}
}

func TestHasMeaningfulContentTextRejectsEmptyOrSymbolOnlyText(t *testing.T) {
	adapter := New()
	for _, value := range []string{"", "　 \n\t", "------ ※※※ ……！！"} {
		if adapter.HasMeaningfulContentText(value) {
			t.Fatalf("expected no meaningful content: %q", value)
		}
	}
	if !adapter.HasMeaningfulContentText("真正正文第一段。") {
		t.Fatal("expected meaningful content")
	}
}

func TestParseSingleDetailPagesCombinesMultipleThreadPages(t *testing.T) {
	adapter := New()
	body1 := strings.Repeat("第一页正文内容。", 180)
	body2 := strings.Repeat("第二页正文内容。", 180)
	ref := model.DetailRef{
		SiteCode: "sis001", SourceID: "12345678", SourceURL: "https://sis001.com/forum/thread-12345678-1-1.html",
		Title: "【测试小说】【全】作者：测试", ForumID: "322", ForumName: "文学作者区",
	}
	articles, err := adapter.ParseSingleDetailPages(ref, []detailPage{
		{URL: ref.SourceURL, RawHTML: `<html><body><h1 id="thread_subject">【测试小说】【全】作者：测试</h1><div class="postauthor">作者A 文学作者</div><div id="postmessage_1">` + body1 + `</div></body></html>`},
		{URL: "https://sis001.com/forum/thread-12345678-2-1.html", RawHTML: `<html><body><div id="postmessage_2">` + body2 + `</div></body></html>`},
	})
	if err != nil {
		t.Fatalf("parse pages: %v", err)
	}
	if len(articles) != 1 {
		t.Fatalf("unexpected article count: %d", len(articles))
	}
	article := articles[0]
	if article.Title != "测试小说" || article.Author != "作者A" {
		t.Fatalf("unexpected article: %#v", article)
	}
	if !strings.Contains(article.ContentText, "第一页正文内容") || !strings.Contains(article.ContentText, "第二页正文内容") {
		t.Fatalf("missing page content: %q", article.ContentText)
	}
	if article.Metadata["sourcePageCount"] != 2 {
		t.Fatalf("unexpected metadata: %#v", article.Metadata)
	}
}

func TestParseSingleDetailRejectsVerificationHTML(t *testing.T) {
	adapter := New()
	ref := model.DetailRef{SiteCode: "sis001", SourceID: "1001", SourceURL: "https://sis001.com/forum/thread-1001-1-1.html", Title: "小说标题"}
	_, err := adapter.ParseSingleDetailHTML(ref, `
		<html><body>
		  <h1>Just a moment...</h1>
		  <script src="/cdn-cgi/challenge-platform/h/b/orchestrate/jsch/v1"></script>
		</body></html>
	`, []string{ref.SourceURL})
	if !verification.IsRequiredError(err) {
		t.Fatalf("expected verification error, got %v", err)
	}
}

func TestBuildGroupedArticleCombinesChapterThreads(t *testing.T) {
	adapter := New()
	ref := model.DetailRef{
		SiteCode: "sis001", SourceID: "series-共享娇妻", SourceURL: "https://sis001.com/forum/thread-1001-1-1.html#series-共享娇妻",
		Title: "共享娇妻", SeriesTitle: "共享娇妻", ForumID: "322", ForumName: "文学作者区",
		ChapterRefs: []model.DetailRef{
			{SourceID: "1001", SourceURL: "https://sis001.com/forum/thread-1001-1-1.html"},
			{SourceID: "1002", SourceURL: "https://sis001.com/forum/thread-1002-1-1.html"},
		},
	}
	article := adapter.BuildGroupedArticle(ref, []groupedChapterSource{
		{Ref: model.DetailRef{SourceID: "1001", SourceURL: "https://sis001.com/forum/thread-1001-1-1.html", ChapterNo: 1, ChapterTitle: "第1章"}, Article: model.Article{Title: "共享娇妻", Author: "作者A", ContentText: "第一章正文", ContentHTML: "<p>第一章正文</p>", Metadata: map[string]any{"sourcePageUrls": []string{"p1"}}}},
		{Ref: model.DetailRef{SourceID: "1002", SourceURL: "https://sis001.com/forum/thread-1002-1-1.html", ChapterNo: 2, ChapterTitle: "第2章"}, Article: model.Article{Title: "共享娇妻", Author: "作者A", ContentText: "第二章正文", ContentHTML: "<p>第二章正文</p>", Metadata: map[string]any{"sourcePageUrls": []string{"p2"}}}},
	})
	if article.Title != "共享娇妻" || len(article.Chapters) != 2 {
		t.Fatalf("unexpected grouped article: %#v", article)
	}
	if article.Chapters[0].SourceID != "1001" || article.Chapters[1].Title != "第2章" {
		t.Fatalf("unexpected chapters: %#v", article.Chapters)
	}
	if !strings.Contains(article.ContentText, "第1章") || !strings.Contains(article.ContentText, "第二章正文") {
		t.Fatalf("unexpected content: %q", article.ContentText)
	}
	if article.Metadata["groupedChapterThreads"] != true || article.Metadata["sourcePageCount"] != 2 {
		t.Fatalf("unexpected metadata: %#v", article.Metadata)
	}
}

func selectionIDs(selection *goquery.Selection) []string {
	ids := make([]string, 0, selection.Length())
	selection.Each(func(_ int, node *goquery.Selection) {
		ids = append(ids, attrValue(node, "id"))
	})
	return ids
}
