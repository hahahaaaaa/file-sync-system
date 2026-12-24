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

func TestCleanThreadTitleStripsSiteSuffix(t *testing.T) {
	adapter := New()
	cases := map[string]string{
		"【绿手套】71 资本魔术 - 文学作者区 -  SiS001! Board  - [第一会所 关闭注册] ": "【绿手套】71 资本魔术",
		"【绿手套】71 资本魔术 - SiS001! Board":                          "【绿手套】71 资本魔术",
		"【绿手套】71 资本魔术 - [第一会所 关闭注册]":                            "【绿手套】71 资本魔术",
		"【绿手套】71 资本魔术":                                          "【绿手套】71 资本魔术",
	}
	for raw, want := range cases {
		if got := adapter.CleanThreadTitle(raw); got != want {
			t.Fatalf("clean %q => %q, want %q", raw, got, want)
		}
	}

	parsed := adapter.ParseSeriesChapterTitle("【绿手套】71 资本魔术 - 文学作者区 -  SiS001! Board  - [第一会所 关闭注册] ")
	if parsed == nil || parsed.SeriesTitle != "绿手套" || parsed.ChapterNo != 71 || parsed.ChapterTitle != "71 资本魔术" {
		t.Fatalf("unexpected parsed title: %#v", parsed)
	}
}

func TestNormalizeForumContentTextRemovesAuthorMetadataBlock(t *testing.T) {
	adapter := New()
	raw := `
作者：moobuu
2026/10/15 发表于：sis001
是否首发：是
AI辅助：5%
字数：11,314
71资本魔术
初冬的江洲港，海风冰凉，滨海空地上却是一派热火朝天。

彩旗招展，大型挖掘机披红挂彩，整齐排开。
`
	text := adapter.NormalizeForumContentText(raw)
	for _, forbidden := range []string{"发表于", "是否首发", "AI辅助", "字数", "作者："} {
		if strings.Contains(text, forbidden) {
			t.Fatalf("unexpected metadata %q in %q", forbidden, text)
		}
	}
	paragraphs := strings.Split(text, "\n\n")
	if len(paragraphs) != 3 {
		t.Fatalf("unexpected paragraphs: %#v", paragraphs)
	}
	if paragraphs[0] != "71资本魔术" {
		t.Fatalf("expected bare chapter heading as its own paragraph, got %q", paragraphs[0])
	}
	if !strings.HasPrefix(paragraphs[1], "初冬的江洲港") {
		t.Fatalf("expected body to start after heading, got %q", paragraphs[1])
	}
}

func TestBuildSingleArticlePersistsSingleChapterAndStripsHeading(t *testing.T) {
	adapter := New()
	body := strings.Repeat("侯兆霖走上讲台，掌声雷动，这是江洲港最重要的一天。", 60)
	rawHTML := `<html><body>
	  <h1>[其他作者] 【绿手套】71 资本魔术</h1>
	  <div class="authi"><a href="space-uid-1.html">moobuu</a></div>
	  <div id="postmessage_100">2026/10/15 发表于：sis001<br>是否首发：是<br>AI辅助：5%<br>字数：11,314<br>71资本魔术<br>` + body + `</div>
	</body></html>`
	ref := model.DetailRef{
		SiteCode: SiteCode, SourceID: "12573216",
		SourceURL: "https://sis001.com/forum/thread-12573216-1-1.html",
		ForumID:   "322", ForumName: "文学作者区",
	}
	articles, err := adapter.ParseSingleDetailHTML(ref, rawHTML, []string{ref.SourceURL})
	if err != nil {
		t.Fatalf("parse: %v", err)
	}
	if len(articles) != 1 {
		t.Fatalf("unexpected articles: %d", len(articles))
	}
	article := articles[0]
	if article.Title != "绿手套" || article.Author != "moobuu" {
		t.Fatalf("unexpected identity: %#v", article)
	}
	if len(article.Chapters) != 1 {
		t.Fatalf("expected one chapter for single-chapter thread, got %#v", article.Chapters)
	}
	chapter := article.Chapters[0]
	if chapter.ChapterNo != 71 || chapter.Title != "71 资本魔术" || chapter.SourceID != "12573216_ch1" {
		t.Fatalf("unexpected chapter: %#v", chapter)
	}
	if strings.Contains(article.ContentText, "发表于") || strings.HasPrefix(article.ContentText, "71资本魔术") {
		t.Fatalf("content still starts with metadata/heading: %q", article.ContentText[:120])
	}
	if !strings.HasPrefix(article.ContentText, "侯兆霖走上讲台") {
		t.Fatalf("unexpected content start: %q", article.ContentText[:120])
	}
	if strings.Contains(article.ContentHTML, "<br>") || strings.Contains(article.ContentHTML, "<br/>") {
		t.Fatalf("content html keeps hard line breaks: %q", article.ContentHTML[:160])
	}
	if !strings.HasPrefix(article.ContentHTML, "<p>") {
		t.Fatalf("content html should be paragraph based: %q", article.ContentHTML[:160])
	}
}

