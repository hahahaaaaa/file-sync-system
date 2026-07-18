package sis001

import (
	"context"
	"crypto/sha1"
	"encoding/hex"
	"fmt"
	"html"
	"net/url"
	"regexp"
	"sort"
	"strconv"
	"strings"
	"unicode"

	"github.com/PuerkitoBio/goquery"
	"github.com/playwright-community/playwright-go"

	"file-sync-system/crawler-worker-go/internal/model"
	"file-sync-system/crawler-worker-go/internal/rules"
	htmltext "file-sync-system/crawler-worker-go/internal/text"
	"file-sync-system/crawler-worker-go/internal/timeutil"
	"file-sync-system/crawler-worker-go/internal/verification"
)

const (
	SiteCode = "sis001"
	BaseURL  = "https://sis001.com/forum"
)

type Adapter struct {
	replaceRules []rules.ReplaceRule
	tocRules     []rules.TocRule
}

type SplitChapter struct {
	ChapterNo       int
	SourceChapterNo int
	SequenceNo      int
	Title           string
	ContentText     string
	ContentHTML     string
}

type detailPage struct {
	URL     string
	RawHTML string
}

type groupedChapterSource struct {
	Ref     model.DetailRef
	Article model.Article
}

var allowedForums = map[string]string{
	"322": "文学作者区",
	"383": "原创人生区",
	"334": "长篇收藏区",
}

var recommendedForums = map[string]bool{
	"322": true,
	"383": true,
}

var noiseTags = map[string]bool{
	"作者": true, "其他作者": true, "幻想3000": true, "sse": true, "fr33": true,
	"菁提之王": true, "淋浴堂": true, "黑落骑士": true, "黑落騎士": true,
	"weilehaowan": true, "逛大臣": true, "原创全本": true, "原創全本": true,
	"转帖最全": true, "轉帖最全": true, "全": true, "全本": true,
	"未删节全": true, "未刪節全": true, "三部曲全": true, "两卷全": true,
}

var (
	threadIDRe               = regexp.MustCompile(`thread-(\d+)-`)
	forumIDRe                = regexp.MustCompile(`forum-(\d+)-`)
	forumPageRe              = regexp.MustCompile(`forum-(\d+)-(\d+)\.html`)
	threadPageRe             = regexp.MustCompile(`thread-(\d+)-(\d+)-\d+\.html`)
	maxPageRe                = regexp.MustCompile(`(?i)maxpage\s*=\s*(\d+)`)
	chapterMarkerRe          = regexp.MustCompile(`第\s*([0-9０-９零〇一二两兩三四五六七八九十百千万]+)\s*[章节卷部回集篇]|([0-9０-９]+)\s*(?:[-~～至到]\s*[0-9０-９]+)?\s*[章节卷部回集篇]|(序章|引子|楔子|番外|后记|後記|完结|完結)`)
	leadingNumberRe          = regexp.MustCompile(`^[\s:：,，\-_—、|/]*([0-9０-９零〇一二两兩三四五六七八九十百千万]+)(?:\s*[-~～至到]\s*[0-9０-９零〇一二两兩三四五六七八九十百千万]+)?(?:$|[\s（(:：,，\-_—、|/])`)
	parenthesizedNumberRe    = regexp.MustCompile(`[（(]\s*([0-9０-９零〇一二两兩三四五六七八九十百千万]+)(?:$|[\s:：,，\-_—、|/）)])`)
	partRe                   = regexp.MustCompile(`[（(]\s*(上|中|下)\s*[）)]`)
	trailingRangeRe          = regexp.MustCompile(`[\s　]*[（(]\s*[0-9０-９零〇一二两兩三四五六七八九十百千万]+\s*[-~～至到]\s*[0-9０-９零〇一二两兩三四五六七八九十百千万]+\s*[）)]\s*$`)
	authorSuffixRe           = regexp.MustCompile(`\s*作者\s*[:：].*$`)
	authorMetaTokenRe        = regexp.MustCompile(`\s+|UID\s*\d+|文学作者|文學作者|积分\s*\d+|積分\s*\d+|金币\s*\d+|金幣\s*\d+|威望\s*\d+|注册时间|註冊時間|最后登录|最後登錄|个人空间|個人空間|发短消息|發短消息|加为好友|加為好友|当前离线|當前離線`)
	sentenceEndRe            = regexp.MustCompile(`(?:[。！？!?]|\.{1,3})["'”’」』）)\]]*$`)
	dividerLineRe            = regexp.MustCompile(`^[\s*＊※=\-_—―─━~～]{6,}$`)
	numericHeadingRe         = regexp.MustCompile(`^[\s　]*(?:[（(]\s*[0-9０-９零〇一二两兩三四五六七八九十百千万]+\s*[）)]\s*[\p{Han}A-Za-z0-9《》【】（）()·:：、，,.\-_—\s]{1,80}|[0-9０-９]{1,4}\s*[.．、]\s*[\p{Han}A-Za-z0-9].{0,80})$`)
	chapterHeadingRe         = regexp.MustCompile(`^[【\[(（]?\s*(?:第[\p{Han}0-9]+[章节卷部回集篇]|序章|楔子|番外|后记|完结|未完待续)`)
	starHeadingRe            = regexp.MustCompile(`^[☆★✦✧].{1,60}$`)
	titleNumberColonRe       = regexp.MustCompile(`^[\p{Han}A-Za-z0-9《》【】（）()·]{1,30}[〇零一二两三四五六七八九十百千万\d]{1,8}\s*[:：]\s*.{1,80}$`)
	ratingMarkerRe           = regexp.MustCompile(`(?:本帖最近评分记录|最近评分记录)`)
	ratingTimestampRe        = regexp.MustCompile(`^\d{4}-\d{1,2}-\d{1,2}\s+\d{1,2}:\d{2}`)
	ratingActorRe            = regexp.MustCompile(`^[A-Za-z0-9_]{3,30}$`)
	ratingRewardLineRe       = regexp.MustCompile(`(?:原创光荣|原創光榮|造福淫民|(?:原创|原創|金币|金幣|威望)\s*\+?\d+)`)
	relatedTopicRe           = regexp.MustCompile(`^(?:搜索更多相关主题的帖子|作者的其他主题)\s*[:：]`)
	moderatorNoiseStartRe    = regexp.MustCompile(`(?:^版主提醒|^版主评[语語]|^阅读文章前[,，]?请点击|^阅读文章后[,，]?希望在回复那里|^认真回复交流|^详情请参照|^字数\s*[:：]|^\[\s*本帖最后由|^本帖最后由|^\d{4}-\d{1,2}-\d{1,2}\s+\d{1,2}:\d{2})`)
	moderatorNoiseContinueRe = regexp.MustCompile(`(?:欢迎来到色城作者区观光|给作者点赞|支持作者|支持楼主|原创光荣|造福淫民|奖励丰厚|升级更快|右边的小手|小手图标|心得感受|创作的动力|色城置顶贴|色城置顶帖|金币\s*\+?\d+|威望\s*\+?\d+)`)
	authorProfileStartRe     = regexp.MustCompile(`^(?:作者|樓主|楼主)\s*[:：]\s*.{1,80}$`)
	authorProfileNoiseRe     = regexp.MustCompile(`^(?:作者\s*[:：]?\s*)?.{0,80}?(?:UID\s*\d+|文学作者|文學作者|积分\s*\d+|積分\s*\d+|金币\s*\d+|金幣\s*\d+|威望\s*\d+|注册时间\s+\d{4}-\d{1,2}-\d{1,2}|註冊時間\s+\d{4}-\d{1,2}-\d{1,2}|最后登录\s+\d{4}-\d{1,2}-\d{1,2}|最後登錄\s+\d{4}-\d{1,2}-\d{1,2}|个人空间|個人空間|发短消息|發短消息|加为好友|加為好友|当前离线|當前離線)`)
	forumNoticeRe            = regexp.MustCompile(`(?:\[?\s*版[务務]\s*\]?|公告|晋升|版规|版規|工资帖|工資帖|申请帖|申請帖|处罚公示|處罰公示|总办公室|總辦公室)`)
	symbolMeaningRe          = regexp.MustCompile(`[\p{L}\p{N}\p{Han}]+`)
)

func New() *Adapter {
	return &Adapter{}
}

func (a *Adapter) SiteCode() string { return SiteCode }

func (a *Adapter) AllowedDomains() []string { return []string{"sis001.com"} }

func (a *Adapter) NormalContentSelectors() []string {
	return []string{"table[id^='threadlist']", ".postmessage", ".t_f", "#threadlist", "#postlist"}
}

func (a *Adapter) RefreshRules(ctx context.Context, request map[string]any) error {
	loader, ok := request["_rule_loader"].(func(context.Context, string) ([]map[string]any, error))
	if !ok {
		return nil
	}
	replaceItems, err := loader(ctx, "replace")
	if err != nil {
		return err
	}
	if len(replaceItems) > 0 {
		a.replaceRules = rules.ParseReplaceRules(replaceItems)
	}
	tocItems, err := loader(ctx, "toc")
	if err != nil {
		return err
	}
	if len(tocItems) > 0 {
		a.tocRules = rules.ParseTocRules(tocItems)
	}
	return nil
}

func (a *Adapter) BuildListURLs(request map[string]any) ([]string, error) {
	scope := mapValue(request, "scope")
	filters := mapValue(scope, "filters")
	startURL := stringValue(scope, "startUrl")
	if startURL != "" && (a.isDetailTask(request) || a.IsThreadURL(startURL)) {
		return []string{a.NormalizeURL(startURL)}, nil
	}
	forumIDs := stringSliceValue(filters, "forumIds")
	if len(forumIDs) == 0 {
		forumIDs = []string{"322", "383", "334"}
	}
	maxPages := a.RequestedMaxPages(request)
	if a.FetchAllListPages(request) {
		maxPages = 1
	}
	urls := make([]string, 0)
	for _, fid := range forumIDs {
		if _, ok := allowedForums[fid]; !ok {
			continue
		}
		for pageNo := 1; pageNo <= max(1, maxPages); pageNo++ {
			urls = append(urls, fmt.Sprintf("%s/forum-%s-%d.html", BaseURL, fid, pageNo))
		}
	}
	if len(urls) == 0 {
		return nil, fmt.Errorf("SIS001 forumIds must be one of 322, 383, 334")
	}
	return urls, nil
}

func (a *Adapter) DiscoverDetails(ctx context.Context, page playwright.Page, currentURL string, request map[string]any) ([]model.DetailRef, error) {
	if a.IsThreadURL(currentURL) {
		ref := a.DetailRefFromURL(currentURL)
		if ref.SourceID == "" {
			return nil, nil
		}
		return []model.DetailRef{ref}, nil
	}
	if _, err := page.Goto(currentURL, playwright.PageGotoOptions{WaitUntil: playwright.WaitUntilStateDomcontentloaded}); err != nil {
		return nil, err
	}
	readyPage, err := a.EnsurePageReady(ctx, page, currentURL, request)
	if err != nil {
		return nil, err
	}
	page = readyPage
	select {
	case <-ctx.Done():
		return nil, ctx.Err()
	default:
	}
	rawHTML, err := page.Content()
	if err != nil {
		return nil, err
	}
	return a.ExtractDetailRefs(rawHTML, currentURL, request)
}

func (a *Adapter) ParseDetail(ctx context.Context, page playwright.Page, ref model.DetailRef, request map[string]any) ([]model.Article, error) {
	if exists, ok := request["_article_exists"].(func(string, string) (bool, error)); ok {
		found, err := exists(SiteCode, ref.SourceID)
		if err != nil {
			return nil, err
		}
		if found && !a.ShouldRefreshExistingRef(request, ref) {
			return []model.Article{}, nil
		}
	}
	if len(ref.ChapterRefs) > 0 {
		return a.ParseGroupedDetail(ctx, page, ref, request)
	}
	return a.FetchAndParseSingleDetail(ctx, page, ref, request)
}

func (a *Adapter) FetchAndParseSingleDetail(ctx context.Context, page playwright.Page, ref model.DetailRef, request map[string]any) ([]model.Article, error) {
	pages, err := a.FetchDetailPages(ctx, page, ref.SourceURL, ref.SourceID, request)
	if err != nil {
		return nil, err
	}
	return a.ParseSingleDetailPages(ref, pages)
}

func (a *Adapter) FetchDetailPages(ctx context.Context, page playwright.Page, startURL, sourceID string, request map[string]any) ([]detailPage, error) {
	visited := map[string]bool{}
	pages := make([]detailPage, 0)
	currentURL := startURL
	for currentURL != "" && !visited[currentURL] {
		visited[currentURL] = true
		if _, err := page.Goto(currentURL, playwright.PageGotoOptions{WaitUntil: playwright.WaitUntilStateDomcontentloaded}); err != nil {
			return nil, err
		}
		readyPage, err := a.EnsurePageReady(ctx, page, currentURL, request)
		if err != nil {
			return nil, err
		}
		page = readyPage
		select {
		case <-ctx.Done():
			return nil, ctx.Err()
		default:
		}
		rawHTML, err := page.Content()
		if err != nil {
			return nil, err
		}
		pages = append(pages, detailPage{URL: currentURL, RawHTML: rawHTML})
		nextURL, err := a.NextThreadPageURL(rawHTML, currentURL, sourceID)
		if err != nil {
			return nil, err
		}
		currentURL = nextURL
	}
	return pages, nil
}

func (a *Adapter) EnsurePageReady(ctx context.Context, page playwright.Page, url string, request map[string]any) (playwright.Page, error) {
	ensure, ok := request["_ensure_page_ready"].(func(context.Context, playwright.Page, string, []string) (playwright.Page, error))
	if !ok {
		return page, nil
	}
	return ensure(ctx, page, url, a.NormalContentSelectors())
}

func (a *Adapter) ParseGroupedDetail(ctx context.Context, page playwright.Page, ref model.DetailRef, request map[string]any) ([]model.Article, error) {
	sources := make([]groupedChapterSource, 0, len(ref.ChapterRefs))
	for _, chapterRef := range ref.ChapterRefs {
		articles, err := a.FetchAndParseSingleDetail(ctx, page, chapterRef, request)
		if err != nil {
			return nil, err
		}
		if len(articles) == 0 {
			continue
		}
		sources = append(sources, groupedChapterSource{Ref: chapterRef, Article: articles[0]})
	}
	article := a.BuildGroupedArticle(ref, sources)
	if !a.HasMeaningfulContentText(article.ContentText) {
		return []model.Article{}, nil
	}
	return []model.Article{article}, nil
}

func (a *Adapter) ExtractDetailRefs(rawHTML, currentURL string, request map[string]any) ([]model.DetailRef, error) {
	doc, err := goquery.NewDocumentFromReader(strings.NewReader(rawHTML))
	if err != nil {
		return nil, err
	}
	fid := a.ExtractForumID(currentURL)
	pageNo := a.ExtractForumPageNo(currentURL)
	includeSticky := boolValue(mapValue(mapValue(request, "scope"), "filters"), "includeSticky")
	rows := doc.Find("__empty__")
	if recommendedForums[fid] && pageNo == 1 {
		rows = a.RecommendedTopicRows(doc.Selection, fid)
	}
	if rows.Length() == 0 {
		rows = doc.Find("tbody[id^='normalthread_']")
		if includeSticky {
			rows = rows.AddSelection(doc.Find("tbody[id^='stickthread_']"))
		}
		if rows.Length() == 0 {
			rows = doc.Find("tbody[id^='normalthread_'], tbody[id^='stickthread_']")
		}
	}
	refs := make([]model.DetailRef, 0)
	seen := map[string]int{}
	rows.Each(func(_ int, row *goquery.Selection) {
		link := a.ThreadTitleLink(row)
		href := attrValue(link, "href")
		tid := a.ExtractThreadID(href)
		if tid == "" {
			return
		}
		title := htmltext.CleanText(link.Text())
		if a.IsForumNoticeRow(row, title) {
			return
		}
		updatedText := a.ExtractListUpdatedText(row)
		updatedAt := timeutil.ParseListDatetime(updatedText)
		updatedKind := "lastpost"
		if updatedText == "" {
			updatedText = a.ExtractListPublishText(row)
			updatedAt = timeutil.ParseListDatetime(updatedText)
			updatedKind = "published"
		}
		ref := model.DetailRef{
			SiteCode:          SiteCode,
			SourceID:          tid,
			SourceURL:         a.CanonicalURL(tid),
			Title:             title,
			Author:            a.ExtractListAuthor(row),
			ForumID:           fid,
			ForumName:         allowedForums[fid],
			SourceUpdatedAt:   updatedAt,
			SourceUpdatedText: updatedText,
			SourceUpdatedKind: updatedKind,
		}
		if ref.SourceUpdatedText == "" {
			ref.SourceUpdatedKind = ""
		}
		if index, ok := seen[tid]; ok {
			refs[index] = ref
			return
		}
		seen[tid] = len(refs)
		refs = append(refs, ref)
	})
	return refs, nil
}