func TestPickBodyNodesKeepsOnlyThreadAuthorPosts(t *testing.T) {
	adapter := New()
	longText := strings.Repeat("这是正文内容。", 260)
	page := `
	<html><body>
	  <table><tr>
	    <td class="postauthor"><a href="space-uid-1.html">楼主</a></td>
	    <td><div id="postmessage_1">` + longText + `</div></td>
	  </tr></table>
	  <table><tr>
	    <td class="postauthor"><a href="space-uid-2.html">读者甲</a></td>
	    <td><div id="postmessage_2">` + longText + `</div></td>
	  </tr></table>
	  <table><tr>
	    <td class="postauthor"><a href="space-uid-2.html">读者甲</a></td>
	    <td><div id="postmessage_3">短评论</div></td>
	  </tr></table>
	</body></html>`
	doc, err := goquery.NewDocumentFromReader(strings.NewReader(page))
	if err != nil {
		t.Fatalf("parse doc: %v", err)
	}
	selected := adapter.PickBodyNodes(doc.Selection, doc.Find("div[id^='postmessage_']"), "楼主", true)
	if ids := selectionIDs(selected); strings.Join(ids, ",") != "postmessage_1" {
		t.Fatalf("long reply from other user should be filtered, got %#v", ids)
	}
	// 没有任何楼主长帖时退回原行为，避免整栋楼都是别人代发章节时抓空。
	fallback := adapter.PickBodyNodes(doc.Selection, doc.Find("div[id^='postmessage_']"), "不存在的人", true)
	if ids := selectionIDs(fallback); strings.Join(ids, ",") != "postmessage_1,postmessage_2" {
		t.Fatalf("unexpected fallback selection: %#v", ids)
	}
}

func TestExtractDetailPagePartsPrefersKnownThreadAuthor(t *testing.T) {
	adapter := New()
	longText := strings.Repeat("这是楼主正文。", 260)
	otherText := strings.Repeat("这是读者长评。", 260)
	page := `
	<html><head><title>【书名】第1章 - 文学作者区 - SiS001! Board</title></head><body>
	  <h1>[其他作者] 【书名】第1章</h1>
	  <table><tr>
	    <td class="postauthor"><a href="space-uid-9.html">读者甲</a></td>
	    <td><div id="postmessage_1">沙发，先占个位。</div></td>
	  </tr></table>
	  <table><tr>
	    <td class="postauthor"><a href="space-uid-1.html">楼主</a></td>
	    <td><div id="postmessage_2">` + longText + `</div></td>
	  </tr></table>
	  <table><tr>
	    <td class="postauthor"><a href="space-uid-9.html">读者甲</a></td>
	    <td><div id="postmessage_3">` + otherText + `</div></td>
	  </tr></table>
	</body></html>`

	_, _, parts, err := adapter.ExtractDetailPageParts(page, "楼主")
	if err != nil {
		t.Fatalf("extract parts: %v", err)
	}
	if len(parts) != 1 {
		t.Fatalf("expected only thread author's post, got %d", len(parts))
	}
	if !strings.Contains(parts[0], "这是楼主正文") {
		t.Fatalf("unexpected selected post: %.80s", parts[0])
	}
	if strings.Contains(parts[0], "这是读者长评") {
		t.Fatalf("reader's long reply leaked into content")
	}
}

func TestDetailRefFromURLKeepsAuthorID(t *testing.T) {
	adapter := New()
	ref := adapter.DetailRefFromURL("https://sis001.com/forum/viewthread.php?tid=9655445&extra=&authorid=12343552&page=5")
	if ref.SourceID != "9655445" {
		t.Fatalf("unexpected source id: %#v", ref)
	}
	if ref.SourceURL != "https://sis001.com/forum/viewthread.php?tid=9655445&authorid=12343552&page=1" {
		t.Fatalf("authorid view lost: %q", ref.SourceURL)
	}
	if authorID := adapter.ExtractAuthorID(ref.SourceURL); authorID != "12343552" {
		t.Fatalf("unexpected author id: %q", authorID)
	}
	plain := adapter.DetailRefFromURL("https://sis001.com/forum/thread-9655445-1-1.html")
	if plain.SourceURL != "https://sis001.com/forum/thread-9655445-1-1.html" {
		t.Fatalf("unexpected plain ref: %q", plain.SourceURL)
	}
}

func TestNextThreadPageURLKeepsAuthorID(t *testing.T) {
	adapter := New()
	html := `<html><body><a class="nxt" href="viewthread.php?tid=9655445&amp;authorid=12343552&amp;page=2">下一页</a></body></html>`
	next, err := adapter.NextThreadPageURL(html,
		"https://sis001.com/forum/viewthread.php?tid=9655445&authorid=12343552&page=1", "9655445")
	if err != nil {
		t.Fatalf("next thread page: %v", err)
	}
	if next != "https://sis001.com/forum/viewthread.php?tid=9655445&authorid=12343552&page=2" {
		t.Fatalf("authorid view lost on pagination: %q", next)
	}
}

func TestNodeAuthorHandlesPostWrapperTemplate(t *testing.T) {
	adapter := New()
	doc, err := goquery.NewDocumentFromReader(strings.NewReader(`
		<div id="post_101">
		  <table>
		    <tr>
		      <td class="postauthor"><a href="space-uid-7.html">果冻</a></td>
		      <td class="postcontent"><div id="postmessage_101">正文</div></td>
		    </tr>
		  </table>
		</div>
	`))
	if err != nil {
		t.Fatalf("parse doc: %v", err)
	}
	if got := adapter.NodeAuthor(doc.Find("#postmessage_101").First()); got != "果冻" {
		t.Fatalf("unexpected node author: %q", got)
	}
}

func TestSplitContentByChapterIgnoresNumberedSentences(t *testing.T) {
	adapter := New()
	body := strings.Repeat("这是正文内容。", 40)
	text := "第一章 开始\n\n" + body +
		"\n\n40、41......48、49、50!只见两边屁股已经被抽打的通红,没有一块" +
		"\n\n视频一:还是刚才的角度,只不过这时候妻已经整理好裙子,手包还是放在双腿" +
		"\n\n第二章 继续\n\n" + body
	chapters := adapter.SplitContentByChapter(text)
	if len(chapters) != 2 {
		t.Fatalf("expected 2 chapters, got %d: %#v", len(chapters), chapterTitles(chapters))
	}
}

func TestSplitContentByChapterSkipsSectionMarkerFromTocRules(t *testing.T) {
	adapter := New()
	request := map[string]any{
		"_rule_loader": func(_ context.Context, ruleType string) ([]map[string]any, error) {
			if ruleType == "toc" {
				return []map[string]any{{
					"enable": true,
					"name":   "目录",
					"rule":   `^(?:序章|正文(?!完|结)|第[0-9零一二两三四五六七八九十百千万]{1,6}[章]).{0,30}$`,
				}}, nil
			}
			return nil, nil
		},
	}
	if err := adapter.RefreshRules(context.Background(), request); err != nil {
		t.Fatalf("refresh rules: %v", err)
	}
	body := strings.Repeat("这是正文内容。", 40)
	text := "第一章 开始\n\n正文:\n\n" + body + "\n\n第二章 继续\n\n" + body
	chapters := adapter.SplitContentByChapter(text)
	if len(chapters) != 2 {
		t.Fatalf("section marker should not split chapters, got %d: %#v", len(chapters), chapterTitles(chapters))
	}
	for _, chapter := range chapters {
		if strings.HasPrefix(chapter.Title, "正文") {
			t.Fatalf("section marker became a chapter title: %#v", chapterTitles(chapters))
		}
	}
}

func chapterTitles(chapters []SplitChapter) []string {
	titles := make([]string, 0, len(chapters))
	for _, chapter := range chapters {
		titles = append(titles, chapter.Title)
	}
	return titles
}

func TestSplitContentByChapterKeepsSingleThreadChapter(t *testing.T) {
	adapter := New()
	body := strings.Repeat("这是正文内容。", 40)
	text := "第七十九章 杨柳的小窝\n\n" + body + "\n\n(第七十九章完,请期待第八十章《卖处和奶妈》。)"
	if chapters := adapter.SplitContentByChapter(text); len(chapters) != 0 {
		t.Fatalf("single chapter thread should not split, got %#v", chapterTitles(chapters))
	}
}

func TestSplitContentByChapterFallsBackToNumberedHeadings(t *testing.T) {
	adapter := New()
	body := strings.Repeat("这是正文内容。", 40)
	text := "1. 开始\n\n" + body + "\n\n2. 继续\n\n" + body
	chapters := adapter.SplitContentByChapter(text)
	if len(chapters) != 2 {
		t.Fatalf("expected numbered headings to split, got %#v", chapterTitles(chapters))
	}
}

func TestSplitContentByChapterSupportsPrefixedHeadings(t *testing.T) {
	adapter := New()
	body := strings.Repeat("这是正文内容。", 40)
	text := "初入第一章：冒险开始\n\n" + body +
		"\n\n初入第三章：收复小拉达\n\n" + body +
		"\n\n奴隶路第十二章：男奴凯西\n\n" + body
	chapters := adapter.SplitContentByChapter(text)
	if len(chapters) != 3 {
		t.Fatalf("expected 3 chapters, got %d: %#v", len(chapters), chapterTitles(chapters))
	}
	wantNo := []int{1, 3, 12}
	for i, want := range wantNo {
		if chapters[i].SourceChapterNo != want {
			t.Fatalf("chapter %d sourceNo=%d, want %d (%#v)", i, chapters[i].SourceChapterNo, want, chapterTitles(chapters))
		}
	}
}