func (a *Adapter) RecommendedTopicRows(root *goquery.Selection, fid string) *goquery.Selection {
	result := root.Find("__empty__")
	root.Find("table#forum_" + fid).EachWithBreak(func(_ int, table *goquery.Selection) bool {
		rows := a.RecommendedTopicRowsFromTable(table)
		if rows.Length() == 0 {
			return true
		}
		result = rows
		return false
	})
	return result
}

func (a *Adapter) RecommendedTopicRowsFromTable(table *goquery.Selection) *goquery.Selection {
	selected := table.Find("__empty__")
	inRecommended := false
	table.Find("tr").EachWithBreak(func(_ int, row *goquery.Selection) bool {
		text := htmltext.CleanText(row.Text())
		if a.IsRecommendedSectionHeader(text) {
			inRecommended = true
			selected = table.Find("__empty__")
			return true
		}
		if inRecommended && a.IsForumSectionHeader(row, text) {
			return false
		}
		if inRecommended && a.ThreadTitleLink(row).Length() > 0 {
			selected = selected.AddSelection(row)
		}
		return true
	})
	return selected
}

func (a *Adapter) IsRecommendedSectionHeader(text string) bool {
	switch removeSpaces(htmltext.CleanText(text)) {
	case "推荐主题", "推薦主題", "推荐主題", "推薦主题":
		return true
	default:
		return false
	}
}

func (a *Adapter) IsForumSectionHeader(row *goquery.Selection, text string) bool {
	if text == "" || a.ThreadTitleLink(row).Length() > 0 {
		return false
	}
	normalized := removeSpaces(htmltext.CleanText(text))
	switch normalized {
	case "板块主题", "版块主题", "板塊主題", "版塊主題", "普通主题", "普通主題", "固定主题", "固定主題":
		return true
	default:
		return strings.Contains(normalized, "主题") && len([]rune(normalized)) <= 8
	}
}

func (a *Adapter) ThreadTitleLink(row *goquery.Selection) *goquery.Selection {
	return firstSelection(row, []string{"span[id^='thread_'] > a", "a[href*='thread-']"})
}

func (a *Adapter) ParseSingleDetailHTML(ref model.DetailRef, rawHTML string, pageURLs []string) ([]model.Article, error) {
	pageURL := ref.SourceURL
	if len(pageURLs) == 0 {
		pageURLs = []string{pageURL}
	}
	if pageURLs[0] != "" {
		pageURL = pageURLs[0]
	}
	articles, err := a.ParseSingleDetailPages(ref, []detailPage{{URL: pageURL, RawHTML: rawHTML}})
	if err != nil {
		return nil, err
	}
	if len(articles) > 0 {
		articles[0].Metadata["sourcePageCount"] = len(pageURLs)
		articles[0].Metadata["sourcePageUrls"] = pageURLs
	}
	return articles, nil
}

func (a *Adapter) ParseSingleDetailPages(ref model.DetailRef, pages []detailPage) ([]model.Article, error) {
	if len(pages) == 0 {
		return []model.Article{}, nil
	}
	title := firstNonEmpty(ref.Title, "SIS001 "+ref.SourceID)
	author := ref.Author
	rawParts := make([]string, 0)
	pageURLs := make([]string, 0, len(pages))
	for index, pageData := range pages {
		pageURLs = append(pageURLs, pageData.URL)
		pageTitle, pageAuthor, pageParts, err := a.ExtractDetailPageParts(pageData.RawHTML, author)
		if err != nil {
			return nil, err
		}
		if index == 0 {
			title = firstNonEmpty(pageTitle, title)
		}
		if author == "" {
			author = pageAuthor
		}
		rawParts = append(rawParts, pageParts...)
	}
	return a.BuildSingleArticle(ref, title, author, rawParts, pageURLs)
}

func (a *Adapter) ExtractDetailPageParts(rawHTML, fallbackAuthor string) (string, string, []string, error) {
	doc, err := goquery.NewDocumentFromReader(strings.NewReader(rawHTML))
	if err != nil {
		return "", "", nil, err
	}
	title := htmltext.FirstText(doc.Selection, []string{"#thread_subject", ".threadtitle", "h1", ".ts", "title"})
	if err := a.RejectVerificationHTML(doc.Selection, title, rawHTML, ""); err != nil {
		return "", "", nil, err
	}
	author := firstNonEmpty(a.ExtractAuthor(doc.Selection), fallbackAuthor)
	postNodes := doc.Find("div[id^='postmessage_']")
	bodyNodes := a.PickBodyNodes(doc.Selection, postNodes, author, true)
	rawParts := make([]string, 0, bodyNodes.Length())
	bodyNodes.Each(func(_ int, node *goquery.Selection) {
		a.RemoveForumNoiseNodes(node)
		rawParts = append(rawParts, outerHTML(node))
	})
	return title, author, rawParts, nil
}

func (a *Adapter) BuildSingleArticle(ref model.DetailRef, title, author string, rawParts, pageURLs []string) ([]model.Article, error) {
	contentText, contentHTML, contentMarkdown := htmltext.CleanHTML(strings.Join(rawParts, "\n"))
	contentText = a.NormalizeForumContentText(contentText)
	contentText = a.ApplyContentRules(contentText)
	if !a.HasMeaningfulContentText(contentText) {
		return []model.Article{}, nil
	}
	articleTitle := firstNonEmpty(a.ArticleTitleFromThreadTitle(title), title)
	chapterSplits := a.SplitContentByChapter(contentText)
	chapters := make([]model.Chapter, 0)
	if len(chapterSplits) > 0 {
		for _, split := range chapterSplits {
			chapterID := fmt.Sprintf("%s_ch%d", ref.SourceID, split.SequenceNo)
			chapterURL := fmt.Sprintf("%s#ch%d", ref.SourceURL, split.SequenceNo)
			chapters = append(chapters, model.Chapter{
				SourceID:        chapterID,
				ChapterNo:       split.ChapterNo,
				Title:           split.Title,
				ContentText:     split.ContentText,
				ContentHTML:     split.ContentHTML,
				ContentMarkdown: split.ContentText,
				ContentHash:     htmltext.ContentHash(split.Title, author, split.ContentText),
				SourceURL:       chapterURL,
			})
		}
	}
	article := model.Article{
		SiteCode:        SiteCode,
		SourceID:        ref.SourceID,
		SourceURL:       ref.SourceURL,
		ForumID:         ref.ForumID,
		ForumName:       ref.ForumName,
		Title:           articleTitle,
		Author:          author,
		Category:        ref.ForumName,
		Intro:           a.ExtractIntro(contentText),
		WordCount:       htmltext.WordCount(contentText),
		ContentText:     contentText,
		ContentHTML:     contentHTML,
		ContentMarkdown: contentMarkdown,
		ContentHash:     htmltext.ContentHash(articleTitle, author, contentText),
		SourceUpdatedAt: timeutil.ToNaiveLocalISO(ref.SourceUpdatedAt),
		Tags:            tagsFromForum(ref.ForumName),
		Chapters:        chapters,
		Metadata: a.WithSourceUpdateMetadata(ref, map[string]any{
			"parser":                   "Sis001ForumNovelAdapter",
			"threadId":                 ref.SourceID,
			"forumId":                  ref.ForumID,
			"commentsMixedIntoContent": false,
			"sourcePageCount":          len(pageURLs),
			"sourcePageUrls":           pageURLs,
		}),
	}
	return []model.Article{article}, nil
}