func TestArticleTitleFromThreadTitleIgnoresChapterRangeBracket(t *testing.T) {
	adapter := New()
	cases := map[string]string{
		"[转帖最全] 【重生之红色纨绔】【1--450】作者：白沙烟": "重生之红色纨绔",
		"【重生之红色纨绔】【1-450】":               "重生之红色纨绔",
		"【重生之红色纨绔】（1～450）":               "重生之红色纨绔",
		"【重生之红色纨绔】【1--450全】":             "重生之红色纨绔",
	}
	for input, want := range cases {
		if got := adapter.ArticleTitleFromThreadTitle(input); got != want {
			t.Fatalf("title %q => %q, want %q", input, got, want)
		}
	}
}

func TestCleanChapterTitleAndPlausibleLine(t *testing.T) {
	adapter := New()
	if got := adapter.CleanChapterTitle("奴隶路第十五章：月见山文 /双方斗心"); got != "奴隶路第十五章：月见山" {
		t.Fatalf("author suffix not stripped: %q", got)
	}
	if got := adapter.CleanChapterTitle("第180章你想不负责？"); got != "第180章你想不负责？" {
		t.Fatalf("question mark title changed: %q", got)
	}
	if adapter.IsPlausibleChapterLine("四、五个小球从网眼中爆炸,几股轻烟让女诸葛根本只从躲避。") {
		t.Fatal("body sentence should not be a chapter line")
	}
	if adapter.IsPlausibleChapterLine("==========================================") {
		t.Fatal("divider should not be a chapter line")
	}
	if !adapter.IsPlausibleChapterLine("第180章你想不负责？") {
		t.Fatal("normal chapter line rejected")
	}
}

func TestSplitContentByChapterIgnoresBodySentencesWithNumbers(t *testing.T) {
	adapter := New()
	body := strings.Repeat("这是正文内容。", 40)
	text := "第一章 开始\n\n" + body +
		"\n\n四、五个小球从网眼中爆炸,几股轻烟让女诸葛根本只从躲避。" +
		"\n\n第二章 继续\n\n" + body
	chapters := adapter.SplitContentByChapter(text)
	if len(chapters) != 2 {
		t.Fatalf("expected 2 chapters, got %d: %#v", len(chapters), chapterTitles(chapters))
	}
}

func TestWeakArticleTitleDetection(t *testing.T) {
	adapter := New()
	for _, weak := range []string{"1-300", "1--450", "12月13日更新至完本", "更新至15章", "2026年10月1日"} {
		if !adapter.IsWeakArticleTitle(weak) {
			t.Fatalf("expected weak title: %q", weak)
		}
	}
	for _, strong := range []string{"重生之红色纨绔", "狙击妈妈", "《官路风流》色改版"} {
		if adapter.IsWeakArticleTitle(strong) {
			t.Fatalf("unexpected weak title: %q", strong)
		}
	}
	if got := adapter.TitleFromContent("重生之红色纨绔\n\n这是正文。"); got != "重生之红色纨绔" {
		t.Fatalf("unexpected derived title: %q", got)
	}
	if got := adapter.TitleFromContent("这是正文内容。这是正文内容。"); got != "" {
		t.Fatalf("should not derive title from body: %q", got)
	}
}

func firstRunesForTest(value string, limit int) string {
	runes := []rune(value)
	if len(runes) > limit {
		runes = runes[:limit]
	}
	return string(runes)
}

func TestExtractDetailRefsHomePageKeepsNormalTopics(t *testing.T) {
	adapter := New()
	rawHTML := `<html><body>
	<table summary="forum_322" id="forum_322">
	  <thead class="separation"><tr><td></td><td></td><td colspan="4"><font color="Green"><b>推荐主题</b></font></td></tr></thead>
	  <tbody id="stickthread_12570001"><tr>
	    <td class="folder"></td><td class="icon"></td>
	    <td class="subject"><span id="thread_12570001"><a href="thread-12570001-1-1.html">【推荐书】第1章</a></span></td>
	    <td class="author"><cite><a href="space-uid-1.html">作者A</a></cite><em>2026-10-1 10:00</em></td>
	    <td class="lastpost"><em><a href="redirect.php?tid=12570001">2026-10-2 11:00</a></em></td>
	  </tr></tbody>
	  <thead class="separation"><tr><td></td><td></td><td colspan="4"><font color="Green"><b>版块主题</b></font></td></tr></thead>
	  <tbody id="normalthread_12570002"><tr>
	    <td class="folder"></td><td class="icon"></td>
	    <td class="subject"><span id="thread_12570002"><a href="thread-12570002-1-1.html">【普通书】第2章</a></span></td>
	    <td class="author"><cite><a href="space-uid-2.html">作者B</a></cite><em>2026-10-1 12:00</em></td>
	    <td class="lastpost"><em><a href="redirect.php?tid=12570002">2026-10-3 09:00</a></em></td>
	  </tr></tbody>
	</table>
	</body></html>`
	refs, err := adapter.ExtractDetailRefs(rawHTML, "https://sis001.com/forum/forum-322-1.html", map[string]any{"scope": map[string]any{"filters": map[string]any{}}})
	if err != nil {
		t.Fatalf("extract: %v", err)
	}
	if len(refs) != 2 || refs[0].SourceID != "12570001" || refs[1].SourceID != "12570002" {
		t.Fatalf("unexpected refs: %#v", refs)
	}
}