func (a *Adapter) BuildGroupedArticle(ref model.DetailRef, sources []groupedChapterSource) model.Article {
	chapters := make([]model.Chapter, 0, len(sources))
	chapterTextParts := make([]string, 0, len(sources))
	chapterHTMLParts := make([]string, 0, len(sources))
	sourcePageURLs := make([]string, 0)
	chapterSources := make([]map[string]any, 0, len(sources))
	author := ref.Author
	for fallbackNo, source := range sources {
		article := source.Article
		chapterNo := source.Ref.ChapterNo
		if chapterNo == 0 {
			chapterNo = fallbackNo + 1
		}
		chapterTitle := firstNonEmpty(source.Ref.ChapterTitle, article.Title, fmt.Sprintf("第 %d 章", chapterNo))
		chapterText := article.ContentText
		chapterHTML := firstNonEmpty(article.ContentHTML, a.ContentTextToHTML(chapterText))
		if author == "" {
			author = article.Author
		}
		chapters = append(chapters, model.Chapter{
			SourceID:        source.Ref.SourceID,
			ChapterNo:       chapterNo,
			Title:           chapterTitle,
			ContentText:     chapterText,
			ContentHTML:     chapterHTML,
			ContentMarkdown: chapterText,
			ContentHash:     htmltext.ContentHash(chapterTitle, article.Author, chapterText),
			SourceURL:       source.Ref.SourceURL,
		})
		if chapterText != "" {
			chapterTextParts = append(chapterTextParts, chapterTitle+"\n\n"+chapterText)
		}
		if chapterHTML != "" {
			chapterHTMLParts = append(chapterHTMLParts, "<h2>"+html.EscapeString(chapterTitle)+"</h2>\n"+chapterHTML)
		}
		articlePageURLs := stringSliceFromAny(article.Metadata["sourcePageUrls"])
		sourcePageURLs = append(sourcePageURLs, articlePageURLs...)
		chapterSources = append(chapterSources, map[string]any{
			"threadId":       source.Ref.SourceID,
			"sourceUrl":      source.Ref.SourceURL,
			"chapterNo":      chapterNo,
			"title":          chapterTitle,
			"sourcePageUrls": articlePageURLs,
		})
	}
	title := firstNonEmpty(ref.SeriesTitle, ref.Title, "SIS001 "+ref.SourceID)
	contentText := strings.Join(chapterTextParts, "\n\n")
	contentHTML := strings.Join(chapterHTMLParts, "\n")
	return model.Article{
		SiteCode:        SiteCode,
		SourceID:        ref.SourceID,
		SourceURL:       ref.SourceURL,
		ForumID:         ref.ForumID,
		ForumName:       ref.ForumName,
		Title:           title,
		Author:          author,
		Category:        ref.ForumName,
		Intro:           a.ExtractIntro(contentText),
		WordCount:       htmltext.WordCount(contentText),
		ContentText:     contentText,
		ContentHTML:     contentHTML,
		ContentMarkdown: contentText,
		ContentHash:     htmltext.ContentHash(title, author, contentText),
		SourceUpdatedAt: timeutil.ToNaiveLocalISO(ref.SourceUpdatedAt),
		Tags:            tagsFromForum(ref.ForumName),
		Chapters:        chapters,
		Metadata: a.WithSourceUpdateMetadata(ref, map[string]any{
			"parser":                   "Sis001ForumNovelAdapter",
			"threadId":                 ref.SourceID,
			"forumId":                  ref.ForumID,
			"commentsMixedIntoContent": false,
			"groupedChapterThreads":    true,
			"chapterThreadCount":       len(ref.ChapterRefs),
			"sourcePageCount":          len(sourcePageURLs),
			"sourcePageUrls":           sourcePageURLs,
			"chapterSources":           chapterSources,
		}),
	}
}

func (a *Adapter) ArticleTitleFromThreadTitle(title string) string {
	if parsed := a.ParseSeriesChapterTitle(title); parsed != nil {
		return parsed.SeriesTitle
	}
	text := htmltext.CleanText(title)
	if text == "" {
		return ""
	}
	if info := a.leadingBracketSeriesInfo(a.stripLeadingCategoryTags(text)); info != nil {
		return info.title
	}
	text = a.stripLeadingCategoryTags(text)
	text = authorSuffixRe.ReplaceAllString(text, "")
	text = trailingRangeRe.ReplaceAllString(text, "")
	text = a.stripTrailingStatus(text)
	return firstNonEmpty(a.cleanSeriesTitle(text), text)
}

type ParsedSeriesChapter struct {
	SeriesTitle  string
	ChapterNo    int
	ChapterTitle string
}

func (a *Adapter) ParseSeriesChapterTitle(title string) *ParsedSeriesChapter {
	text := htmltext.CleanText(title)
	if text == "" {
		return nil
	}
	text = a.stripLeadingCategoryTags(text)
	if info := a.leadingBracketSeriesInfo(text); info != nil {
		rest := strings.TrimSpace(strings.Join(nonEmpty([]string{info.chapterSuffix, text[info.end:]}), " "))
		chapterNo := a.ChapterNoFromSuffix(rest)
		if chapterNo == 0 {
			return nil
		}
		chapterTitle := firstNonEmpty(htmltext.CleanText(rest), fmt.Sprintf("第 %d 章", chapterNo))
		return &ParsedSeriesChapter{SeriesTitle: info.title, ChapterNo: chapterNo, ChapterTitle: chapterTitle}
	}
	match := chapterMarkerRe.FindStringIndex(text)
	if match == nil {
		return nil
	}
	seriesTitle := a.cleanSeriesTitle(text[:match[0]])
	if seriesTitle == "" || a.isSeriesNoiseTag(seriesTitle) {
		return nil
	}
	chapterNo := a.chapterNoFromMarker(text[match[0]:])
	if chapterNo == 0 {
		return nil
	}
	return &ParsedSeriesChapter{SeriesTitle: seriesTitle, ChapterNo: chapterNo, ChapterTitle: htmltext.CleanText(text[match[0]:])}
}

func (a *Adapter) GroupDetailRefs(refs []model.DetailRef, _ map[string]any) []model.DetailRef {
	grouped := map[string]model.DetailRef{}
	groupedSources := map[string][]model.DetailRef{}
	result := make([]model.DetailRef, 0)
	for _, ref := range refs {
		parsed := a.ParseSeriesChapterTitle(ref.Title)
		if parsed == nil {
			result = append(result, ref)
			continue
		}
		key := a.NormalizeSeriesKey(parsed.SeriesTitle)
		chapterRef := ref
		chapterRef.ChapterNo = parsed.ChapterNo
		chapterRef.ChapterTitle = parsed.ChapterTitle
		chapterRef.SeriesTitle = parsed.SeriesTitle
		chapterRef.SeriesKey = key
		groupedSources[key] = append(groupedSources[key], chapterRef)
		if _, ok := grouped[key]; !ok {
			grouped[key] = model.DetailRef{
				SiteCode:          SiteCode,
				SourceID:          "series-" + key,
				SourceURL:         ref.SourceURL + "#series-" + key,
				Title:             parsed.SeriesTitle,
				Author:            ref.Author,
				Category:          ref.Category,
				ForumID:           ref.ForumID,
				ForumName:         ref.ForumName,
				Tags:              ref.Tags,
				Intro:             ref.Intro,
				SourceUpdatedAt:   ref.SourceUpdatedAt,
				SourceUpdatedText: ref.SourceUpdatedText,
				SourceUpdatedKind: ref.SourceUpdatedKind,
				SeriesTitle:       parsed.SeriesTitle,
				SeriesKey:         key,
			}
		}
	}
	keys := make([]string, 0, len(groupedSources))
	for key := range groupedSources {
		keys = append(keys, key)
	}
	sort.Strings(keys)
	for _, key := range keys {
		chapterRefs := groupedSources[key]
		if len(chapterRefs) < 2 {
			result = append(result, chapterRefs...)
			continue
		}
		sort.Slice(chapterRefs, func(i, j int) bool {
			if chapterRefs[i].ChapterNo == chapterRefs[j].ChapterNo {
				return chapterRefs[i].SourceID < chapterRefs[j].SourceID
			}
			return chapterRefs[i].ChapterNo < chapterRefs[j].ChapterNo
		})
		group := grouped[key]
		group.ChapterRefs = chapterRefs
		for _, ref := range chapterRefs {
			if ref.SourceUpdatedAt > group.SourceUpdatedAt {
				group.SourceUpdatedAt = ref.SourceUpdatedAt
				group.SourceUpdatedText = ref.SourceUpdatedText
				group.SourceUpdatedKind = ref.SourceUpdatedKind
			}
		}
		result = append(result, group)
	}
	return result
}

func (a *Adapter) SplitContentByChapter(contentText string) []SplitChapter {
	contentText = a.NormalizeContentWidth(contentText)
	paragraphs := strings.Split(contentText, "\n\n")
	type boundary struct {
		index int
		title string
		no    int
	}
	boundaries := make([]boundary, 0)
	for i, paragraph := range paragraphs {
		title := strings.TrimSpace(paragraph)
		if title == "" {
			continue
		}
		if a.IsChapterBoundary(title) {
			boundaries = append(boundaries, boundary{index: i, title: title, no: a.ChapterNumberFromHeading(title)})
		}
	}
	if len(boundaries) < 2 {
		return nil
	}
	chapters := make([]SplitChapter, 0, len(boundaries))
	for i, current := range boundaries {
		end := len(paragraphs)
		if i+1 < len(boundaries) {
			end = boundaries[i+1].index
		}
		start := current.index
		if i == 0 && start > 0 {
			start = 0
		}
		text := strings.Join(paragraphs[start:end], "\n\n")
		chapters = append(chapters, SplitChapter{
			ChapterNo:       i + 1,
			SourceChapterNo: current.no,
			SequenceNo:      i + 1,
			Title:           truncate(current.title, 240),
			ContentText:     text,
			ContentHTML:     a.ContentTextToHTML(text),
		})
	}
	return chapters
}

func (a *Adapter) IsChapterBoundary(value string) bool {
	text := strings.TrimSpace(a.NormalizeContentWidth(value))
	if text == "" || len([]rune(text)) >= 200 {
		return false
	}
	if rules.MatchesTocRule(text, a.PreciseTocRules()) {
		return true
	}
	if starHeadingRe.MatchString(text) || titleNumberColonRe.MatchString(text) {
		return true
	}
	if sentenceEndRe.MatchString(text) {
		return false
	}
	if rules.MatchesTocRule(text, a.tocRules) {
		return true
	}
	return chapterHeadingRe.MatchString(text) || numericHeadingRe.MatchString(text)
}

func (a *Adapter) ApplyContentRules(text string) string {
	if len(a.replaceRules) == 0 {
		return text
	}
	replaced := rules.ApplyReplaceRules(text, a.replaceRules)
	return a.NormalizeForumContentText(replaced)
}

func (a *Adapter) PreciseTocRules() []rules.TocRule {
	if len(a.tocRules) == 0 {
		return nil
	}
	result := make([]rules.TocRule, 0, len(a.tocRules))
	for _, rule := range a.tocRules {
		if !a.IsAggressiveTocRule(rule) {
			result = append(result, rule)
		}
	}
	return result
}

func (a *Adapter) IsAggressiveTocRule(rule rules.TocRule) bool {
	return rule.Name == "通用规则" || strings.Contains(rule.Pattern, "(?im)^.{0,6}")
}

func (a *Adapter) ChapterNumberFromHeading(heading string) int {
	return a.chapterNoFromMarker(heading)
}

func (a *Adapter) ChapterNoFromSuffix(suffix string) int {
	text := htmltext.CleanText(suffix)
	if text == "" {
		return 0
	}
	if number := a.chapterNoFromMarker(text); number != 0 {
		return number
	}
	if match := partRe.FindStringSubmatch(text); match != nil {
		switch match[1] {
		case "上":
			return 1
		case "中":
			return 2
		case "下":
			return 3
		}
	}
	if match := leadingNumberRe.FindStringSubmatch(text); match != nil {
		return parseChineseNumber(match[1])
	}
	if match := parenthesizedNumberRe.FindStringSubmatch(text); match != nil {
		return parseChineseNumber(match[1])
	}
	return 0
}

func (a *Adapter) NormalizeForumContentText(raw string) string {
	lines := strings.Split(raw, "\n")
	paragraphs := make([]string, 0)
	var current string
	skippingNoise := false
	skippingProfile := false
	skippingRatingActor := false
	for _, line := range lines {
		line = a.NormalizeContentWidth(regexp.MustCompile(`[ \t]+`).ReplaceAllString(strings.TrimSpace(line), " "))
		if line == "" {
			skippingNoise = false
			skippingProfile = false
			skippingRatingActor = false
			continue
		}
		if a.IsForumContentNoiseLine(line) {
			skippingNoise = true
			skippingProfile = a.IsAuthorProfileNoiseLine(line) || authorProfileStartRe.MatchString(line)
			skippingRatingActor = a.IsRatingFlowNoiseLine(line)
			continue
		}
		if skippingNoise && a.IsForumNoiseContinuationLine(line, skippingProfile, skippingRatingActor) {
			continue
		}
		skippingNoise = false
		skippingProfile = false
		skippingRatingActor = false
		if current == "" {
			current = line
			continue
		}
		if a.ShouldMergeSoftLine(current, line) {
			current = a.JoinSoftLine(current, line)
			continue
		}
		paragraphs = append(paragraphs, current)
		current = line
	}
	if current != "" {
		paragraphs = append(paragraphs, current)
	}
	return strings.Join(paragraphs, "\n\n")
}

func (a *Adapter) NormalizeContentWidth(text string) string {
	var builder strings.Builder
	for _, r := range text {
		if r >= '０' && r <= '９' {
			builder.WriteRune(r - 0xFEE0)
		} else if r >= 'Ａ' && r <= 'Ｚ' {
			builder.WriteRune(r - 0xFEE0)
		} else if r >= 'ａ' && r <= 'ｚ' {
			builder.WriteRune(r - 0xFEE0)
		} else {
			builder.WriteRune(r)
		}
	}
	return builder.String()
}

func (a *Adapter) IsForumContentNoiseLine(line string) bool {
	return a.IsRatingNoiseLine(line) ||
		(len([]rune(line)) <= 180 && ratingRewardLineRe.MatchString(line)) ||
		relatedTopicRe.MatchString(line) ||
		authorProfileStartRe.MatchString(line) ||
		a.IsAuthorProfileNoiseLine(line) ||
		a.IsModeratorNoticeText(line)
}

func (a *Adapter) IsForumNoiseContinuationLine(line string, includeProfile, includeRatingActor bool) bool {
	return ratingRewardLineRe.MatchString(line) ||
		relatedTopicRe.MatchString(line) ||
		(includeRatingActor && ratingActorRe.MatchString(line)) ||
		(includeProfile && a.IsAuthorProfileNoiseLine(line)) ||
		moderatorNoiseContinueRe.MatchString(line) ||
		moderatorNoiseStartRe.MatchString(line)
}

func (a *Adapter) IsRatingNoiseLine(line string) bool {
	return ratingMarkerRe.MatchString(line) || regexp.MustCompile(`^.{0,30}作者\s*[:：].{1,80}?字数\s*[:：]?\s*\d+.*$`).MatchString(line)
}

func (a *Adapter) IsRatingFlowNoiseLine(line string) bool {
	return a.IsRatingNoiseLine(line) || ratingTimestampRe.MatchString(line)
}

func (a *Adapter) IsAuthorProfileNoiseLine(line string) bool {
	return authorProfileNoiseRe.MatchString(line)
}

func (a *Adapter) IsModeratorNoticeText(text string) bool {
	normalized := htmltext.CleanText(text)
	return moderatorNoiseStartRe.MatchString(normalized) ||
		(len([]rune(normalized)) <= 600 && moderatorNoiseContinueRe.MatchString(normalized) && regexp.MustCompile(`(?:版主提醒|版主评语|阅读文章|回复|点赞|奖励)`).MatchString(normalized))
}

func (a *Adapter) ShouldMergeSoftLine(previous, current string) bool {
	if previous == "" || current == "" {
		return false
	}
	if a.IsStructuralContentLine(previous) || a.IsStructuralContentLine(current) {
		return false
	}
	return !sentenceEndRe.MatchString(previous)
}

func (a *Adapter) IsStructuralContentLine(line string) bool {
	text := strings.TrimSpace(line)
	return a.IsChapterBoundary(text) || chapterHeadingRe.MatchString(text) || numericHeadingRe.MatchString(text) || dividerLineRe.MatchString(text)
}