func TestPaginationSurvivesMalformedHref(t *testing.T) {
	adapter := New()
	page := `<html><body>
	  <a href="misc.php?x=1&#10;">bad link</a>
	  <a href="thread-1-2-1.html">2</a>
	  <a class="nxt" href="thread-1-3-1.html">下一页</a>
	</body></html>`
	next, err := adapter.NextThreadPageURL(page, "https://sis001.com/forum/thread-1-1-1.html", "1")
	if err != nil {
		t.Fatalf("next page: %v", err)
	}
	if next != "https://sis001.com/forum/thread-1-2-1.html" && next != "https://sis001.com/forum/thread-1-3-1.html" {
		t.Fatalf("unexpected next url: %q", next)
	}
	if tid, pageNo := adapter.ExtractThreadPageParts("http://[::1]:namedport/x"); tid != "" || pageNo != 0 {
		t.Fatalf("unexpected parts: %q %d", tid, pageNo)
	}
	if adapter.IsThreadURL("http://[::1]:namedport/%zz") {
		t.Fatal("malformed url should not be a thread url")
	}
}

// storyFloorText 生成一段“像正文”的楼层文本：多段、够长、不含回复用语。
func storyFloorText(paragraphs, times int) string {
	paragraph := strings.Repeat("这是正文内容。", times)
	parts := make([]string, 0, paragraphs)
	for i := 0; i < paragraphs; i++ {
		parts = append(parts, paragraph)
	}
	return strings.Join(parts, "\n\n")
}

func postTableHTML(uid, author, content string) string {
	return `<table><tr><td class="postauthor"><a href="space-uid-` + uid + `.html">` + author + `</a></td>` +
		`<td><div id="postmessage_` + uid + `">` + content + `</div></td></tr></table>`
}

// 书名前缀式章节行（thread-9264278）：标题不以「第」开头，靠书名 + 第N章 识别。
func TestNormalizeForumContentTextKeepsBookTitlePrefixedHeading(t *testing.T) {
	adapter := New()
	text := adapter.NormalizeForumContentText(`我的姐姐是美女-I正第001章-~小无赖~正
　　父母都离开了人世，这个世界上，又多了一对相依为命的姐弟。`)
	if !strings.Contains(text, "第001章-~小无赖~正\n\n父母都离开了人世") {
		t.Fatalf("prefixed heading should stay its own paragraph: %q", text)
	}
}

func TestSplitContentByChapterHandlesBookTitlePrefixedHeadings(t *testing.T) {
	adapter := New()
	body := strings.Repeat("这是正文内容。", 40)
	text := "我的姐姐是美女-I正第001章-~小无赖~正\n\n" + body +
		"\n\n我的姐姐是美女-I正第002章-~美丽~正\n\n" + body +
		"\n\n我的姐姐是美女-I正第010章-~一日夫妻百日恩?~正\n\n" + body
	chapters := adapter.SplitContentByChapter(text)
	if len(chapters) != 3 {
		t.Fatalf("expected 3 chapters, got %d: %#v", len(chapters), chapterTitles(chapters))
	}
	wantNo := []int{1, 2, 10}
	for i, want := range wantNo {
		if chapters[i].SourceChapterNo != want {
			t.Fatalf("chapter %d sourceNo=%d, want %d (%#v)", i, chapters[i].SourceChapterNo, want, chapterTitles(chapters))
		}
	}
}

// 整条链路：标题被软换行合并后也要能切章（thread-9264278 的 324 万字 → 4 章）。
func TestBuildChaptersFromContentSplitsPrefixedHeadingsAfterNormalize(t *testing.T) {
	adapter := New()
	body := strings.Repeat("这是正文内容。", 40)
	raw := "我的姐姐是美女-I正第001章-~小无赖~正\n　　父母都离开了人世。" +
		"\n\n" + body +
		"\n\n我的姐姐是美女-I正第002章-~美丽~正\n　　我想说，如果你是个男生。" +
		"\n\n" + body
	contentText := adapter.NormalizeForumContentText(raw)
	built, _ := adapter.BuildChaptersFromContent(model.DetailRef{SiteCode: SiteCode, SourceID: "9264278", SourceURL: "https://sis001.com/forum/thread-9264278-1-1.html"},
		"我的姐姐是美女", "很Q的电鱼", contentText)
	if len(built) != 2 {
		t.Fatalf("expected 2 chapters, got %d: %#v", len(built), chapterTitlesOf(built))
	}
}