func (a *Adapter) JoinSoftLine(previous, current string) string {
	if regexp.MustCompile(`[A-Za-z0-9]$`).MatchString(previous) && regexp.MustCompile(`^[A-Za-z0-9]`).MatchString(current) {
		return previous + " " + current
	}
	return previous + current
}

func (a *Adapter) ContentTextToHTML(text string) string {
	parts := make([]string, 0)
	for _, paragraph := range regexp.MustCompile(`\n{2,}`).Split(text, -1) {
		paragraph = strings.TrimSpace(paragraph)
		if paragraph == "" {
			continue
		}
		parts = append(parts, "<p>"+strings.ReplaceAll(html.EscapeString(paragraph), "\n", "<br>")+"</p>")
	}
	return strings.Join(parts, "\n")
}

func (a *Adapter) RemoveForumNoiseNodes(node *goquery.Selection) {
	for _, selector := range []string{".ratl", ".ratc", ".rate", ".pob", ".psti", ".psth", ".locked", ".quote", ".blockcode", ".postratings", ".postactions", ".modact", ".notice", ".tip", ".signatures", "div[id^='ad_thread']", "[id^='rate_']", "[id^='post_rate_div_']"} {
		node.Find(selector).Remove()
	}
	node.Find("dl, fieldset, table, tbody, tr, td").Each(func(_ int, candidate *goquery.Selection) {
		text := htmltext.CleanText(candidate.Text())
		if a.IsRatingNoiseLine(text) || a.IsModeratorNoticeText(text) || ratingRewardLineRe.MatchString(text) {
			candidate.Remove()
		}
	})
}

func (a *Adapter) PickBodyNodes(root *goquery.Selection, postNodes *goquery.Selection, _ string, _ bool) *goquery.Selection {
	if postNodes == nil || postNodes.Length() == 0 {
		fallback := firstSelection(root, []string{"#postlist", "body"})
		if fallback.Length() > 0 && a.IsBodyContentNode(fallback) {
			return fallback
		}
		return root.Find("__empty__")
	}
	var selected *goquery.Selection
	seen := map[string]bool{}
	postNodes.Each(func(_ int, node *goquery.Selection) {
		id := attrValue(node, "id")
		if id != "" && seen[id] {
			return
		}
		seen[id] = true
		if a.IsBodyContentNode(node) {
			if selected == nil {
				selected = node
			} else {
				selected = selected.AddSelection(node)
			}
		}
	})
	if selected == nil {
		return root.Find("__empty__")
	}
	return selected
}

func (a *Adapter) IsBodyContentNode(node *goquery.Selection) bool {
	return a.CleanedBodyCharCount(node) >= 1000
}

func (a *Adapter) CleanedBodyCharCount(node *goquery.Selection) int {
	doc, err := goquery.NewDocumentFromReader(strings.NewReader(outerHTML(node)))
	if err != nil {
		return 0
	}
	cloned := firstSelection(doc.Selection, []string{"div[id^='postmessage_']"})
	if cloned.Length() == 0 {
		cloned = doc.Selection
	}
	a.RemoveForumNoiseNodes(cloned)
	text, _, _ := htmltext.CleanHTML(outerHTML(cloned))
	return htmltext.WordCount(a.NormalizeForumContentText(text))
}

func (a *Adapter) HasMeaningfulContentText(value string) bool {
	return symbolMeaningRe.MatchString(htmltext.CleanText(value))
}

func (a *Adapter) CleanAuthorName(author string) string {
	text := htmltext.CleanText(author)
	text = regexp.MustCompile(`^(?:作者|樓主|楼主)\s*[:：]\s*`).ReplaceAllString(text, "")
	if match := authorMetaTokenRe.FindStringIndex(text); match != nil {
		text = text[:match[0]]
	}
	return strings.TrimRight(strings.TrimSpace(text), " :：,，-_—、|/")
}

func (a *Adapter) ExtractAuthor(root *goquery.Selection) string {
	return a.CleanAuthorName(htmltext.FirstText(root, []string{".authi a", "a[href*='space-uid']", ".postauthor"}))
}

func (a *Adapter) NodeAuthor(node *goquery.Selection) string {
	parent := node.ParentsFiltered("table, div").First()
	if parent.Length() == 0 {
		return ""
	}
	return a.ExtractAuthor(parent)
}

func (a *Adapter) ExtractIntro(text string) string {
	for _, pattern := range []string{`简介[:：]\s*(.{10,300})`, `内容简介[:：]\s*(.{10,300})`} {
		re := regexp.MustCompile("(?s)" + pattern)
		if match := re.FindStringSubmatch(text); match != nil {
			return truncate(strings.Split(htmltext.CleanText(match[1]), "\n")[0], 500)
		}
	}
	return ""
}

func (a *Adapter) ExtractThreadID(rawURL string) string {
	if match := threadIDRe.FindStringSubmatch(rawURL); match != nil {
		return match[1]
	}
	parsed, _ := url.Parse(rawURL)
	return parsed.Query().Get("tid")
}

func (a *Adapter) ExtractForumID(rawURL string) string {
	if match := forumIDRe.FindStringSubmatch(rawURL); match != nil {
		return match[1]
	}
	parsed, _ := url.Parse(rawURL)
	return parsed.Query().Get("fid")
}

func (a *Adapter) ExtractListAuthor(row *goquery.Selection) string {
	return htmltext.CleanText(firstSelection(row, []string{"td.author cite a", "td.author cite"}).Text())
}

func (a *Adapter) ExtractListPublishText(row *goquery.Selection) string {
	return htmltext.CleanText(firstSelection(row, []string{"td.author em"}).Text())
}

func (a *Adapter) ExtractListUpdatedText(row *goquery.Selection) string {
	return htmltext.CleanText(firstSelection(row, []string{"td.lastpost em a", "td.lastpost em"}).Text())
}

func (a *Adapter) IsForumNoticeRow(row *goquery.Selection, title string) bool {
	text := firstNonEmpty(htmltext.CleanText(row.Text()), htmltext.CleanText(title))
	return forumNoticeRe.MatchString(text)
}

func (a *Adapter) MaxForumPageNo(rawHTML string) (int, error) {
	doc, err := goquery.NewDocumentFromReader(strings.NewReader(rawHTML))
	if err != nil {
		return 0, err
	}
	maxPage := 0
	for _, match := range maxPageRe.FindAllStringSubmatch(rawHTML, -1) {
		maxPage = max(maxPage, atoi(match[1]))
	}
	doc.Find("a[href]").Each(func(_ int, link *goquery.Selection) {
		maxPage = max(maxPage, a.ExtractForumPageNo(attrValue(link, "href")))
	})
	return maxPage, nil
}

func (a *Adapter) NextForumPageURL(rawHTML, currentURL string) (string, error) {
	doc, err := goquery.NewDocumentFromReader(strings.NewReader(rawHTML))
	if err != nil {
		return "", err
	}
	fid := a.ExtractForumID(currentURL)
	currentPage := a.ExtractForumPageNo(currentURL)
	if fid == "" || currentPage == 0 {
		return "", nil
	}
	return a.nextDiscuzPageURL(doc.Selection, currentPage, a.ExtractForumPageParts, func(pageNo int) string {
		return fmt.Sprintf("%s/forum-%s-%d.html", BaseURL, fid, pageNo)
	}, fid), nil
}

func (a *Adapter) NextThreadPageURL(rawHTML, currentURL, tid string) (string, error) {
	doc, err := goquery.NewDocumentFromReader(strings.NewReader(rawHTML))
	if err != nil {
		return "", err
	}
	currentPage := a.ExtractThreadPageNo(currentURL)
	if tid == "" || currentPage == 0 {
		return "", nil
	}
	return a.nextDiscuzPageURL(doc.Selection, currentPage, a.ExtractThreadPageParts, func(pageNo int) string {
		return a.ThreadPageURL(tid, pageNo)
	}, tid), nil
}

func (a *Adapter) ExtractForumPageNo(rawURL string) int {
	_, pageNo := a.ExtractForumPageParts(rawURL)
	return pageNo
}

func (a *Adapter) ExtractForumPageParts(rawURL string) (string, int) {
	if match := forumPageRe.FindStringSubmatch(rawURL); match != nil {
		return match[1], atoi(match[2])
	}
	parsed, _ := url.Parse(rawURL)
	pageNo := atoi(firstNonEmpty(parsed.Query().Get("page"), "1"))
	return parsed.Query().Get("fid"), pageNo
}

func (a *Adapter) ExtractThreadPageNo(rawURL string) int {
	_, pageNo := a.ExtractThreadPageParts(rawURL)
	return pageNo
}

func (a *Adapter) ExtractThreadPageParts(rawURL string) (string, int) {
	if match := threadPageRe.FindStringSubmatch(rawURL); match != nil {
		return match[1], atoi(match[2])
	}
	parsed, _ := url.Parse(rawURL)
	pageNo := atoi(firstNonEmpty(parsed.Query().Get("page"), "1"))
	return parsed.Query().Get("tid"), pageNo
}

func (a *Adapter) nextDiscuzPageURL(root *goquery.Selection, currentPage int, parser func(string) (string, int), builder func(int) string, expectedID string) string {
	later := 0
	var next string
	root.Find("a[href]").EachWithBreak(func(_ int, link *goquery.Selection) bool {
		foundID, pageNo := parser(attrValue(link, "href"))
		if foundID != expectedID || pageNo <= currentPage {
			return true
		}
		class := attrValue(link, "class")
		text := strings.ToLower(htmltext.CleanText(link.Text()))
		if strings.Contains(class, "nxt") || text == "下一页" || text == "next" || text == "››" || text == ">" {
			next = builder(pageNo)
			return false
		}
		if later == 0 || pageNo < later {
			later = pageNo
		}
		return true
	})
	if next != "" {
		return next
	}
	if later > 0 {
		return builder(later)
	}
	return ""
}

func (a *Adapter) ThreadPageURL(tid string, pageNo int) string {
	return fmt.Sprintf("%s/thread-%s-%d-1.html", BaseURL, tid, pageNo)
}

func (a *Adapter) CanonicalURL(tid string) string {
	return a.ThreadPageURL(tid, 1)
}

func (a *Adapter) DetailRefFromURL(rawURL string) model.DetailRef {
	tid := a.ExtractThreadID(rawURL)
	if tid == "" {
		return model.DetailRef{}
	}
	return model.DetailRef{SiteCode: SiteCode, SourceID: tid, SourceURL: a.CanonicalURL(tid)}
}

func (a *Adapter) IsThreadURL(rawURL string) bool {
	normalized := a.NormalizeURL(rawURL)
	parsed, _ := url.Parse(normalized)
	return regexp.MustCompile(`thread-\d+-\d+-\d+\.html`).MatchString(parsed.Path) || (strings.HasSuffix(parsed.Path, "/viewthread.php") && parsed.Query().Get("tid") != "")
}

func (a *Adapter) NormalizeURL(rawURL string) string {
	base, _ := url.Parse(BaseURL + "/")
	ref, err := url.Parse(rawURL)
	if err != nil {
		return rawURL
	}
	return base.ResolveReference(ref).String()
}

func (a *Adapter) RequestedMaxPages(request map[string]any) int {
	value := anyValue(mapValue(request, "scope"), "maxPages")
	if value == nil {
		return 1
	}
	return intFromAny(value, 1)
}

func (a *Adapter) FetchAllListPages(request map[string]any) bool {
	return boolValue(mapValue(request, "options"), "fetchAllListPages") || a.RequestedMaxPages(request) <= 0
}

func (a *Adapter) ShouldRefreshExistingRef(request map[string]any, ref model.DetailRef) bool {
	if a.isDetailTask(request) {
		return true
	}
	return boolValue(mapValue(request, "options"), "skipUnchangedByListUpdatedAt") && ref.SourceUpdatedAt != ""
}

func (a *Adapter) WithSourceUpdateMetadata(ref model.DetailRef, metadata map[string]any) map[string]any {
	if ref.SourceUpdatedAt != "" {
		metadata["sourceUpdatedAt"] = ref.SourceUpdatedAt
	}
	if ref.SourceUpdatedText != "" {
		metadata["sourceUpdatedText"] = ref.SourceUpdatedText
	}
	if ref.SourceUpdatedKind != "" {
		metadata["sourceUpdatedKind"] = ref.SourceUpdatedKind
	}
	return metadata
}

func (a *Adapter) NormalizeSeriesKey(title string) string {
	value := strings.ToLower(htmltext.CleanText(title))
	var builder strings.Builder
	for _, r := range value {
		if unicode.IsLetter(r) || unicode.IsNumber(r) || unicode.Is(unicode.Han, r) {
			builder.WriteRune(r)
		}
	}
	if builder.Len() > 0 {
		return builder.String()
	}
	hash := sha1.Sum([]byte(title))
	return hex.EncodeToString(hash[:])[:20]
}

func (a *Adapter) isDetailTask(request map[string]any) bool {
	return strings.ToLower(stringValue(request, "taskType")) == "crawl_detail"
}

type bracketInfo struct {
	title         string
	end           int
	chapterSuffix string
}

func (a *Adapter) leadingBracketSeriesInfo(text string) *bracketInfo {
	value := htmltext.CleanText(text)
	if value == "" {
		return nil
	}
	type token struct {
		title  string
		end    int
		opener rune
	}
	tokens := make([]token, 0)
	position := 0
	for position < len(value) {
		for position < len(value) && unicode.IsSpace(rune(value[position])) {
			position++
		}
		t, end, opener, ok := readBracketToken(value, position)
		if !ok {
			break
		}
		tokens = append(tokens, token{title: htmltext.CleanText(t), end: end, opener: opener})
		position = end
	}
	if len(tokens) == 0 {
		return nil
	}
	chosen := tokens[len(tokens)-1]
	for i := len(tokens) - 1; i >= 0; i-- {
		if !a.isSeriesNoiseTag(tokens[i].title) {
			chosen = tokens[i]
			break
		}
	}
	marker := chapterMarkerRe.FindStringIndex(chosen.title)
	seriesTitle := chosen.title
	chapterSuffix := ""
	if marker != nil {
		seriesTitle = chosen.title[:marker[0]]
		chapterSuffix = chosen.title[marker[0]:]
	}
	cleaned := a.cleanSeriesTitle(seriesTitle)
	if cleaned == "" {
		return nil
	}
	return &bracketInfo{title: cleaned, end: chosen.end, chapterSuffix: chapterSuffix}
}

func readBracketToken(value string, start int) (string, int, rune, bool) {
	if start >= len(value) {
		return "", 0, 0, false
	}
	openers := map[rune]rune{'[': ']', '［': '］', '【': '】', '《': '》', '<': '>'}
	runes := []rune(value)
	byteStarts := runeByteStarts(value)
	opener := runes[len([]rune(value[:start]))]
	closer, ok := openers[opener]
	if !ok {
		return "", 0, 0, false
	}
	depth := 1
	for i := len([]rune(value[:start])) + 1; i < len(runes); i++ {
		if runes[i] == opener {
			depth++
		}
		if runes[i] == closer {
			depth--
			if depth == 0 {
				startByte := byteStarts[len([]rune(value[:start]))] + len(string(opener))
				endByte := byteStarts[i]
				return value[startByte:endByte], byteStarts[i] + len(string(closer)), opener, true
			}
		}
	}
	return "", 0, 0, false
}

func runeByteStarts(value string) []int {
	starts := make([]int, 0, len(value))
	for i := range value {
		starts = append(starts, i)
	}
	return starts
}

func (a *Adapter) stripLeadingCategoryTags(text string) string {
	value := strings.TrimSpace(text)
	for {
		info := a.leadingRawBracketToken(value)
		if info == nil || !a.isSeriesNoiseTag(info.title) {
			return strings.TrimSpace(value)
		}
		value = strings.TrimSpace(value[info.end:])
	}
}

func (a *Adapter) leadingRawBracketToken(text string) *bracketInfo {
	token, end, _, ok := readBracketToken(text, 0)
	if !ok {
		return nil
	}
	return &bracketInfo{title: htmltext.CleanText(token), end: end}
}