// 楼主只发开头、后续章节由别的会员分楼接力：整页没有楼主楼层时不再整页丢弃。
func TestPickBodyNodesKeepsRelayFloorsWhenThreadAuthorMissing(t *testing.T) {
	adapter := New()
	story := storyFloorText(10, 120)
	page := `<html><body>` +
		postTableHTML("2", "接力者", story) +
		postTableHTML("3", "接力者二", story) +
		`</body></html>`
	doc, err := goquery.NewDocumentFromReader(strings.NewReader(page))
	if err != nil {
		t.Fatalf("parse doc: %v", err)
	}
	selected := adapter.PickBodyNodes(doc.Selection, doc.Find("div[id^='postmessage_']"), "楼主", false)
	if ids := selectionIDs(selected); strings.Join(ids, ",") != "postmessage_2,postmessage_3" {
		t.Fatalf("relay floors should be kept, got %#v", ids)
	}
}

// 短楼层只要带章节行，也算接力正文（thread-11518015 的 34k 字楼层就是这样）。
func TestPickBodyNodesKeepsRelayFloorWithChapterHeading(t *testing.T) {
	adapter := New()
	floor := "第94章：李强的复仇\n\n" + strings.Repeat("这是正文内容。", 200)
	page := `<html><body>` + postTableHTML("2", "接力者", floor) + `</body></html>`
	doc, err := goquery.NewDocumentFromReader(strings.NewReader(page))
	if err != nil {
		t.Fatalf("parse doc: %v", err)
	}
	selected := adapter.PickBodyNodes(doc.Selection, doc.Find("div[id^='postmessage_']"), "楼主", false)
	if ids := selectionIDs(selected); strings.Join(ids, ",") != "postmessage_2" {
		t.Fatalf("floor with chapter heading should be kept, got %#v", ids)
	}
}

// 纯评论页仍然整页丢弃：够 1000 字但没有章节行、段落又少。
func TestPickBodyNodesDropsCommentOnlyPage(t *testing.T) {
	adapter := New()
	comment := strings.Repeat("感谢分享，写得太好了。", 120)
	page := `<html><body>` + postTableHTML("2", "读者甲", comment) + `</body></html>`
	doc, err := goquery.NewDocumentFromReader(strings.NewReader(page))
	if err != nil {
		t.Fatalf("parse doc: %v", err)
	}
	selected := adapter.PickBodyNodes(doc.Selection, doc.Find("div[id^='postmessage_']"), "楼主", false)
	if ids := selectionIDs(selected); len(ids) != 0 {
		t.Fatalf("comment page should be dropped, got %#v", ids)
	}
}

// 本页有楼主楼层，但接力正文体量明显更大时，一起收进来（thread-764646 第 1 页）。
func TestPickBodyNodesAppendsRelayFloorsWhenTheyDominate(t *testing.T) {
	adapter := New()
	owned := storyFloorText(6, 60)
	relay := storyFloorText(10, 120)
	page := `<html><body>` +
		postTableHTML("1", "楼主", owned) +
		postTableHTML("2", "接力者", relay) +
		postTableHTML("3", "接力者二", relay) +
		postTableHTML("4", "接力者三", relay) +
		`</body></html>`
	doc, err := goquery.NewDocumentFromReader(strings.NewReader(page))
	if err != nil {
		t.Fatalf("parse doc: %v", err)
	}
	selected := adapter.PickBodyNodes(doc.Selection, doc.Find("div[id^='postmessage_']"), "楼主", false)
	want := "postmessage_1,postmessage_2,postmessage_3,postmessage_4"
	if ids := selectionIDs(selected); strings.Join(ids, ",") != want {
		t.Fatalf("relay floors should be appended in order, got %#v", ids)
	}
}

// 楼主楼层足够多时，页里的长评论不能混进正文。
func TestPickBodyNodesIgnoresCommentsWhenThreadAuthorFloorsAreEnough(t *testing.T) {
	adapter := New()
	owned := storyFloorText(10, 120)
	comment := strings.Repeat("这话说得不错。", 1500) // 够长但只有 1 段
	page := `<html><body>` +
		postTableHTML("1", "楼主", owned) +
		postTableHTML("2", "读者甲", comment) +
		`</body></html>`
	doc, err := goquery.NewDocumentFromReader(strings.NewReader(page))
	if err != nil {
		t.Fatalf("parse doc: %v", err)
	}
	selected := adapter.PickBodyNodes(doc.Selection, doc.Find("div[id^='postmessage_']"), "楼主", false)
	if ids := selectionIDs(selected); strings.Join(ids, ",") != "postmessage_1" {
		t.Fatalf("long comment should not join the article, got %#v", ids)
	}
}