func (a *Adapter) isSeriesNoiseTag(text string) bool {
	value := strings.ToLower(removeSpaces(htmltext.CleanText(text)))
	if value == "" {
		return true
	}
	if noiseTags[value] {
		return true
	}
	if regexp.MustCompile(`^(原创|原創|转帖|轉帖)?最?全(本)?$`).MatchString(value) {
		return true
	}
	if regexp.MustCompile(`^(未删节|未刪節|无删节|無刪節)全(本)?$`).MatchString(value) {
		return true
	}
	if regexp.MustCompile(`^作者[:：]?.*$`).MatchString(value) {
		return true
	}
	if regexp.MustCompile(`^全\d+帖$`).MatchString(value) {
		return true
	}
	if regexp.MustCompile(`^[0-9０-９零〇一二两兩三四五六七八九十百千万]+[-~～至到][0-9０-９零〇一二两兩三四五六七八九十百千万]+(?:章|帖)?(?:完结|完結|完)?$`).MatchString(value) {
		return true
	}
	if regexp.MustCompile(`^更新至[0-9０-９零〇一二两兩三四五六七八九十百千万]+章$`).MatchString(value) {
		return true
	}
	if regexp.MustCompile(`^\d{4}\.\d{1,2}\.\d{1,2}更新.*完$`).MatchString(value) {
		return true
	}
	return len([]rune(value)) <= 12 && (strings.Contains(value, "文学作者") || strings.Contains(value, "文學作者") || strings.Contains(value, "版务") || strings.Contains(value, "公告") || strings.Contains(value, "转载") || strings.Contains(value, "轉載"))
}

func (a *Adapter) stripTrailingStatus(text string) string {
	value := strings.TrimSpace(text)
	for {
		next := trailingRangeRe.ReplaceAllString(value, "")
		token, index := trailingBracketToken(next)
		if token != "" && a.isSeriesNoiseTag(token) {
			next = strings.TrimSpace(next[:index])
		}
		if next == value {
			return value
		}
		value = strings.TrimSpace(next)
	}
}

func trailingBracketToken(value string) (string, int) {
	pairs := map[rune]rune{']': '[', '］': '［', '】': '【', '》': '《', ')': '(', '）': '（'}
	runes := []rune(strings.TrimSpace(value))
	if len(runes) == 0 {
		return "", 0
	}
	closer := runes[len(runes)-1]
	opener, ok := pairs[closer]
	if !ok {
		return "", 0
	}
	depth := 1
	starts := runeByteStarts(value)
	for i := len(runes) - 2; i >= 0; i-- {
		if runes[i] == closer {
			depth++
		}
		if runes[i] == opener {
			depth--
			if depth == 0 {
				return string(runes[i+1 : len(runes)-1]), starts[i]
			}
		}
	}
	return "", 0
}

func (a *Adapter) cleanSeriesTitle(text string) string {
	value := htmltext.CleanText(text)
	value = a.stripLeadingCategoryTags(value)
	value = strings.Trim(value, " :：,，-_—、|/")
	if value == "" || a.isSeriesNoiseTag(value) || len([]rune(value)) > 120 {
		return ""
	}
	return value
}

func (a *Adapter) chapterNoFromMarker(text string) int {
	match := chapterMarkerRe.FindStringSubmatch(text)
	if match == nil {
		return 0
	}
	for _, group := range match[1:] {
		if group == "" {
			continue
		}
		if group == "序章" || group == "引子" || group == "楔子" {
			return 0
		}
		if group == "番外" || group == "后记" || group == "後記" || group == "完结" || group == "完結" {
			return 100000000
		}
		return parseChineseNumber(group)
	}
	return 0
}

func parseChineseNumber(value string) int {
	text := strings.TrimSpace(value)
	text = strings.Map(func(r rune) rune {
		if r >= '０' && r <= '９' {
			return r - 0xFEE0
		}
		return r
	}, text)
	if text == "" {
		return 0
	}
	if n, err := strconv.Atoi(text); err == nil {
		return n
	}
	digits := map[rune]int{'零': 0, '〇': 0, '一': 1, '二': 2, '两': 2, '兩': 2, '三': 3, '四': 4, '五': 5, '六': 6, '七': 7, '八': 8, '九': 9}
	units := map[rune]int{'十': 10, '百': 100, '千': 1000}
	total, section, number := 0, 0, 0
	for _, r := range text {
		if digit, ok := digits[r]; ok {
			number = digit
			continue
		}
		if unit, ok := units[r]; ok {
			if number == 0 {
				number = 1
			}
			section += number * unit
			number = 0
			continue
		}
		if r == '万' {
			total += (section + number) * 10000
			section, number = 0, 0
			continue
		}
		return 0
	}
	return total + section + number
}

func firstSelection(root *goquery.Selection, selectors []string) *goquery.Selection {
	for _, selector := range selectors {
		found := root.Find(selector).First()
		if found.Length() > 0 {
			return found
		}
	}
	return root.Find("__empty__")
}

func (a *Adapter) RejectVerificationHTML(root *goquery.Selection, title, rawHTML, sourceURL string) error {
	normalEvidence := hasAnySelector(root, a.NormalContentSelectors())
	visibleText := htmltext.CleanText(root.Text())
	if !verification.PageSignalsRequireVerification(title, visibleText, rawHTML, normalEvidence, false) {
		return nil
	}
	suffix := ""
	if sourceURL != "" {
		suffix = ": " + sourceURL
	}
	return &verification.RequiredError{Message: "检测到机器人/安全验证页，未解析正文" + suffix}
}

func hasAnySelector(root *goquery.Selection, selectors []string) bool {
	for _, selector := range selectors {
		if root.Find(selector).Length() > 0 {
			return true
		}
	}
	return false
}

func selectedText(root *goquery.Selection, selector string) string {
	return htmltext.CleanText(root.Find(selector).First().Text())
}

func attrValue(selection *goquery.Selection, name string) string {
	value, _ := selection.Attr(name)
	return strings.TrimSpace(value)
}

func outerHTML(selection *goquery.Selection) string {
	if selection == nil || selection.Length() == 0 {
		return ""
	}
	value, _ := goquery.OuterHtml(selection)
	return value
}

func firstNonEmpty(values ...string) string {
	for _, value := range values {
		if value != "" {
			return value
		}
	}
	return ""
}

func nonEmpty(values []string) []string {
	result := make([]string, 0, len(values))
	for _, value := range values {
		if strings.TrimSpace(value) != "" {
			result = append(result, strings.TrimSpace(value))
		}
	}
	return result
}

func removeSpaces(value string) string {
	return regexp.MustCompile(`\s+`).ReplaceAllString(value, "")
}

func truncate(value string, limit int) string {
	runes := []rune(value)
	if len(runes) <= limit {
		return value
	}
	return string(runes[:limit])
}

func atoi(value string) int {
	parsed, _ := strconv.Atoi(value)
	return parsed
}

func tagsFromForum(forumName string) []string {
	if forumName == "" {
		return nil
	}
	return []string{forumName}
}

func mapValue(values map[string]any, key string) map[string]any {
	if values == nil {
		return map[string]any{}
	}
	if typed, ok := values[key].(map[string]any); ok {
		return typed
	}
	return map[string]any{}
}

func anyValue(values map[string]any, key string) any {
	if values == nil {
		return nil
	}
	return values[key]
}

func stringValue(values map[string]any, key string) string {
	if value, ok := values[key].(string); ok {
		return value
	}
	return ""
}

func boolValue(values map[string]any, key string) bool {
	if value, ok := values[key].(bool); ok {
		return value
	}
	return false
}

func stringSliceValue(values map[string]any, key string) []string {
	raw := values[key]
	switch typed := raw.(type) {
	case []string:
		return typed
	case []any:
		result := make([]string, 0, len(typed))
		for _, item := range typed {
			result = append(result, fmt.Sprint(item))
		}
		return result
	default:
		return nil
	}
}

func stringSliceFromAny(value any) []string {
	switch typed := value.(type) {
	case []string:
		return typed
	case []any:
		result := make([]string, 0, len(typed))
		for _, item := range typed {
			if value := strings.TrimSpace(fmt.Sprint(item)); value != "" {
				result = append(result, value)
			}
		}
		return result
	default:
		return nil
	}
}

func intFromAny(value any, fallback int) int {
	switch typed := value.(type) {
	case int:
		return typed
	case float64:
		return int(typed)
	case string:
		if parsed, err := strconv.Atoi(typed); err == nil {
			return parsed
		}
	}
	return fallback
}