// 端到端：ExtractDetailPageParts 在“楼主开头 + 别人接力”的页上要收齐两边。
func TestExtractDetailPagePartsKeepsRelayChapterFloors(t *testing.T) {
	adapter := New()
	intro := "白玫瑰一之核弹风波第一集：接受任务\n\n" + strings.Repeat("这是楼主开头。", 300)
	relay := storyFloorText(10, 120)
	page := `<html><head><title>【白玫瑰】作者：不详 - 长篇收藏区 - SiS001! Board</title></head><body>` +
		postTableHTML("1", "楼主", intro) +
		postTableHTML("2", "接力者", relay) +
		postTableHTML("3", "接力者二", relay) +
		postTableHTML("4", "接力者三", relay) +
		`</body></html>`

	_, _, parts, err := adapter.ExtractDetailPageParts(page, "楼主")
	if err != nil {
		t.Fatalf("extract parts: %v", err)
	}
	if len(parts) != 4 {
		t.Fatalf("expected thread author floor plus relay floors, got %d", len(parts))
	}
	if !strings.Contains(parts[0], "这是楼主开头") || !strings.Contains(parts[1], "这是正文内容") {
		t.Fatalf("unexpected selected floors: %.60s / %.60s", parts[0], parts[1])
	}
}

// 章节标题以书名开头时剥掉书名（thread-9264278 的 `我的姐姐是美女-I正第001章-~小无赖~正`）。
func TestStripBookTitlePrefix(t *testing.T) {
	adapter := New()
	cases := []struct {
		title    string
		book     string
		expected string
	}{
		{"我的姐姐是美女-I正第001章-~小无赖~正", "我的姐姐是美女", "第001章-~小无赖~正"},
		{"奴隶路第十五章：月见山", "奴隶路", "第十五章：月见山"},
		{"某书第三章", "某书", "第三章"},
		{"第3章 与书名无关", "某书", "第3章 与书名无关"},
		{"某书：番外篇", "某书", "某书：番外篇"},                          // 书名后面不是章号，不剥
		{"我的姐姐是美女，第三章讲的是这个", "我的姐姐是美女", "我的姐姐是美女，第三章讲的是这个"}, // 句读后才是章号，是正文
	}
	for _, c := range cases {
		if got := adapter.StripBookTitlePrefix(c.title, c.book); got != c.expected {
			t.Errorf("StripBookTitlePrefix(%q, %q) = %q, want %q", c.title, c.book, got, c.expected)
		}
	}
}

// 抓取链路：带书名前缀的章节行切出来的章名不再重复书名。
func TestBuildChaptersFromContentStripsBookTitlePrefix(t *testing.T) {
	adapter := New()
	ref := model.DetailRef{SiteCode: SiteCode, SourceID: "9264278", SourceURL: "https://sis001.com/forum/thread-9264278-1-1.html"}
	body := strings.Repeat("这是正文内容。", 40)
	content := "我的姐姐是美女-I正第001章-~小无赖~正\n\n" + body +
		"\n\n我的姐姐是美女-I正第002章-~美丽~正\n\n" + body + "第二章独有的一句。"
	chapters, _ := adapter.BuildChaptersFromContent(ref, "【我的姐姐是美女】（1-3部+外篇）作者：天下第二", "很Q的电鱼", content)
	if len(chapters) != 2 {
		t.Fatalf("expected 2 chapters, got %d: %v", len(chapters), chapterTitlesOf(chapters))
	}
	want := []string{"第001章-~小无赖~正", "第002章-~美丽~正"}
	for index, expected := range want {
		if chapters[index].Title != expected {
			t.Errorf("第 %d 章标题 = %q, want %q", index+1, chapters[index].Title, expected)
		}
		if strings.HasPrefix(chapters[index].Title, "我的姐姐是美女") {
			t.Errorf("章名仍带书名前缀: %q", chapters[index].Title)
		}
	}
}

// 批量重爬：filters.startUrls 在一个任务里展开成多条 ref，不逐条抓列表页。
func TestBuildListURLsExpandsBatchThreadURLs(t *testing.T) {
	adapter := New()
	request := map[string]any{
		"taskType": "CRAWL_DETAIL",
		"scope": map[string]any{
			"startUrl": "https://sis001.com/forum/index.php",
			"filters": map[string]any{"startUrls": []any{
				"https://sis001.com/forum/thread-11518015-1-1.html",
				"https://sis001.com/forum/thread-764646-1-1.html",
				"https://sis001.com/forum/thread-11518015-1-1.html",
				"not-a-thread",
			}},
		},
	}
	urls, err := adapter.BuildListURLs(request)
	if err != nil {
		t.Fatalf("build list urls: %v", err)
	}
	if len(urls) != 1 || urls[0] != batchListURL {
		t.Fatalf("batch task should return the sentinel url, got %#v", urls)
	}
	refs, err := adapter.DiscoverDetails(context.Background(), nil, urls[0], request)
	if err != nil {
		t.Fatalf("discover: %v", err)
	}
	if len(refs) != 2 || refs[0].SourceID != "11518015" || refs[1].SourceID != "764646" {
		t.Fatalf("unexpected batch refs: %#v", refs)
	}
}

// 重爬/批量刷新没有列表页，版块信息要从帖子页面包屑里补回来，否则保存时会被清空。
func TestParseSingleDetailHTMLFillsForumFromPage(t *testing.T) {
	adapter := New()
	page := `<html><body>
	  <div class="bm"><a href="forum-334-1.html">长篇收藏区</a> &gt; <a href="thread-1-1-1.html">标题</a></div>
	  <h1 id="thread_subject">【书名】第1章</h1>
	  <div id="postmessage_1">` + strings.Repeat("这是正文内容。", 200) + `</div>
	</body></html>`
	ref := model.DetailRef{SiteCode: SiteCode, SourceID: "1", SourceURL: "https://sis001.com/forum/thread-1-1-1.html"}
	articles, err := adapter.ParseSingleDetailHTML(ref, page, nil)
	if err != nil {
		t.Fatalf("parse: %v", err)
	}
	if len(articles) != 1 {
		t.Fatalf("expected one article, got %d", len(articles))
	}
	if articles[0].ForumID != "334" || articles[0].ForumName != "长篇收藏区" || articles[0].Category != "长篇收藏区" {
		t.Fatalf("forum not restored: %#v", articles[0])
	}
}

// 站点偶尔返回「只有 1 个楼层的旧缓存页」，要能识别并重试出完整页面。
func TestFetchDetailWithRetrySkipsStalePage(t *testing.T) {
	stale := `<div id="postmessage_1">a</div>`
	full := `<div id="postmessage_1">a</div><div id="postmessage_2">b</div><div id="postmessage_3">c</div>`
	calls := 0
	body, err := (&Adapter{}).fetchDetailWithRetry("https://sis001.com/forum/thread-1-1-1.html", func(target string) (string, error) {
		calls++
		if calls == 1 {
			return stale, nil
		}
		if !strings.Contains(target, "_=") {
			t.Errorf("retry should bust cache: %s", target)
		}
		return full, nil
	})
	if err != nil {
		t.Fatalf("retry: %v", err)
	}
	if body != full || calls != 2 {
		t.Fatalf("expected full page on second attempt, calls=%d body=%q", calls, body)
	}
}

func TestFetchDetailWithRetryKeepsBestWhenAlwaysStale(t *testing.T) {
	stale := `<div id="postmessage_1">a</div>`
	calls := 0
	body, err := (&Adapter{}).fetchDetailWithRetry("https://sis001.com/forum/thread-1-1-1.html", func(string) (string, error) {
		calls++
		return stale, nil
	})
	if err != nil || body != stale || calls != detailFetchAttempts {
		t.Fatalf("expected best-effort result, calls=%d err=%v", calls, err)
	}
}

func TestCountThreadPostsDedupesNestedIDs(t *testing.T) {
	page := `<div id="postmessage_11"></div><div id="postmessage_11"></div><div id="postmessage_22"></div>`
	if got := countThreadPosts(page); got != 2 {
		t.Fatalf("expected 2 posts, got %d", got)
	}
}

// 多人合集帖：楼主自己也有很长的楼层（如 thread-10042417 楼主 1 层 7 万字），
// 其他作者接力写的章节同样要收，不能因为楼主楼层够多就短路。
func TestPickBodyNodesAppendsRelayEvenWhenThreadAuthorFloorIsLong(t *testing.T) {
	adapter := New()
	ownedFloor := storyFloorText(10, 120)
	relayFloor := storyFloorText(10, 120)
	page := `<html><body>` +
		postTableHTML("1", "楼主", ownedFloor) +
		postTableHTML("2", "楼主", ownedFloor) +
		postTableHTML("3", "楼主", ownedFloor) +
		postTableHTML("4", "甲", relayFloor) +
		postTableHTML("5", "乙", relayFloor) +
		postTableHTML("6", "丙", relayFloor) +
		postTableHTML("7", "丁", relayFloor) +
		postTableHTML("8", "戊", relayFloor) +
		postTableHTML("9", "己", relayFloor) +
		postTableHTML("10", "庚", relayFloor) +
		`</body></html>`
	doc, err := goquery.NewDocumentFromReader(strings.NewReader(page))
	if err != nil {
		t.Fatalf("parse doc: %v", err)
	}
	selected := adapter.PickBodyNodes(doc.Selection, doc.Find("div[id^='postmessage_']"), "楼主", false)
	if ids := selectionIDs(selected); len(ids) != 10 {
		t.Fatalf("expected thread author + relay floors, got %d: %#v", len(ids), ids)
	}
}
