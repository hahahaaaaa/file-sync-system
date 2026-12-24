package sis001

import (
	"context"
	"crypto/sha1"
	"encoding/hex"
	"fmt"
	"html"
	"log"
	"math"
	"net/http"
	"net/url"
	"regexp"
	"sort"
	"strconv"
	"strings"
	"time"
	"unicode"

	"github.com/PuerkitoBio/goquery"
	"github.com/playwright-community/playwright-go"

	"file-sync-system/crawler-worker-go/internal/httpx"
	"file-sync-system/crawler-worker-go/internal/model"
	"file-sync-system/crawler-worker-go/internal/rules"
	htmltext "file-sync-system/crawler-worker-go/internal/text"
	"file-sync-system/crawler-worker-go/internal/timeutil"
	"file-sync-system/crawler-worker-go/internal/verification"
)

const (
	fallbackChapterSize = 15000
	SiteCode            = "sis001"
	BaseURL             = "https://sis001.com/forum"
	// 「全部」列表页的防御上限，避免分页解析异常时生成海量 URL。
	maxForumListPages = 2000
	// detailFetchAttempts / minDetailPostsPerPage 用来挡「旧版残页」：
	// 源站偶尔只返回 1 个楼层的缓存副本，楼层数不足就带缓存击穿参数重试。
	detailFetchAttempts   = 3
	minDetailPostsPerPage = 2
	// defaultDetailCommentPageLimit：连续多少页“纯评论页”后停止翻页。
	// 文学作者区/原创人生区大部分帖子正文只在首楼，后面十几页全是读者回复
	// （thread-11857890 共 13 页，只有第 1 页有正文，其余 12 页 parts=0），
	// 一路翻到底只是白抓。容忍 2 页：既跳过整段评论区，又不会因为章节之间夹了一页回复就截断。
	defaultDetailCommentPageLimit = 2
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

// threadPager 逐页抓正文时判断“评论区到了没有”，到点就不再翻页。
//
// 文学作者区/原创人生区的帖子大多正文只在首楼，后面十几页全是读者回复：
// 实测 thread-11857890 共 13 页、只有第 1 页有正文（20829 字），其余 12 页解析后 parts=0；
// 一路翻到 maxpage 只是白抓，日志里也全是空页。判定口径与 PickBodyNodes 对齐
// （本页有楼主楼层，或本页有“接力正文”楼层，才算有内容），连续
// detailCommentPageLimit 页没有任何可入库楼层就停止翻页。
type threadPager struct {
	author      string
	limit       int
	emptyStreak int
}

func newThreadPager(author string, limit int) *threadPager {
	return &threadPager{author: author, limit: limit}
}

// shouldStop 判断是否要在这一页收工；返回 true 时该页不进入解析。
func (p *threadPager) shouldStop(a *Adapter, pageURL, rawHTML string, pageIndex int) bool {
	if p == nil || p.limit <= 0 {
		return false
	}
	hasContent, pageAuthor := a.threadPageHasContent(rawHTML, p.author)
	if p.author == "" {
		p.author = pageAuthor
	}
	if hasContent {
		p.emptyStreak = 0
		return false
	}
	p.emptyStreak++
	if p.emptyStreak < p.limit {
		log.Printf("crawler-worker-go sis001 detail comment page=%d url=%s streak=%d/%d", pageIndex+1, pageURL, p.emptyStreak, p.limit)
		return false
	}
	log.Printf("crawler-worker-go sis001 detail stop paging url=%s comment_pages=%d pages_kept=%d", pageURL, p.emptyStreak, pageIndex)
	return true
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
	"原创": true, "原創": true, "转帖": true, "轉帖": true,
	"连载": true, "連載": true, "短篇": true, "中篇": true, "长篇": true, "長篇": true,
	// 纯更新状态：`【书名】【更新至第N章】作者：X` 的第二个方括号会被当成书名，
	// 剥掉章号后只剩「更新至」，旧规则没覆盖这种写法，几十本书会被并成 series-更新至。
	"更新": true, "更新中": true, "更新至": true,
	"连载中": true, "連載中": true, "连载至": true, "連載至": true,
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
	authorMetaTokenRe        = regexp.MustCompile(`\s+|UID\s*\d+|文学作者|文學作者|积分\s*\d+|積分\s*\d+|金币\s*\d+|金幣\s*\d+|威望\s*\d+|注册时间|註冊時間|最后登录|最後登錄|个人空间|個人空間|发短消息|發短消息|加为好友|加為好友|当前离线|當前離線`)
	sentenceEndRe            = regexp.MustCompile(`(?:[。！？!?]|\.{1,3})["'”’」』）)\]]*$`)
	postMessageIDRe          = regexp.MustCompile(`id="postmessage_(\d+)"`)
	dividerLineRe            = regexp.MustCompile(`^[\s*＊※=\-_—―─━~～]{6,}$`)
	chapterHeadingRe         = regexp.MustCompile(`^[【\[]?\s*(?:第[\p{Han}0-9]+[章节卷部回集篇]|序章|楔子|番外|后记|完结|未完待续)`)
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

	// 页面 <title> / <h1> 会带 “- 文学作者区 - SiS001! Board - [第一会所 关闭注册]” 这类站点尾巴，
	// 不剥离的话章节名会被污染，甚至整段后缀被当成章节标题入库。
	siteBoardSuffixRe   = regexp.MustCompile(`(?is)\s*-\s*(?:[^\-\n]{0,40}\s*-\s*)?SiS001!?\s*Board\s*(?:-\s*\[[^\]\n]{0,40}\])?\s*$`)
	siteBracketSuffixRe = regexp.MustCompile(`(?is)\s*-\s*\[[^\]\n]{0,40}(?:第一会所|第一會所|关闭注册|關閉註冊)[^\]\n]{0,40}\]\s*$`)

	// 作者在正文开头自带的投稿元信息，例如：
	// 2026/10/15 发表于：sis001 / 是否首发：是 / AI辅助：5% / 字数：11,314
	authorMetaLineRe = regexp.MustCompile(`^(?:(?:\d{4}[/-]\d{1,2}[/-]\d{1,2}|\d{1,2}[/-]\d{1,2}[/-]\d{4})\s*(?:\d{1,2}:\d{2})?\s*)?(?:发表于|發表於)\s*[:：]|^(?:是否首发|是否首發|首发|首發|AI\s*辅助|AI\s*輔助)\s*[:：]`)

	// 逐段剥离作者元信息用的前缀规则；页面 HTML 有时用 <br> 而不是换行分隔，
	// 元信息会和正文黏成一行，此时只剥前缀，不能整行丢弃。
	authorMetaPrefixRules = []*regexp.Regexp{
		regexp.MustCompile(`(?i)^\s*(?:\d{4}[/-]\d{1,2}[/-]\d{1,2}|\d{1,2}[/-]\d{1,2}[/-]\d{4})?\s*(?:\d{1,2}:\d{2})?\s*(?:发表于|發表於)\s*[:：]?\s*`),
		regexp.MustCompile(`(?i)^\s*(?:sis001(?:\.com)?|sis001|第一会所|第一會所|色城|sis)\s*`),
		regexp.MustCompile(`(?i)^\s*(?:是否首发|是否首發|首发|首發)\s*[:：]?\s*[是否]?\s*`),
		regexp.MustCompile(`(?i)^\s*AI\s*辅助\s*[:：]?\s*\d+\s*%?\s*`),
		regexp.MustCompile(`^\s*(?:字数|字數)\s*[:：]?\s*(?:\d{1,3}(?:[,，]\d{3})+|\d{1,6})\s*`),
	}

	// 章节标题后缀 “文 /作者”、行内正文起点、纯装饰线。
	chapterAuthorSuffixRe = regexp.MustCompile(`\s*文\s*/\s*\S{1,20}\s*$`)
	sentenceCutRe         = regexp.MustCompile(`[。！？!?]`)
	sectionColonRe        = regexp.MustCompile(`章节\s*[:：]\s*第?\s*[0-9０-９零〇一二两三四五六七八九十百千]{1,6}`)
	sectionColonSplitRe   = regexp.MustCompile(`章节\s*[:：]\s*`)
)

// 热路径正则：这些原本写在函数里用 regexp.MustCompile 现编译，解析一页要重复编译上千次
// （一层楼要过 IsBodyContentNode / LooksLikeStoryFloor / NodeAuthor 好几遍），统一提到包级。
var (
	inlineSpaceRe         = regexp.MustCompile(`[ \t]+`)
	authorWordCountRe     = regexp.MustCompile(`^.{0,30}作者\s*[:：].{1,80}?字数\s*[:：]?\s*\d+.*$`)
	moderatorNoticeHintRe = regexp.MustCompile(`(?:版主提醒|版主评语|阅读文章|回复|点赞|奖励)`)
	trailingAlnumRe       = regexp.MustCompile(`[A-Za-z0-9]$`)
	leadingAlnumRe        = regexp.MustCompile(`^[A-Za-z0-9]`)
	paragraphSplitRe      = regexp.MustCompile(`\n{2,}`)
	authorNamePrefixRe    = regexp.MustCompile(`^(?:作者|樓主|楼主)\s*[:：]\s*`)
	spaceOnlyRe           = regexp.MustCompile(`\s+`)
)

func New() *Adapter {
	return &Adapter{}
}

func (a *Adapter) Metadata() model.Metadata {
	return model.Metadata{
		Code:            SiteCode,
		AllowedDomains:  []string{"sis001.com"},
		NormalSelectors: []string{"table[id^='threadlist']", ".postmessage", ".t_f", "#threadlist", "#postlist"},
	}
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
	a.replaceRules = rules.ParseReplaceRules(replaceItems)
	tocItems, err := loader(ctx, "toc")
	if err != nil {
		return err
	}
	if len(tocItems) > 0 {
		a.tocRules = rules.ParseTocRules(tocItems)
	}
	// 解析口径（书名清洗 / 章节识别）也走规则库：同 key 覆盖内置默认值。
	// 规则类型在后台叫 `toc-sis`（「SIS001 解析」页签），早期后端只认 `pattern`，
	// 这里先按新名字取，取不到再回退旧名字，保证前后端版本能各自升级。
	patternItems, err := loader(ctx, "toc-sis")
	if err != nil {
		return err
	}
	if len(patternItems) == 0 {
		patternItems, err = loader(ctx, "pattern")
		if err != nil {
			return err
		}
	}
	parsedPatterns := rules.ParsePatternRules(patternItems)
	setActivePatterns(rules.PatternMap(parsedPatterns))
	// 规则命中情况落日志：排查「规则改了为什么不生效」时先看这一行
	log.Printf("crawler-worker-go rules loaded site=%s replace=%d toc=%d pattern=%d",
		a.Metadata().Code, len(a.replaceRules), len(a.tocRules), len(parsedPatterns))
	return nil
}

func (a *Adapter) BuildListURLs(request map[string]any) ([]string, error) {
	scope := mapValue(request, "scope")
	filters := mapValue(scope, "filters")
	// 批量重爬：`filters.startUrls` 传一组帖子地址，一次任务刷新整站小说。
	// 这里只回一个哨兵 URL，具体的 refs 在 DiscoverDetails 里一次性展开（不逐条抓列表页）。
	if len(batchStartURLs(request)) > 0 {
		return []string{batchListURL}, nil
	}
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

// ExtractForumFromHTML 从帖子页 HTML 的面包屑（`forum-334-1.html`）取版块。
func (a *Adapter) ExtractForumFromHTML(rawHTML string) (string, string) {
	doc, err := goquery.NewDocumentFromReader(strings.NewReader(rawHTML))
	if err != nil {
		return "", ""
	}
	return a.ExtractForumFromPage(doc.Selection)
}

// ExtractForumFromPage 取第一个带名字的 `forum-<id>-` 链接作为当前版块。
func (a *Adapter) ExtractForumFromPage(root *goquery.Selection) (string, string) {
	var fid, name string
	root.Find("a[href*='forum-']").EachWithBreak(func(_ int, link *goquery.Selection) bool {
		match := forumIDRe.FindStringSubmatch(attrValue(link, "href"))
		if match == nil {
			return true
		}
		label := strings.TrimSpace(htmltext.CleanText(link.Text()))
		if label == "" {
			return true
		}
		fid, name = match[1], label
		return false
	})
	return fid, name
}

// batchListURL 是批量重爬的哨兵地址：任务里用 `filters.startUrls` 传一组帖子 URL 时，
// BuildListURLs 只回它，由 DiscoverDetails 一次性展开成 refs（逐条抓列表页没有意义，
// 6000 条地址还会白白吃掉每条 1.5s 的翻页间隔）。
const batchListURL = BaseURL + "/forum/batch-refresh"

// batchStartURLs 取任务里配置的批量帖子地址（去空、去重，保持原顺序）。
func batchStartURLs(request map[string]any) []string {
	raw := stringSliceValue(mapValue(mapValue(request, "scope"), "filters"), "startUrls")
	if len(raw) == 0 {
		return nil
	}
	result := make([]string, 0, len(raw))
	seen := make(map[string]bool, len(raw))
	for _, item := range raw {
		value := strings.TrimSpace(item)
		if value == "" || seen[value] {
			continue
		}
		seen[value] = true
		result = append(result, value)
	}
	return result
}

// batchDetailRefs 把批量地址展开成详情 ref；解析不出 tid 的地址直接跳过。
func (a *Adapter) batchDetailRefs(request map[string]any) []model.DetailRef {
	urls := batchStartURLs(request)
	refs := make([]model.DetailRef, 0, len(urls))
	seen := make(map[string]bool, len(urls))
	for _, raw := range urls {
		ref := a.DetailRefFromURL(a.NormalizeURL(raw))
		if ref.SourceID == "" || seen[ref.SourceID] {
			continue
		}
		seen[ref.SourceID] = true
		refs = append(refs, ref)
	}
	return refs
}

// EnumerateListURLs 展开「全部」列表页：先抓每个版块第一页，从分页链接里取最大页码，
// 再生成 1..N 个列表页。没有这个实现时 BuildListURLs 在「全部」模式下只会返回第一页，
// 任务里就表现为「抓取列表页 1/1」。
func (a *Adapter) EnumerateListURLs(ctx context.Context, page playwright.Page, request map[string]any) ([]string, error) {
	firstPages, err := a.BuildListURLs(request)
	if err != nil {
		return nil, err
	}
	urls := make([]string, 0, len(firstPages))
	for _, firstPage := range firstPages {
		forumID, _, ok := parseForumPageURL(firstPage)
		if !ok {
			urls = append(urls, firstPage)
			continue
		}
		listHTML, err := a.fetchListPageHTML(ctx, page, firstPage, request)
		if err != nil {
			return nil, err
		}
		lastPage := maxForumPageNo(listHTML, forumID)
		for pageNo := 1; pageNo <= lastPage; pageNo++ {
			urls = append(urls, fmt.Sprintf("%s/forum-%s-%d.html", BaseURL, forumID, pageNo))
		}
		log.Printf("crawler-worker-go sis001 list pages forum=%s total=%d", forumID, lastPage)
	}
	return urls, nil
}

// fetchListPageHTML 用与 DiscoverDetails 相同的双通道取列表页 HTML。
func (a *Adapter) fetchListPageHTML(ctx context.Context, page playwright.Page, rawURL string, request map[string]any) (string, error) {
	if a.UseDirectHTTP(request) {
		return a.FetchHTTP(ctx, rawURL, request)
	}
	if page == nil {
		return "", fmt.Errorf("浏览器页面不可用，无法展开列表页")
	}
	if _, err := page.Goto(rawURL, playwright.PageGotoOptions{WaitUntil: playwright.WaitUntilStateDomcontentloaded}); err != nil {
		return "", err
	}
	if _, err := a.EnsurePageReady(ctx, page, rawURL, request); err != nil {
		return "", err
	}
	return page.Content()
}

var forumPageURLRe = regexp.MustCompile(`(?i)/forum-(\d+)-(\d+)\.html`)

// parseForumPageURL 从列表页 URL 解析版块 ID 与页码。
func parseForumPageURL(rawURL string) (string, int, bool) {
	match := forumPageURLRe.FindStringSubmatch(rawURL)
	if len(match) != 3 {
		return "", 0, false
	}
	pageNo, err := strconv.Atoi(match[2])
	if err != nil {
		return "", 0, false
	}
	return match[1], pageNo, true
}

// maxForumPageNo 从列表页 HTML 里取该版块的最大页码；分页条会输出
// forum-<fid>-<n>.html 形式的链接，取最大值即可覆盖“末页”入口。
func maxForumPageNo(listHTML, forumID string) int {
	pattern := regexp.MustCompile(`(?i)forum-` + regexp.QuoteMeta(forumID) + `-(\d+)\.html`)
	lastPage := 1
	for _, match := range pattern.FindAllStringSubmatch(listHTML, -1) {
		pageNo, err := strconv.Atoi(match[1])
		if err != nil {
			continue
		}
		if pageNo > lastPage {
			lastPage = pageNo
		}
	}
	if lastPage > maxForumListPages {
		lastPage = maxForumListPages
	}
	return lastPage
}

func (a *Adapter) DiscoverDetails(ctx context.Context, page playwright.Page, currentURL string, request map[string]any) ([]model.DetailRef, error) {
	if currentURL == batchListURL {
		return a.batchDetailRefs(request), nil
	}
	if a.IsThreadURL(currentURL) {
		ref := a.DetailRefFromURL(currentURL)
		if ref.SourceID == "" {
			return nil, nil
		}
		return []model.DetailRef{ref}, nil
	}
	if a.UseDirectHTTP(request) {
		rawHTML, err := a.FetchHTTP(ctx, currentURL, request)
		if err != nil {
			return nil, err
		}
		return a.ExtractDetailRefs(rawHTML, currentURL, request)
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
	if a.UseDirectHTTP(request) {
		if len(ref.ChapterRefs) > 0 {
			return a.ParseGroupedDetailHTTP(ctx, ref, request)
		}
		return a.FetchAndParseDetailHTTP(ctx, ref, request)
	}
	if len(ref.ChapterRefs) > 0 {
		return a.ParseGroupedDetail(ctx, page, ref, request)
	}
	return a.FetchAndParseSingleDetail(ctx, page, ref, request)
}

// UA / Accept-Language / Client Hints 一律由 CDP 从 profile 浏览器实时读取
// （见 browser.ReadProfileSession），不要在这里写死：写死版本一旦和浏览器不一致，
// cf_clearance 就会失效并被人机验证拦下。

// UseDirectHTTP 判断本次任务是否走 HTTP 直连。
// Cookie 是运行时实时读取的（CloakBrowser profile → httpx.CookieProvider），
// 只要开关打开并且「有实时来源或环境变量兜底」就走直连，不再要求环境变量必须配 Cookie。
func (a *Adapter) UseDirectHTTP(request map[string]any) bool {
	enabled, _ := request["_http_direct_enabled"].(bool)
	if !enabled {
		return false
	}
	if provider, ok := request["_http_cookie_provider"].(*httpx.CookieProvider); ok && provider != nil {
		return true
	}
	cookie, _ := request["_http_cookie"].(string)
	return strings.TrimSpace(cookie) != ""
}

// HTTPCookieDomain 告诉公共 Cookie 组件 SIS001 Cookie 所属的域名。
func (a *Adapter) HTTPCookieDomain() string { return "sis001" }

// requestHeaders 取 pipeline 从 CDP 浏览器注入的请求头基线。
func requestHeaders(request map[string]any) map[string]string {
	headers, _ := request["_http_headers"].(map[string]string)
	return headers
}

// requestRecover 取 pipeline 注入的"过验证并回读 Cookie"回调。
func requestRecover(request map[string]any) func(context.Context, string) (string, error) {
	recoverFn, _ := request["_http_recover"].(func(context.Context, string) (string, error))
	return recoverFn
}

// fetchDetailPageHTML 抓详情页，并挡掉站点间歇性返回的「旧版残页」。
// 实测 thread-10042417：同一个请求连发 5 次，有 1 次只返回 1 个楼层（157KB），
// 其余 4 次是完整的 10 个楼层（1.35MB）——这是源站/缓存层的不一致，HTTP 200 不带任何错误。
// 残页会让整本书只剩后半截，所以楼层数不足时带缓存击穿参数重试，取楼层最多的那份。
func (a *Adapter) fetchDetailPageHTML(ctx context.Context, rawURL string, request map[string]any) (string, error) {
	return a.fetchDetailWithRetry(rawURL, func(target string) (string, error) {
		return a.FetchHTTP(ctx, target, request)
	})
}

func (a *Adapter) fetchDetailWithRetry(rawURL string, fetch func(string) (string, error)) (string, error) {
	var best string
	bestPosts := -1
	var lastErr error
	for attempt := 0; attempt < detailFetchAttempts; attempt++ {
		target := rawURL
		if attempt > 0 {
			target = cacheBustURL(rawURL)
		}
		body, err := fetch(target)
		if err != nil {
			lastErr = err
			if best != "" {
				break
			}
			continue
		}
		posts := countThreadPosts(body)
		if posts > bestPosts {
			best, bestPosts = body, posts
		}
		if posts >= minDetailPostsPerPage {
			return best, nil
		}
	}
	if best == "" {
		if lastErr != nil {
			return "", lastErr
		}
		return "", fmt.Errorf("SIS001 详情页抓取失败: %s", rawURL)
	}
	if bestPosts < minDetailPostsPerPage {
		log.Printf("crawler-worker-go sis001 detail page still suspicious url=%s posts=%d", rawURL, bestPosts)
	}
	return best, nil
}

// countThreadPosts 数页面里有多少个不同的楼层（页面会为同一楼层输出两个同 id 的 div）。
func countThreadPosts(rawHTML string) int {
	seen := map[string]bool{}
	for _, match := range postMessageIDRe.FindAllStringSubmatch(rawHTML, -1) {
		seen[match[1]] = true
	}
	return len(seen)
}

// cacheBustURL 追加一次性参数，绕开源站的旧缓存副本（Discuz 会忽略未知查询参数）。
func cacheBustURL(rawURL string) string {
	separator := "?"
	if strings.Contains(rawURL, "?") {
		separator = "&"
	}
	return rawURL + separator + "_=" + strconv.FormatInt(time.Now().UnixNano(), 10)
}

// FetchHTTP 用 Cookie + 固定 UA + 代理直接抓 HTML，不启动浏览器。
// 命中 Cloudflare 验证页时由 httpx.Fetcher 自动刷新 Cookie 并重试一次。
func (a *Adapter) FetchHTTP(ctx context.Context, rawURL string, request map[string]any) (string, error) {
	userAgent, _ := request["_http_user_agent"].(string)
	proxyAddr, _ := request["_http_proxy"].(string)
	provider, _ := request["_http_cookie_provider"].(*httpx.CookieProvider)
	if provider == nil {
		if fallback, _ := request["_http_cookie"].(string); fallback != "" {
			provider = httpx.NewCookieProvider(httpx.StaticCookieSource{Value: fallback}, 0)
		}
	}
	fetcher := &httpx.Fetcher{
		UserAgent:   userAgent,
		Proxy:       proxyAddr,
		Cookies:     provider,
		IsChallenge: a.looksLikeChallengePage,
		Referer:     BaseURL + "/",
		Headers:     requestHeaders(request),
		Recover:     requestRecover(request),
	}
	pageHTML, status, err := fetcher.Get(ctx, rawURL)
	if err != nil {
		return "", err
	}
	if status == http.StatusOK && !a.looksLikeChallengePage(pageHTML) {
		return pageHTML, nil
	}
	if status == http.StatusOK || status == http.StatusForbidden || status == http.StatusServiceUnavailable {
		return "", &verification.RequiredError{Message: fmt.Sprintf(
			"SIS001 返回人机验证页（HTTP %d）：%s；worker 会通过公共 Cookie 组件实时读取新 Cookie，"+
				"CRAWLER_SIS001_COOKIE 只是读不到时的兜底。URL: %s", status, a.verificationProfileHint(request), rawURL)}
	}
	return "", fmt.Errorf("SIS001 请求失败: HTTP %d %s", status, rawURL)
}

// verificationProfileHint 说明该去哪过一次人机验证。
// 会话由任务创建时选择（sessionProfileId/browserProfileId），站点配置的 profile 只是兜底，
// 所以这里必须按本次请求实际使用的引用动态给出，不能写死某个 crawler-sis001-* 名字。
func (a *Adapter) verificationProfileHint(request map[string]any) string {
	if ref := browserProfileRef(request); ref != "" {
		return fmt.Sprintf("请在任务所选 CloakBrowser 会话（%s）里过一次验证", ref)
	}
	if optionsEnabled, ok := request["_http_direct_enabled"].(bool); ok && optionsEnabled {
		return "任务未指定 CloakBrowser 会话且当前是 HTTP 直连模式，" +
			"请在「站点设置 → 站点参数」打开「使用浏览器」并选择会话，或提供 CRAWLER_SIS001_COOKIE"
	}
	return "请在 CloakBrowser 会话里过一次验证"
}

// browserProfileRef 取本次任务实际使用的会话引用：优先任务里选的会话，其次站点配置的兜底 profile。
func browserProfileRef(request map[string]any) string {
	if options, ok := request["options"].(map[string]any); ok {
		for _, key := range []string{"sessionProfileId", "browserProfileId"} {
			if value, _ := options[key].(string); strings.TrimSpace(value) != "" {
				return strings.TrimSpace(value)
			}
		}
	}
	for _, key := range []string{"sessionProfileId", "browserProfileId", "_site_profile_id"} {
		if value, _ := request[key].(string); strings.TrimSpace(value) != "" {
			return strings.TrimSpace(value)
		}
	}
	return ""
}

// looksLikeChallengePage 先看页面里有没有正文结构：正常帖子/列表页即使带 Cloudflare 的
// challenge-platform 脚本引用，也不能当成验证页；Discuz 的“提示信息/未定义操作”页也不是验证页。
func (a *Adapter) looksLikeChallengePage(pageHTML string) bool {
	if hasForumContent(pageHTML) || isForumNoticePage(pageHTML) {
		return false
	}
	lowered := strings.ToLower(pageHTML)
	for _, marker := range []string{"cf-mitigated", "just a moment", "attention required", "verify you are human", "challenges.cloudflare.com", "cf_chl_opt", "challenge-form", "enable javascript and cookies"} {
		if strings.Contains(lowered, marker) {
			return true
		}
	}
	return false
}

func hasForumContent(pageHTML string) bool {
	for _, marker := range []string{`id="postmessage_`, `id="normalthread_`, `id="stickthread_`, `id="threadlist"`, `class="postmessage`} {
		if strings.Contains(pageHTML, marker) {
			return true
		}
	}
	return false
}

// isForumNoticePage 识别 Discuz 的提示页（例如超出页数的 “未定义操作，请返回”）。
func isForumNoticePage(pageHTML string) bool {
	if !strings.Contains(pageHTML, "提示信息") {
		return false
	}
	for _, marker := range []string{"未定义操作", "指定的主题不存在", "返回上一页", "无权"} {
		if strings.Contains(pageHTML, marker) {
			return true
		}
	}
	return false
}

// FetchAndParseDetailHTTP 逐页 HTTP 抓正文，再复用同一套解析逻辑。
func (a *Adapter) FetchAndParseDetailHTTP(ctx context.Context, ref model.DetailRef, request map[string]any) ([]model.Article, error) {
	pages, err := a.crawlThreadPages(ctx, ref, request, func(ctx context.Context, rawURL string) (string, error) {
		return a.fetchDetailPageHTML(ctx, rawURL, request)
	})
	if err != nil {
		return nil, err
	}
	return a.ParseSingleDetailPages(ref, pages)
}

// crawlThreadPages 逐页抓帖子正文：浏览器通道与 HTTP 直连通道共用同一套翻页与收工判定。
func (a *Adapter) crawlThreadPages(ctx context.Context, ref model.DetailRef, request map[string]any, fetch func(context.Context, string) (string, error)) ([]detailPage, error) {
	visited := map[string]bool{}
	pages := make([]detailPage, 0)
	pager := newThreadPager(ref.Author, a.DetailCommentPageLimit(request))
	currentURL := ref.SourceURL
	for currentURL != "" && !visited[currentURL] {
		visited[currentURL] = true
		rawHTML, err := fetch(ctx, currentURL)
		if err != nil {
			return nil, err
		}
		if !hasForumContent(rawHTML) {
			// 超出实际页数时论坛返回“提示信息/未定义操作”页，视为翻页结束。
			break
		}
		if pager.shouldStop(a, currentURL, rawHTML, len(pages)) {
			break
		}
		pages = append(pages, detailPage{URL: currentURL, RawHTML: rawHTML})
		nextURL, err := a.NextThreadPageURL(rawHTML, currentURL, ref.SourceID)
		if err != nil {
			return nil, err
		}
		currentURL = nextURL
	}
	return pages, nil
}

// ParseGroupedDetailHTTP 是 ParseGroupedDetail 的 HTTP 直连版本。
func (a *Adapter) ParseGroupedDetailHTTP(ctx context.Context, ref model.DetailRef, request map[string]any) ([]model.Article, error) {
	sources := make([]groupedChapterSource, 0, len(ref.ChapterRefs))
	for _, chapterRef := range ref.ChapterRefs {
		articles, err := a.FetchAndParseDetailHTTP(ctx, chapterRef, request)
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
func (a *Adapter) FetchAndParseSingleDetail(ctx context.Context, page playwright.Page, ref model.DetailRef, request map[string]any) ([]model.Article, error) {
	pages, err := a.FetchDetailPages(ctx, page, ref, request)
	if err != nil {
		return nil, err
	}
	return a.ParseSingleDetailPages(ref, pages)
}

func (a *Adapter) FetchDetailPages(ctx context.Context, page playwright.Page, ref model.DetailRef, request map[string]any) ([]detailPage, error) {
	return a.crawlThreadPages(ctx, ref, request, func(ctx context.Context, rawURL string) (string, error) {
		if _, err := page.Goto(rawURL, playwright.PageGotoOptions{WaitUntil: playwright.WaitUntilStateDomcontentloaded}); err != nil {
			return "", err
		}
		readyPage, err := a.EnsurePageReady(ctx, page, rawURL, request)
		if err != nil {
			return "", err
		}
		page = readyPage
		select {
		case <-ctx.Done():
			return "", ctx.Err()
		default:
		}
		return page.Content()
	})
}

func (a *Adapter) EnsurePageReady(ctx context.Context, page playwright.Page, url string, request map[string]any) (playwright.Page, error) {
	ensure, ok := request["_ensure_page_ready"].(func(context.Context, playwright.Page, string, []string) (playwright.Page, error))
	if !ok {
		return page, nil
	}
	return ensure(ctx, page, url, a.Metadata().NormalSelectors)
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
		// 首页除了“推荐主题”区，还有“版块主题”的普通帖；只取推荐区会漏掉首页普通帖。
		rows = a.RecommendedTopicRows(doc.Selection, fid)
		if normal := doc.Find("tbody[id^='normalthread_']"); normal.Length() > 0 {
			rows = rows.AddSelection(normal)
		}
		if includeSticky {
			if sticky := doc.Find("tbody[id^='stickthread_']"); sticky.Length() > 0 {
				rows = rows.AddSelection(sticky)
			}
		}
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
		title := a.CleanThreadTitle(link.Text())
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

// ThreadPage 是一页已经抓取好的帖子 HTML，供离线复算 / API 直连复用。
type ThreadPage struct {
	URL     string
	RawHTML string
}

// ParseThreadPages 解析多页帖子：调用方已经拿到各页 HTML 时使用，
// 与 worker 在线抓取（FetchDetailPages + ParseSingleDetailPages）结果一致。
func (a *Adapter) ParseThreadPages(ref model.DetailRef, pages []ThreadPage) ([]model.Article, error) {
	items := make([]detailPage, 0, len(pages))
	for _, page := range pages {
		items = append(items, detailPage{URL: page.URL, RawHTML: page.RawHTML})
	}
	return a.ParseSingleDetailPages(ref, items)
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
	// 重爬任务（逐帖 CRAWL_DETAIL / 批量刷新）没有列表页，ref 里没有版块信息；
	// 从帖子页的面包屑里补回来，否则保存时会把已有的 forumId/forumName/category 清空。
	if ref.ForumID == "" || ref.ForumName == "" {
		if fid, forumName := a.ExtractForumFromHTML(pages[0].RawHTML); fid != "" {
			if ref.ForumID == "" {
				ref.ForumID = fid
			}
			if ref.ForumName == "" {
				ref.ForumName = forumName
			}
		}
	}
	// 列表页标题只作兜底：同样先过标题管线，避免 `[分类]【书名】【更新至…】` 整串进库
	title := firstNonEmpty(a.ArticleTitleFromThreadTitle(ref.Title), ref.Title, "SIS001 "+ref.SourceID)
	author := ref.Author
	rawParts := make([]string, 0)
	pageURLs := make([]string, 0, len(pages))
	for index, pageData := range pages {
		pageURLs = append(pageURLs, pageData.URL)
		pageTitle, pageAuthor, pageParts, err := a.ExtractDetailPageParts(pageData.RawHTML, author)
		if err != nil {
			return nil, err
		}
		// 排查「某帖只抓到后半本」时先看这一行：页面里认出几个楼层、切出多少字符。
		pageChars := 0
		for _, part := range pageParts {
			pageChars += len([]rune(part))
		}
		log.Printf("crawler-worker-go sis001 detail page=%d url=%s parts=%d chars=%d", index+1, pageData.URL, len(pageParts), pageChars)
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
	title = a.CleanThreadTitle(title)
	if err := a.RejectVerificationHTML(doc.Selection, title, rawHTML, ""); err != nil {
		return "", "", nil, err
	}
	pageAuthor := a.ExtractAuthor(doc.Selection)
	author := firstNonEmpty(pageAuthor, fallbackAuthor)
	postNodes := doc.Find("div[id^='postmessage_']")
	// 过滤楼层时优先用已知的帖子作者：翻页后第一楼可能是读者，
	// 不能把读者当成楼主。
	threadAuthor := firstNonEmpty(fallbackAuthor, pageAuthor)
	// 首页还不知道楼主是谁，允许退回“所有长帖都收”；后续页已知楼主，
	// 找不到楼主楼层就说明是纯评论页，整页丢弃。
	bodyNodes := a.PickBodyNodes(doc.Selection, postNodes, threadAuthor, fallbackAuthor == "")
	rawParts := make([]string, 0, bodyNodes.Length())
	bodyNodes.Each(func(_ int, node *goquery.Selection) {
		a.RemoveForumNoiseNodes(node)
		rawParts = append(rawParts, outerHTML(node))
	})
	return title, author, rawParts, nil
}

// FallbackChapters splits text by length when no chapter marker exists, so the article still has chapters.
func (a *Adapter) FallbackChapters(ref model.DetailRef, contentText, author string) []model.Chapter {
	if !a.HasMeaningfulContentText(contentText) || htmltext.WordCount(contentText) < 500 {
		return nil
	}
	paragraphs := strings.Split(contentText, "\n\n")
	parts := make([]string, 0)
	var builder strings.Builder
	count := 0
	flush := func() {
		if count == 0 {
			return
		}
		parts = append(parts, strings.TrimSpace(builder.String()))
		builder.Reset()
		count = 0
	}
	for _, paragraph := range paragraphs {
		value := strings.TrimSpace(paragraph)
		if value == "" {
			continue
		}
		builder.WriteString(value + "\n\n")
		count += len([]rune(value))
		if count >= fallbackChapterSize {
			flush()
		}
	}
	flush()
	if len(parts) == 0 {
		return nil
	}
	chapters := make([]model.Chapter, 0, len(parts))
	for index, part := range parts {
		title := fmt.Sprintf("第%d章", index+1)
		chapters = append(chapters, model.Chapter{
			SourceID:        fmt.Sprintf("%s_part%d", ref.SourceID, index+1),
			ChapterNo:       index + 1,
			Title:           title,
			ContentText:     part,
			ContentHTML:     a.ContentTextToHTML(part),
			ContentMarkdown: part,
			ContentHash:     htmltext.ContentHash(title, author, part),
			SourceURL:       fmt.Sprintf("%s#part%d", ref.SourceURL, index+1),
		})
	}
	return chapters
}

func (a *Adapter) BuildSingleArticle(ref model.DetailRef, title, author string, rawParts, pageURLs []string) ([]model.Article, error) {
	contentText, contentHTML, contentMarkdown := htmltext.CleanHTML(strings.Join(rawParts, "\n"))
	contentText = a.NormalizeForumContentText(contentText)
	contentText = a.ApplyContentRules(contentText)
	if !a.HasMeaningfulContentText(contentText) {
		return []model.Article{}, nil
	}
	// R11：书名优先取括号系列名（`【烈火凤凰】外传：…` → `烈火凤凰`），
	// 取不到时再用整理后的完整标题；都不可用才退回正文推断。
	articleTitle := a.ArticleTitleFromThreadTitle(title)
	if a.IsWeakArticleTitle(articleTitle) {
		switch clean, weak := a.NormalizeThreadTitle(title, author); {
		case !weak:
			articleTitle = clean
		default:
			if derived := a.TitleFromContent(contentText); derived != "" && !a.IsWeakArticleTitle(derived) {
				articleTitle = derived
			} else {
				articleTitle = firstNonEmpty(strings.TrimSpace(a.CleanThreadTitle(title)), title)
			}
		}
	}
	// 作者常在编辑器里按字数硬折行，正文文本已在 NormalizeForumContentText 里合并；
	// 这里按同一份文本重建 HTML，避免阅读端渲染原 HTML 时“不满一行就换行”。
	contentHTML = a.ContentTextToHTML(contentText)
	contentMarkdown = contentText
	chapters, chapterContentText := a.BuildChaptersFromContent(ref, title, author, contentText)
	if chapterContentText != contentText {
		contentText = chapterContentText
		contentHTML = a.ContentTextToHTML(contentText)
		contentMarkdown = contentText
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
	// 梗概/目录/人物帖：整帖存为简介，不当正文分章（§B3.4）。
	if IsSynopsisArticle(article) {
		article.Chapters = nil
		article.Intro = contentText
		article.Metadata["chapterThreadRole"] = "synopsis"
		article.Metadata["synopsisThreadId"] = ref.SourceID
	}
	return []model.Article{article}, nil
}

// LeadingChapterHeading 返回正文首段，仅当首段本身就是章节行（“第…章”或“71资本魔术”这类短标题）。
func (a *Adapter) LeadingChapterHeading(contentText string) string {
	first := strings.TrimSpace(strings.SplitN(contentText, "\n\n", 2)[0])
	if first == "" || len([]rune(first)) > 120 {
		return ""
	}
	if chapterHeadingRe.MatchString(a.NormalizeContentWidth(first)) || a.IsBareChapterHeading(first) {
		return first
	}
	return ""
}

// StripLeadingChapterHeading 去掉正文开头重复的章节标题：标题已经由章节表承载，
// 正文不应再从 “71资本魔术初冬的江洲港…” 这种粘连文本开始。
func (a *Adapter) StripLeadingChapterHeading(contentText string, parsed *ParsedSeriesChapter) string {
	parts := strings.SplitN(contentText, "\n\n", 2)
	first := strings.TrimSpace(parts[0])
	rest := ""
	if len(parts) == 2 {
		rest = strings.TrimSpace(parts[1])
	}
	if first == "" {
		return contentText
	}
	if chapterHeadingRe.MatchString(a.NormalizeContentWidth(first)) {
		if rest != "" {
			return rest
		}
		return contentText
	}
	if parsed == nil || strings.TrimSpace(parsed.ChapterTitle) == "" {
		return contentText
	}
	remainder, ok := cutPrefixIgnoringSpaces(first, parsed.ChapterTitle)
	if !ok {
		return contentText
	}
	remainder = strings.TrimLeft(remainder, " :：,，、|/-—_")
	switch {
	case remainder == "" && rest != "":
		return rest
	case remainder == "":
		return contentText
	case rest != "":
		return remainder + "\n\n" + rest
	default:
		return remainder
	}
}

// SingleChapterFromTitle 推断单章帖的章节号与章节标题：正文里的章节行优先，
// 其次是帖子标题解析出的章号。
func (a *Adapter) SingleChapterFromTitle(heading string, parsed *ParsedSeriesChapter) (int, string) {
	if heading != "" && chapterHeadingRe.MatchString(a.NormalizeContentWidth(heading)) {
		if no := a.ChapterNumberFromHeading(heading); no > 0 && no < 100000 {
			return no, heading
		}
	}
	if parsed != nil && parsed.ChapterNo > 0 && parsed.ChapterNo < 100000 {
		return parsed.ChapterNo, firstNonEmpty(parsed.ChapterTitle, heading)
	}
	return 0, ""
}

// cutPrefixIgnoringSpaces 忽略空白地把 prefix 从 s 开头切掉，返回剩余文本。
func cutPrefixIgnoringSpaces(s, prefix string) (string, bool) {
	target := []rune(removeSpaces(prefix))
	if len(target) == 0 {
		return s, false
	}
	runes := []rune(s)
	matched := 0
	position := 0
	for position < len(runes) && matched < len(target) {
		current := runes[position]
		position++
		if unicode.IsSpace(current) {
			continue
		}
		if current != target[matched] {
			return s, false
		}
		matched++
	}
	if matched != len(target) {
		return s, false
	}
	return string(runes[position:]), true
}

func (a *Adapter) BuildGroupedArticle(ref model.DetailRef, sources []groupedChapterSource) model.Article {
	chapters := make([]model.Chapter, 0, len(sources))
	chapterTextParts := make([]string, 0, len(sources))
	chapterHTMLParts := make([]string, 0, len(sources))
	sourcePageURLs := make([]string, 0)
	chapterSources := make([]map[string]any, 0, len(sources))
	synopsisParts := make([]string, 0)
	synopsisThreads := make([]any, 0)
	author := ref.Author
	sequenceNo := 0
	seenText := make(map[string]bool, len(sources))
	// 合并后的书名，同时用来剥掉各章标题里重复的书名前缀（循环后还会复用它当文章标题）。
	bookTitle := firstNonEmpty(a.ArticleTitleFromThreadTitle(ref.SeriesTitle), a.ArticleTitleFromThreadTitle(ref.Title))
	if a.IsWeakArticleTitle(bookTitle) {
		bookTitle = firstNonEmpty(ref.SeriesTitle, ref.Title)
	}
	for _, source := range sources {
		article := source.Article
		if author == "" {
			author = article.Author
		}
		articlePageURLs := stringSliceFromAny(article.Metadata["sourcePageUrls"])
		sourcePageURLs = append(sourcePageURLs, articlePageURLs...)
		// 梗概/目录/人物帖不参与系列章节合并，整帖内容转存为简介（§B3.4）。
		if IsSynopsisArticle(article) {
			if text := strings.TrimSpace(article.ContentText); text != "" {
				synopsisParts = append(synopsisParts, text)
			}
			synopsisThreads = append(synopsisThreads, source.Ref.SourceID)
			continue
		}
		// 帖子内部已经切出多章时（`正文001楔子` 这类），保留帖子自己的章节结构，
		// 而不是把整帖当成一章——否则合并后的章名/分章会全部丢失。
		inner := article.Chapters
		if len(inner) <= 1 {
			inner = []model.Chapter{{
				Title:       source.Ref.ChapterTitle,
				ContentText: article.ContentText,
				ContentHTML: article.ContentHTML,
			}}
		}
		for _, chapter := range inner {
			text := strings.TrimSpace(chapter.ContentText)
			if text == "" {
				continue
			}
			// 同一系列里可能有重复转载的帖子，正文完全一样就只留一份
			dedupeKey := strings.ReplaceAll(strings.ReplaceAll(strings.ReplaceAll(text, " ", ""), "　", ""), "\n", "")
			if seenText[dedupeKey] {
				continue
			}
			seenText[dedupeKey] = true
			sequenceNo++
			chapterNo := source.Ref.ChapterNo
			if ref.GroupedByTitle || len(article.Chapters) > 1 || chapterNo == 0 {
				chapterNo = sequenceNo
			}
			chapterTitle := strings.TrimSpace(chapter.Title)
			if chapterTitle == "" || chapterTitle == article.Title {
				chapterTitle = firstNonEmpty(strings.TrimSpace(source.Ref.ChapterTitle), fmt.Sprintf("第%d章", sequenceNo))
			}
			chapterTitle = a.StripBookTitlePrefix(chapterTitle, bookTitle)
			chapterHTML := firstNonEmpty(chapter.ContentHTML, a.ContentTextToHTML(text))
			chapterSourceID := source.Ref.SourceID
			if sequenceNo > 1 {
				chapterSourceID = fmt.Sprintf("%s_c%d", source.Ref.SourceID, chapterNo)
			}
			chapters = append(chapters, model.Chapter{
				SourceID:        chapterSourceID,
				ChapterNo:       chapterNo,
				Title:           chapterTitle,
				ContentText:     text,
				ContentHTML:     chapterHTML,
				ContentMarkdown: text,
				ContentHash:     htmltext.ContentHash(chapterTitle, article.Author, text),
				SourceURL:       source.Ref.SourceURL,
			})
			chapterTextParts = append(chapterTextParts, chapterTitle+"\n\n"+text)
			if chapterHTML != "" {
				chapterHTMLParts = append(chapterHTMLParts, "<h2>"+html.EscapeString(chapterTitle)+"</h2>\n"+chapterHTML)
			}
			chapterSources = append(chapterSources, map[string]any{
				"threadId":       source.Ref.SourceID,
				"sourceUrl":      source.Ref.SourceURL,
				"chapterNo":      chapterNo,
				"title":          chapterTitle,
				"sourcePageUrls": articlePageURLs,
			})
		}
	}
	// 系列合并时的书名：`ref.SeriesTitle` / `ref.Title` 都是原始标题串，
	// 同样要过一遍详情页标题管线（R10–R18），否则会把 `[分类]【书名】…` 整串写库。
	title := bookTitle
	if a.IsWeakArticleTitle(title) {
		title = firstNonEmpty(ref.SeriesTitle, ref.Title, "SIS001 "+ref.SourceID)
	}
	contentText := strings.Join(chapterTextParts, "\n\n")
	contentHTML := strings.Join(chapterHTMLParts, "\n")
	intro := a.ExtractIntro(contentText)
	metadata := map[string]any{
		"parser":                   "Sis001ForumNovelAdapter",
		"threadId":                 ref.SourceID,
		"forumId":                  ref.ForumID,
		"commentsMixedIntoContent": false,
		"groupedChapterThreads":    true,
		"chapterThreadCount":       len(ref.ChapterRefs),
		"sourcePageCount":          len(sourcePageURLs),
		"sourcePageUrls":           sourcePageURLs,
		"chapterSources":           chapterSources,
	}
	if len(synopsisParts) > 0 {
		synopsisText := strings.TrimSpace(strings.Join(synopsisParts, "\n\n"))
		if intro == "" {
			intro = synopsisText
		} else {
			// 已有简介时追加到 metadata.synopsis，不覆盖正文推断出的简介。
			metadata["synopsis"] = synopsisText
		}
		metadata["chapterThreadRole"] = "synopsis"
		metadata["synopsisThreadIds"] = synopsisThreads
	}
	return model.Article{
		SiteCode:        SiteCode,
		SourceID:        ref.SourceID,
		SourceURL:       ref.SourceURL,
		ForumID:         ref.ForumID,
		ForumName:       ref.ForumName,
		Title:           title,
		Author:          author,
		Category:        ref.ForumName,
		Intro:           intro,
		WordCount:       htmltext.WordCount(contentText),
		ContentText:     contentText,
		ContentHTML:     contentHTML,
		ContentMarkdown: contentText,
		ContentHash:     htmltext.ContentHash(title, author, contentText),
		SourceUpdatedAt: timeutil.ToNaiveLocalISO(ref.SourceUpdatedAt),
		Tags:            tagsFromForum(ref.ForumName),
		Chapters:        chapters,
		Metadata:        a.WithSourceUpdateMetadata(ref, metadata),
	}
}

// CleanThreadTitle 去掉页面标题里的站点尾巴，避免 “- 文学作者区 - SiS001! Board - [第一会所 关闭注册]”
// 被当成章节名或小说名的一部分。
func (a *Adapter) CleanThreadTitle(title string) string {
	text := strings.TrimSpace(htmltext.CleanText(title))
	for i := 0; i < 3; i++ {
		next := strings.TrimSpace(siteBracketSuffixRe.ReplaceAllString(text, ""))
		next = strings.TrimSpace(siteBoardSuffixRe.ReplaceAllString(next, ""))
		if next == text {
			break
		}
		text = next
	}
	return text
}

func (a *Adapter) ArticleTitleFromThreadTitle(title string) string {
	if parsed := a.ParseSeriesChapterTitle(title); parsed != nil && parsed.SeriesTitle != "" {
		if !a.IsWeakArticleTitle(parsed.SeriesTitle) {
			return parsed.SeriesTitle
		}
	}
	text := a.CleanThreadTitle(title)
	if text == "" {
		return ""
	}
	text = a.StripCategoryTagPrefix(text, "")
	text = balanceBrackets(text)
	// R12：`【书名】【更新至…】`、`【书名】[带插图全文]#4 …` 这种多括号写法，
	// 第一个非状态括号里的内容才是书名。
	if title := a.TitleFromLeadingBrackets(text); title != "" {
		return title
	}
	if info := a.leadingBracketSeriesInfo(text); info != nil {
		// R12：括号后面确实还跟着章节/副题时，括号里的才是书名；
		// 整串只有一对括号（`【三个快枪手】`）交给下面的整体脱壳处理。
		if strings.TrimSpace(text[info.end:]) != "" {
			// 括号内的书名也可能还带着 ASCII 标签（`【[p.o.s]淫奇抄之锁情咒】`）
			return a.StripCategoryTagPrefix(info.title, "")
		}
	}
	text = a.stripLeadingCategoryTags(text)
	text = patternFor(keyTitleAuthorSuffix).ReplaceAllString(text, "")
	text = patternFor(keyTitleRangeSuffix).ReplaceAllString(text, "")
	text = a.stripTrailingStatus(text)
	text = unwrapWholeBracket(text)
	// R11：`主名--副题` 只拆不并，小说名取主名。
	if main, _ := SplitMainSubtitle(text); main != "" && len([]rune(main)) >= 2 {
		text = main
	}
	return firstNonEmpty(a.cleanSeriesTitle(text), text)
}

type ParsedSeriesChapter struct {
	SeriesTitle  string
	ChapterNo    int
	ChapterTitle string
}

func (a *Adapter) ParseSeriesChapterTitle(title string) *ParsedSeriesChapter {
	text := a.CleanThreadTitle(title)
	if text == "" {
		return nil
	}
	text = a.stripLeadingCategoryTags(text)
	if info := a.leadingBracketSeriesInfo(text); info != nil {
		rest := strings.TrimSpace(strings.Join(nonEmpty([]string{info.chapterSuffix, text[info.end:]}), " "))
		chapterNo := a.ChapterNoFromSuffix(rest)
		chapterTitle := ""
		if chapterNo == 0 {
			// `【海外母子系列】-244慈母承欢甘作犬 娇儿兴业广招财`：横杠 + 章号 + 章名
			chapterNo, chapterTitle = a.dashChapterSuffix(rest)
		}
		if chapterNo == 0 {
			return nil
		}
		if chapterTitle == "" {
			chapterTitle = firstNonEmpty(htmltext.CleanText(rest), fmt.Sprintf("第 %d 章", chapterNo))
		}
		return &ParsedSeriesChapter{SeriesTitle: info.title, ChapterNo: chapterNo, ChapterTitle: chapterTitle}
	}
	match := chapterMarkerRe.FindStringIndex(text)
	if match == nil {
		// `海外母子系列-251稚子生辰求口福 慈亲含笑奉唇香`：书名 + 横杠 + 章号 + 章名
		if dash := patternFor(keyTitleSeriesChapterSuffix).FindStringSubmatch(text); dash != nil {
			seriesTitle := a.cleanSeriesTitle(strings.TrimSpace(dash[1]))
			chapterNo := parseChineseNumber(strings.TrimSpace(dash[2]))
			if seriesTitle != "" && !a.isSeriesNoiseTag(seriesTitle) && chapterNo > 0 {
				chapterTitle := strings.TrimSpace(dash[3])
				if chapterTitle == "" {
					chapterTitle = fmt.Sprintf("第 %d 章", chapterNo)
				}
				return &ParsedSeriesChapter{SeriesTitle: seriesTitle, ChapterNo: chapterNo, ChapterTitle: chapterTitle}
			}
		}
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

// dashChapterSuffix 解析 `-244章名` / `—251章名` 这种「横杠 + 章号」的后缀。
var dashChapterSuffixRe = regexp.MustCompile(`^[\s　]*[-－—–_]\s*([0-9]{1,4})\s*[.．、:：]?\s*(.{0,60})$`)

func (a *Adapter) dashChapterSuffix(text string) (int, string) {
	match := dashChapterSuffixRe.FindStringSubmatch(strings.TrimSpace(text))
	if match == nil {
		return 0, ""
	}
	no := parseChineseNumber(strings.TrimSpace(match[1]))
	if no <= 0 {
		return 0, ""
	}
	return no, strings.TrimSpace(match[2])
}

// expandGroupedRefs 把已经合并过的系列引用展开回单帖（按 SiteCode+SourceID 去重），
// 让 GroupDetailRefs 可以幂等地重新归并 checkpoint 里的旧结果。
func expandGroupedRefs(refs []model.DetailRef) []model.DetailRef {
	expanded := make([]model.DetailRef, 0, len(refs))
	changed := false
	for _, ref := range refs {
		if len(ref.ChapterRefs) == 0 {
			expanded = append(expanded, ref)
			continue
		}
		changed = true
		for _, chapter := range ref.ChapterRefs {
			child := chapter
			child.ChapterRefs = nil
			expanded = append(expanded, child)
		}
	}
	if !changed {
		return refs
	}
	seen := make(map[string]bool, len(expanded))
	deduped := expanded[:0]
	for _, ref := range expanded {
		key := ref.SiteCode + "\x00" + ref.SourceID
		if seen[key] {
			continue
		}
		seen[key] = true
		deduped = append(deduped, ref)
	}
	return deduped
}

func (a *Adapter) GroupDetailRefs(refs []model.DetailRef, _ map[string]any) []model.DetailRef {
	// 续跑时 checkpoint 里存的是上次归并的结果。旧版本可能把几十本无关的书
	// 并成了 `series-更新至` 这类伪系列，所以先展开成单帖，再按当前规则重新归并。
	refs = expandGroupedRefs(refs)
	grouped := map[string]model.DetailRef{}
	groupedSources := map[string][]model.DetailRef{}
	result := make([]model.DetailRef, 0)
	// 没有章号的帖子先留着，第二遍按「同书名 + 同作者」再归一次（见下面 groupSameTitleThreads）
	ungrouped := make([]model.DetailRef, 0, len(refs))
	for _, ref := range refs {
		parsed := a.ParseSeriesChapterTitle(ref.Title)
		if parsed == nil {
			ungrouped = append(ungrouped, ref)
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
	// 第二遍：`丝袜熟母的七夜游戏` 这类「一帖一章、但标题只有书名」的连载，
	// 同书名同作者连发多帖，抓取时就要并成一篇，否则每次抓取都会多出几篇同书。
	result = append(result, a.groupSameTitleThreads(ungrouped)...)
	return result
}

// groupSameTitleThreads 把「没有章号、但同书名同作者」的多个帖子并成一个系列引用：
// 每个帖子算一章，章号按 tid（发帖时间）排序，章名用 `第N章`。
func (a *Adapter) groupSameTitleThreads(refs []model.DetailRef) []model.DetailRef {
	if len(refs) < 2 {
		return refs
	}
	type bucket struct {
		title string
		refs  []model.DetailRef
	}
	buckets := make(map[string]*bucket, len(refs))
	order := make([]string, 0, len(refs))
	for _, ref := range refs {
		title := a.ArticleTitleFromThreadTitle(ref.Title)
		if title == "" || a.IsWeakArticleTitle(title) {
			continue
		}
		key := a.NormalizeSeriesKey(title)
		if key == "" {
			continue
		}
		key += "\x00" + strings.ToLower(strings.TrimSpace(ref.Author))
		current, ok := buckets[key]
		if !ok {
			current = &bucket{title: title}
			buckets[key] = current
			order = append(order, key)
		}
		current.refs = append(current.refs, ref)
	}
	groupedKeys := make(map[string]bool, len(order))
	result := make([]model.DetailRef, 0, len(refs))
	for _, ref := range refs {
		title := a.ArticleTitleFromThreadTitle(ref.Title)
		key := a.NormalizeSeriesKey(title) + "\x00" + strings.ToLower(strings.TrimSpace(ref.Author))
		if group := buckets[key]; group != nil && len(group.refs) >= 2 {
			groupedKeys[key] = true
			continue
		}
		result = append(result, ref)
	}
	for _, key := range order {
		if !groupedKeys[key] {
			continue
		}
		group := buckets[key]
		sort.SliceStable(group.refs, func(i, j int) bool {
			return tidOrderNumber(group.refs[i].SourceID) < tidOrderNumber(group.refs[j].SourceID)
		})
		chapterRefs := make([]model.DetailRef, 0, len(group.refs))
		for index, ref := range group.refs {
			chapterRef := ref
			chapterRef.ChapterNo = index + 1
			chapterRef.ChapterTitle = a.chapterTitleFromThreadTitle(ref.Title, group.title, index+1)
			chapterRef.SeriesTitle = group.title
			chapterRef.SeriesKey = a.NormalizeSeriesKey(group.title)
			chapterRefs = append(chapterRefs, chapterRef)
		}
		first := chapterRefs[0]
		seriesKey := first.SeriesKey
		series := model.DetailRef{
			SiteCode:          SiteCode,
			SourceID:          "series-" + seriesKey,
			SourceURL:         first.SourceURL + "#series-" + seriesKey,
			Title:             group.title,
			Author:            first.Author,
			Category:          first.Category,
			ForumID:           first.ForumID,
			ForumName:         first.ForumName,
			Tags:              first.Tags,
			Intro:             first.Intro,
			SourceUpdatedAt:   first.SourceUpdatedAt,
			SourceUpdatedText: first.SourceUpdatedText,
			SourceUpdatedKind: first.SourceUpdatedKind,
			SeriesTitle:       group.title,
			SeriesKey:         seriesKey,
			ChapterRefs:       chapterRefs,
		}
		for _, ref := range chapterRefs {
			if ref.SourceUpdatedAt > series.SourceUpdatedAt {
				series.SourceUpdatedAt = ref.SourceUpdatedAt
				series.SourceUpdatedText = ref.SourceUpdatedText
				series.SourceUpdatedKind = ref.SourceUpdatedKind
			}
		}
		result = append(result, series)
	}
	return result
}

// chapterTitleFromThreadTitle 把帖子的副题当成章名：
// `【《烈火凤凰》外传】：惊鸿凌云下部-04` → `惊鸿凌云下部-04`；
// 没有副题时退回 `第N章`。这样合并后仍能看出每一章对应帖子的版本/小节。
func (a *Adapter) chapterTitleFromThreadTitle(rawTitle, bookTitle string, chapterNo int) string {
	fallback := fmt.Sprintf("第%d章", chapterNo)
	raw := strings.TrimSpace(a.CleanThreadTitle(rawTitle))
	if raw == "" {
		return fallback
	}
	cleaned := strings.TrimSpace(a.ArticleTitleFromThreadTitle(raw))
	remainder := raw
	if cleaned != "" {
		// 去掉标题里的书名（允许外面带括号），剩下的就是副题
		for _, candidate := range []string{
			"【" + cleaned + "】", "[" + cleaned + "]", cleaned,
		} {
			if index := strings.Index(remainder, candidate); index >= 0 {
				remainder = remainder[:index] + remainder[index+len(candidate):]
				break
			}
		}
	}
	remainder = strings.TrimSpace(strings.TrimLeft(remainder, " 　:：、,，-—–_|｜"))
	remainder = strings.TrimSpace(strings.Trim(remainder, "【】[]（）()"))
	if remainder == "" || !HasHan(remainder) || len([]rune(remainder)) > 40 {
		return fallback
	}
	if a.NormalizeSeriesKey(remainder) == a.NormalizeSeriesKey(bookTitle) {
		return fallback
	}
	return remainder
}

// tidOrderNumber 取 tid 数字部分用于排序（非数字的排最后）。
func tidOrderNumber(sourceID string) int64 {
	value, err := strconv.ParseInt(strings.TrimSpace(sourceID), 10, 64)
	if err != nil {
		return 1 << 62
	}
	return value
}

func (a *Adapter) SplitContentByChapter(contentText string) []SplitChapter {
	contentText = a.NormalizeContentWidth(contentText)
	paragraphs := strings.Split(contentText, "\n\n")
	type boundary struct {
		index int
		title string
		no    int
	}
	collect := func(match func(string) bool) []boundary {
		items := make([]boundary, 0)
		for i, paragraph := range paragraphs {
			title := strings.TrimSpace(paragraph)
			if title == "" {
				continue
			}
			if match(title) {
				items = append(items, boundary{index: i, title: title, no: a.ChapterNumberFromHeading(title)})
			}
		}
		return items
	}
	// 明确章节行优先；但若它只命中寥寥几处、而宽松规则能命中成倍的章节行
	//（典型：`1.第一章：xxx` 这类带序号的标题），说明明确规则漏了整族标题，改用宽松集合。
	// 判据要够严：「1 处明确 + 3 处句尾误判」这种必须继续用明确集合（见回归用例
	// TestSplitContentByChapterIgnoresNumberedSentences）。
	precise := collect(a.IsPreciseChapterBoundary)
	loose := collect(a.IsChapterBoundary)
	boundaries := precise
	switch {
	case len(loose) == 0:
	case len(precise) == 0:
		boundaries = loose
	case len(precise) <= 2 && len(loose) >= 10:
		boundaries = loose
	case len(loose) >= len(precise)*3 && len(loose) >= 20:
		boundaries = loose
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
		// R14：作者常把「(五百)正文…」写在同一段里，标题与正文要拆开，
		// 否则章节标题会变成正文第一句的前 40 个字。
		headingLine := stripNumberedHeadingPrefix(strings.TrimSpace(current.title))
		head, inlineBody := a.SplitHeadingAndBody(headingLine)
		var text string
		if inlineBody != "" {
			pieces := []string{head, inlineBody}
			if start+1 < end {
				pieces = append(pieces, strings.Join(paragraphs[start+1:end], "\n\n"))
			}
			text = strings.Join(nonEmpty(pieces), "\n\n")
		} else {
			text = strings.Join(paragraphs[start:end], "\n\n")
		}
		title := a.CleanChapterTitle(head)
		if patternFor(keyChapterBareMarker).MatchString(title) {
			if no := a.chapterNoFromBareMarker(title); no > 0 {
				title = fmt.Sprintf("第%d章", no)
			}
		} else if patternFor(keyChapterWordLine).MatchString(title) {
			// `第4章：` 这种只有章号的标记行：统一成 `第4章`，避免标题为空/只剩冒号
			if no := a.ChapterNumberFromHeading(head); no > 0 {
				title = fmt.Sprintf("第%d章", no)
			}
		} else if len([]rune(title)) > 24 {
			// 标题过长说明标题后面直接粘了正文（`第1节风情万种一缕阳光透过…`）：
			// 只保留标题里能读的那一小段，读不出来就退回章号。
			if short := ShortenGluedTitle(head); short != "" {
				title = short
			} else if no := a.ChapterNumberFromHeading(head); no > 0 {
				title = fmt.Sprintf("第%d章", no)
			}
		}
		chapters = append(chapters, SplitChapter{
			ChapterNo:       i + 1,
			SourceChapterNo: current.no,
			SequenceNo:      i + 1,
			Title:           title,
			ContentText:     text,
			ContentHTML:     a.ContentTextToHTML(text),
		})
	}
	return chapters
}

// SplitHeadingAndBody 拆开「章节标记 + 同段正文」，返回标题部分与剩余的正文。
// 只有标记后面确实跟着一长段正文时才拆（`第501章 大结局` 这种保留完整标题）。
func (a *Adapter) SplitHeadingAndBody(line string) (string, string) {
	text := strings.TrimSpace(a.NormalizeContentWidth(line))
	if text == "" {
		return "", ""
	}
	for _, pattern := range headingPrefixPatterns() {
		location := pattern.FindStringIndex(text)
		if location == nil || location[1] >= len(text) {
			continue
		}
		head := strings.TrimSpace(text[:location[1]])
		rest := strings.TrimSpace(strings.TrimLeft(text[location[1]:], " 　:：、，,.-—_"))
		if len([]rune(rest)) < 8 {
			// 标记后面只有两三个字，属于标题本身（`第一章 初见`、`第500章(上)`）
			return text, ""
		}
		// 标记后面是「一句话」而不是正文时也不算：`第一章：我家门前的那条河` 12 个字
		// 中间没有句读，仍然只是标题；正文通常带逗号句号，或长到装不下标题。
		if len([]rune(rest)) <= 24 && !sentenceCutRe.MatchString(rest) {
			return text, ""
		}
		return head, rest
	}
	return text, ""
}

// isChapterHeadingLine 判断是否章节行，并排除「第二节课是语文，老师让我们…」这类正文句子。
func (a *Adapter) isChapterHeadingLine(text string) bool {
	location := chapterHeadingRe.FindStringIndex(text)
	if location == nil {
		return false
	}
	rest := strings.TrimSpace(text[location[1]:])
	if rest == "" {
		return true
	}
	// 标题后面直接粘着正文（`第1节风情万种一缕阳光透过…`）：这一行仍然是章节边界，
	// 只是标题需要截短。用「第N章/节」而不是「第二节课」这类量词判断。
	if len([]rune(text)) > 24 {
		location := patternFor(keyChapterWordPrefix).FindStringIndex(text)
		if location != nil && !sentenceCutRe.MatchString(text[:location[1]]) {
			return true
		}
	}
	// 短标题（`第一章初遇`）直接认可
	if len([]rune(text)) <= 20 {
		return true
	}
	first := []rune(rest)[0]
	switch first {
	case ' ', '　', '：', ':', '、', '（', '(', '【', '[', '—', '-', '·', '《':
		return true
	}
	return false
}

// IsPreciseChapterBoundary 只认明确的章节行，用于优先切分。
func (a *Adapter) IsPreciseChapterBoundary(value string) bool {
	text := strings.TrimSpace(a.NormalizeContentWidth(value))
	if text == "" || len([]rune(text)) >= 200 {
		return false
	}
	// R14/R15：分隔线、PS 备注、作者附言、纯符号行永远不是章节边界。
	if a.IsNonChapterLine(text) {
		return false
	}
	if a.IsSectionMarkerOnly(text) || !a.IsPlausibleChapterLine(text) {
		return false
	}
	if a.isChapterHeadingLine(text) || starHeadingRe.MatchString(text) {
		return true
	}
	// `正文001楔子`、`正文第75章`：站点「正文」栏目导出的流水号标题行
	if patternFor(keyChapterBodyNoHeading).MatchString(text) {
		return true
	}
	// 卷-章编号（`1-1`、`2-3`）与「卷名前缀 + 第N章」（`北方之战第001章楔子之一`）：
	// 库里有大批这种帖，标题里根本没有行首的「第」。
	if patternFor(keyChapterVolumeChapter).MatchString(text) || a.isVolumePrefixedHeading(text) {
		return true
	}
	if len([]rune(text)) <= 80 && sectionColonRe.MatchString(text) {
		return true
	}
	if len([]rune(text)) <= 60 && patternFor(keyChapterPrefixed).MatchString(text) {
		return true
	}
	return rules.MatchesTocRule(text, a.PreciseTocRules())
}

// IsWeakArticleTitle 判断标题不可用：纯范围/日期/“更新至完本”这类占位标题。
// R13：只有 1 个汉字的书名（`灰`、`活埋`）是有效标题，不再判弱——历史上这条规则
// 会把 `【灰】(全)` 判弱并回退到正文首段，结果书名变成正文里的 `【全文完】`。
func (a *Adapter) IsWeakArticleTitle(title string) bool {
	text := strings.TrimSpace(a.NormalizeContentWidth(title))
	if text == "" {
		return true
	}
	if patternFor(keyChapterSymbolOnly).MatchString(text) {
		return true
	}
	if !HasHan(text) && len([]rune(text)) < 2 {
		return true
	}
	if patternFor(keyTitleWeak).MatchString(text) {
		return true
	}
	// `2011年8月2日更新`、`更新至第50章` 这类「更新时间」不是书名
	if patternFor(keyTitleDateOnly).MatchString(text) {
		return true
	}
	if looksLikeStatusWord(text) {
		return true
	}
	// `带插图全文`、`优化版`、`未删节` 这类版本说明不是书名
	if strings.HasSuffix(text, "全文") && len([]rune(text)) <= 6 {
		return true
	}
	switch text {
	case "带插图", "优化版", "未删节", "未删节版", "txt版", "TXT版", "下载", "附件":
		return true
	}
	return false
}

// TitleFromContent 从正文首段推断小说名，用于标题只有 “1-300” 这类范围的情况。
func (a *Adapter) TitleFromContent(contentText string) string {
	for _, paragraph := range strings.Split(contentText, "\n\n") {
		text := strings.TrimSpace(paragraph)
		if text == "" {
			continue
		}
		runes := []rune(text)
		if len(runes) < 2 || len(runes) > 40 {
			continue
		}
		if strings.ContainsAny(text, "。！？!?，,；;") {
			continue
		}
		if !a.HasMeaningfulContentText(text) {
			continue
		}
		return text
	}
	return ""
}

// StripBookTitlePrefix 去掉章节标题前面重复的书名：
// `我的姐姐是美女-I正第001章-~小无赖~正` → `第001章-~小无赖~正`。
// 只在书名后面紧跟章号时才剥，避免误伤 `书名：副标题` 这类章节名。
func (a *Adapter) StripBookTitlePrefix(title, bookTitle string) string {
	title = strings.TrimSpace(a.NormalizeContentWidth(title))
	bookTitle = strings.TrimSpace(a.NormalizeContentWidth(bookTitle))
	if title == "" || bookTitle == "" || !strings.HasPrefix(title, bookTitle) {
		return title
	}
	rest := strings.TrimSpace(title[len(bookTitle):])
	location := chapterMarkerRe.FindStringIndex(rest)
	if location == nil || location[0] > 24 {
		return title
	}
	// 书名和章号之间只允许分隔符/分部标记；出现句读说明这是正文句子，不是章节行。
	if strings.ContainsAny(rest[:location[0]], "，,、；;。！？!?：:") {
		return title
	}
	stripped := strings.TrimSpace(rest[location[0]:])
	if len([]rune(stripped)) < 2 {
		return title
	}
	return stripped
}

// bookTitleForChapters 把详情页标题（可能是 `【书名】（1-300）作者：xx`）还原成书名，
// 用于剥掉章节标题里重复的书名前缀。
func (a *Adapter) bookTitleForChapters(title string) string {
	clean := a.ArticleTitleFromThreadTitle(title)
	if clean != "" {
		return clean
	}
	return strings.TrimSpace(title)
}

// CleanChapterTitle 把章节行清洗成标题：去掉 “文 /作者” 后缀、截掉同一行里的正文、限制长度。
func (a *Adapter) CleanChapterTitle(value string) string {
	text := strings.TrimSpace(a.NormalizeContentWidth(value))
	if text == "" {
		return ""
	}
	text = chapterAuthorSuffixRe.ReplaceAllString(text, "")
	// `1.第一章：xxx`：去掉目录序号前缀，保留「第一章：xxx」
	text = stripNumberedHeadingPrefix(text)
	// `正文风情万种`、`正文001楔子`：先剥掉栏目标记再把真标题留下
	text = a.StripBodySectionPrefix(text)
	if location := sectionColonSplitRe.FindStringIndex(text); location != nil {
		text = strings.TrimSpace(text[location[1]:])
	}
	if location := sentenceCutRe.FindStringIndex(text); location != nil && len([]rune(text[location[1]:])) >= 4 {
		text = strings.TrimSpace(text[:location[0]])
	}
	runes := []rune(text)
	if len(runes) > 40 {
		runes = runes[:40]
	}
	return strings.TrimSpace(string(runes))
}

// IsPlausibleChapterLine 过滤明显是正文的“章节行”：纯装饰线、含句号、过长、逗号过多的句子。
func (a *Adapter) IsPlausibleChapterLine(value string) bool {
	text := strings.TrimSpace(value)
	runes := []rune(text)
	if len(runes) == 0 || len(runes) > 60 {
		return false
	}
	if patternFor(keyChapterDivider).MatchString(text) {
		return false
	}
	if strings.Contains(text, "。") {
		return false
	}
	commas := strings.Count(text, "，") + strings.Count(text, ",")
	if commas >= 2 && len(runes) > 30 {
		return false
	}
	return true
}

// IsSectionMarkerOnly 判断是否只是 “正文:”“简介”“前言” 这类分节标记，
// 这类行不是章节标题，不能当成章节边界（后端 toc 规则会匹配到它们）。
func (a *Adapter) IsSectionMarkerOnly(text string) bool {
	value := strings.TrimSpace(strings.Trim(text, " \t　:：·-—_=~[]【】()（）"))
	switch value {
	case "正文", "简介", "内容简介", "文章简介", "文案", "前言":
		return true
	default:
		return false
	}
}

func (a *Adapter) IsChapterBoundary(value string) bool {
	text := strings.TrimSpace(a.NormalizeContentWidth(value))
	if text == "" || len([]rune(text)) >= 200 {
		return false
	}
	// R14/R15：宽松规则也不能把分隔线/PS 备注当成章节行。
	if a.IsNonChapterLine(text) {
		return false
	}
	// 长句 + 逗号 + 开头不是章节标记 → 是正文句子（`第二节课是语文,老师让我们…`）。
	// 放在 toc 规则之前：后端的 `分节阅读`、`通用规则` 会把这种句子匹配成章节行。
	// 注意不能一刀切按句末标点否定，后端 toc 规则允许把 `自定义标题。` 这类行定成章节。
	if len([]rune(text)) > 24 && strings.ContainsAny(text, "，,") &&
		!patternFor(keyChapterWordPrefix).MatchString(text) &&
		!patternFor(keyChapterPrefixed).MatchString(text) {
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
	return a.isChapterHeadingLine(text) || patternFor(keyChapterNumericHeading).MatchString(text)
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
	metadataBlock := false
	for _, line := range lines {
		line = a.NormalizeContentWidth(inlineSpaceRe.ReplaceAllString(strings.TrimSpace(line), " "))
		if line == "" {
			skippingNoise = false
			skippingProfile = false
			skippingRatingActor = false
			metadataBlock = false
			continue
		}
		// 作者投稿元信息：页面若用 <br> 分隔，元信息会和正文黏成一行，
		// 这里只剥前缀；剥完为空才整行丢弃。
		if a.IsAuthorMetadataLine(line) {
			remainder := a.StripAuthorMetadataPrefix(line)
			if remainder == "" {
				metadataBlock = true
				skippingNoise = true
				skippingProfile = false
				skippingRatingActor = false
				continue
			}
			line = remainder
		}
		if a.IsForumContentNoiseLine(line) {
			if a.IsAuthorMetadataLine(line) || a.IsAuthorProfileNoiseLine(line) || authorProfileStartRe.MatchString(line) {
				metadataBlock = true
			}
			skippingNoise = true
			skippingProfile = a.IsAuthorProfileNoiseLine(line) || authorProfileStartRe.MatchString(line)
			skippingRatingActor = a.IsRatingFlowNoiseLine(line)
			continue
		}
		if skippingNoise && a.IsForumNoiseContinuationLine(line, skippingProfile, skippingRatingActor) {
			continue
		}
		// 紧跟作者投稿元信息的 “71资本魔术” 这类短标题要单独成段，
		// 否则会被软换行规则粘到正文首句里。
		if metadataBlock && a.IsBareChapterHeading(line) {
			if current != "" {
				paragraphs = append(paragraphs, current)
				current = ""
			}
			paragraphs = append(paragraphs, line)
			metadataBlock = false
			skippingNoise = false
			skippingProfile = false
			skippingRatingActor = false
			continue
		}
		metadataBlock = false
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

// StripAuthorMetadataPrefix 逐段剥离行首的投稿元信息，返回剩余正文（可能为空）。
func (a *Adapter) StripAuthorMetadataPrefix(line string) string {
	text := line
	for i := 0; i < 8; i++ {
		changed := false
		for _, rule := range authorMetaPrefixRules {
			location := rule.FindStringIndex(text)
			if location == nil || location[0] != 0 || location[1] == 0 {
				continue
			}
			text = strings.TrimSpace(text[location[1]:])
			changed = true
			break
		}
		if !changed {
			break
		}
	}
	return text
}

// IsAuthorMetadataLine 命中作者在正文开头自带的投稿元信息行。
func (a *Adapter) IsAuthorMetadataLine(line string) bool {
	return authorMetaLineRe.MatchString(strings.TrimSpace(line))
}

// IsBareChapterHeading 判断 “71资本魔术” 这类没有“第…章”字样的短章节行。
func (a *Adapter) IsBareChapterHeading(line string) bool {
	text := strings.TrimSpace(a.NormalizeContentWidth(line))
	if text == "" || len([]rune(text)) > 18 {
		return false
	}
	if sentenceEndRe.MatchString(text) {
		return false
	}
	return patternFor(keyChapterBareHeading).MatchString(text)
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
	return ratingMarkerRe.MatchString(line) || authorWordCountRe.MatchString(line)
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
		(len([]rune(normalized)) <= 600 && moderatorNoiseContinueRe.MatchString(normalized) && moderatorNoticeHintRe.MatchString(normalized))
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
	if a.IsChapterBoundary(text) || chapterHeadingRe.MatchString(text) ||
		patternFor(keyChapterNumericHeading).MatchString(text) || dividerLineRe.MatchString(text) {
		return true
	}
	// 书名前缀式章节行（`我的姐姐是美女-I正第001章-~小无赖~正`）不以「第」开头，
	// 若被软换行合并成「标题+首句」，之后任何章节边界规则都认不出来
	// （thread-9264278 整本 324 万字只切出 4 章）。这里让它单独成段。
	return len([]rune(text)) <= 80 && patternFor(keyChapterPrefixed).MatchString(text)
}

func (a *Adapter) JoinSoftLine(previous, current string) string {
	if trailingAlnumRe.MatchString(previous) && leadingAlnumRe.MatchString(current) {
		return previous + " " + current
	}
	return previous + current
}

func (a *Adapter) ContentTextToHTML(text string) string {
	parts := make([]string, 0)
	for _, paragraph := range paragraphSplitRe.Split(text, -1) {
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

// threadPageHasContent 判断一页里有没有值得进正文的楼层，并顺带返回页面上的楼主。
// 先按楼层作者快速筛（不做正文清洗）：有楼主楼层就算有内容；
// 没有楼主楼层时才做正文特征判断，确认是不是“接力正文”页（长篇收藏区常见）。
// 两者都没有就是纯评论页，翻页据此提前收工。
func (a *Adapter) threadPageHasContent(rawHTML, author string) (bool, string) {
	doc, err := goquery.NewDocumentFromReader(strings.NewReader(rawHTML))
	if err != nil {
		// 解析不了就不当评论页，交给正常解析流程去报错。
		return true, author
	}
	pageAuthor := author
	if pageAuthor == "" {
		pageAuthor = a.ExtractAuthor(doc.Selection)
	}
	postNodes := doc.Find("div[id^='postmessage_']")
	if postNodes.Length() == 0 {
		return true, pageAuthor
	}
	// 列表页给的作者名可能带“文学作者/积分/UID”这类尾巴，比较前统一清洗。
	cleanPageAuthor := a.CleanAuthorName(pageAuthor)
	if cleanPageAuthor != "" {
		seen := map[string]bool{}
		owned := false
		postNodes.EachWithBreak(func(_ int, node *goquery.Selection) bool {
			id := attrValue(node, "id")
			if id != "" && seen[id] {
				return true
			}
			seen[id] = true
			if a.CleanAuthorName(a.NodeAuthor(node)) == cleanPageAuthor {
				owned = true
				return false
			}
			return true
		})
		if owned {
			return true, pageAuthor
		}
	}
	candidates, texts := a.bodyFloorCandidates(postNodes)
	return len(a.storyFloors(candidates, nil, texts)) > 0, pageAuthor
}

// bodyFloorCandidates 取出够长的楼层及其清洗后的正文，供正文筛选与“纯评论页”判定复用。
// 楼层正文只清洗一次后面反复用：cleanedBodyText 要重新解析整个楼层 HTML，很贵。
func (a *Adapter) bodyFloorCandidates(postNodes *goquery.Selection) ([]*goquery.Selection, map[*goquery.Selection]string) {
	candidates := make([]*goquery.Selection, 0, postNodes.Length())
	texts := make(map[*goquery.Selection]string, postNodes.Length())
	seen := map[string]bool{}
	postNodes.Each(func(_ int, node *goquery.Selection) {
		id := attrValue(node, "id")
		if id != "" && seen[id] {
			return
		}
		seen[id] = true
		text := a.cleanedBodyText(node)
		if htmltext.WordCount(text) < minBodyWords {
			return
		}
		texts[node] = text
		candidates = append(candidates, node)
	})
	return candidates, texts
}

func (a *Adapter) PickBodyNodes(root *goquery.Selection, postNodes *goquery.Selection, author string, allowFallback bool) *goquery.Selection {
	if postNodes == nil || postNodes.Length() == 0 {
		fallback := firstSelection(root, []string{"#postlist", "body"})
		if fallback.Length() > 0 && a.IsBodyContentNode(fallback) {
			return fallback
		}
		return root.Find("__empty__")
	}
	candidates, texts := a.bodyFloorCandidates(postNodes)
	if len(candidates) == 0 {
		return root.Find("__empty__")
	}
	// 只保留楼主本人的楼层：多页帖里读者的长回复也会超过 1000 字，
	// 只有按作者过滤才能把评论挡在正文之外。
	// 但长篇收藏区大量帖子是「楼主发个开头，后续章节由别的会员分楼接力补完」
	// （thread-11518015 楼主 1 楼、偷拍 43 楼；thread-764646 楼主 1 楼、idtpndc 13 楼），
	// 一刀切只收楼主会把这些帖截成开头几段，所以这里留了一条「接力正文」兜底：
	// 没有任何楼主楼层时不再整页丢弃，而是只收“像正文”的楼层；本页有楼主楼层但
	// 接力正文体量远大于楼主楼层时，也把它们一并收进来。
	selectedNodes := candidates
	if author != "" {
		owned := make([]*goquery.Selection, 0, len(candidates))
		identifiable := 0
		for _, node := range candidates {
			nodeAuthor := a.CleanAuthorName(a.NodeAuthor(node))
			if nodeAuthor != "" {
				identifiable++
			}
			if nodeAuthor == author {
				owned = append(owned, node)
			}
		}
		switch {
		case len(owned) > 0:
			selectedNodes = a.withRelayStoryFloors(candidates, owned, texts)
		case allowFallback || identifiable == 0:
			// 还不知道楼主是谁（首页兜底），或整页楼层都认不出作者：保持原行为，全收。
			selectedNodes = candidates
		default:
			// 已知道楼主是谁、本页楼层也都能认出作者，却没有楼主的帖子。
			// 纯评论页仍然丢弃；但含正文特征的楼层要留下（别人接力写的章节）。
			if story := a.storyFloors(candidates, nil, texts); len(story) > 0 {
				selectedNodes = story
			} else {
				return root.Find("__empty__")
			}
		}
	}
	var selected *goquery.Selection
	for _, node := range selectedNodes {
		if selected == nil {
			selected = node
			continue
		}
		selected = selected.AddSelection(node)
	}
	if selected == nil {
		return root.Find("__empty__")
	}
	return selected
}

func (a *Adapter) IsBodyContentNode(node *goquery.Selection) bool {
	return a.CleanedBodyCharCount(node) >= minBodyWords
}

const (
	// minBodyWords 楼层至少这么多字才会进正文候选（原 IsBodyContentNode 的 1000 字门槛）。
	minBodyWords = 1000
	// storyFloorMinWords 单个“非楼主”楼层要被当成正文，至少得有这么长。
	// 读者长评一般到不了（阈值和 minBodyWords 的 1000 字是两回事）。
	storyFloorMinWords = 4000
	// storyFloorMinParagraphs 正文楼层至少要有这么多段，避免把一段式长评算成正文。
	storyFloorMinParagraphs = 6
	// relayStoryMinWords 整页接力正文的最小体量：太小的话不值得冒险混进评论。
	relayStoryMinWords = 20000
)

// commentFloorRe 楼层开头的客套话/催更话。只认开头：正文里出现“沙发”“路过”这类词很正常，
// 不能因为正文中间有个词就把整层楼当成读者回复（实测 thread-764646 的正文里就有“沙发”）。
var commentFloorRe = regexp.MustCompile(`^(?:楼主辛苦|楼主好人|感谢分享|感谢楼主|谢谢分享|谢谢楼主|多谢分享|支持楼主|顶一个|顶起|好人一生平安|求更新|求更|催更|快点更新|怎么不更新|字数不够|拿分走人|第一次发帖|如有雷同|请勿转载)`)

// withRelayStoryFloors 在楼主楼层之外补上“接力正文”楼层。
// 判据是「接力楼层体量 ≥2 万字且 ≥ 楼主楼层两倍」：多人合集帖里楼主自己也可能有很长的楼层
// （thread-10042417 楼主 1 层 7 万字），不能因为楼主楼层够多就直接放弃其他作者的楼层。
func (a *Adapter) withRelayStoryFloors(candidates, owned []*goquery.Selection, texts map[*goquery.Selection]string) []*goquery.Selection {
	words := func(node *goquery.Selection) int {
		if text, ok := texts[node]; ok {
			return htmltext.WordCount(text)
		}
		return a.CleanedBodyCharCount(node)
	}
	ownedWords := 0
	ownedSet := make(map[*goquery.Selection]bool, len(owned))
	for _, node := range owned {
		ownedSet[node] = true
		ownedWords += words(node)
	}
	relay := a.storyFloors(candidates, ownedSet, texts)
	relayWords := 0
	for _, node := range relay {
		relayWords += words(node)
	}
	if len(relay) == 0 || relayWords < relayStoryMinWords || relayWords < ownedWords*2 {
		return owned
	}
	// 按楼层原始顺序合并，保证正文次序不乱。
	merged := make([]*goquery.Selection, 0, len(owned)+len(relay))
	for _, node := range candidates {
		if ownedSet[node] || containsSelection(relay, node) {
			merged = append(merged, node)
		}
	}
	if len(merged) == 0 {
		return owned
	}
	return merged
}

// storyFloors 返回候选楼层里“像正文”的楼层（跳过 skip 里的楼层）。
// texts 是 PickBodyNodes 已经清洗过的楼层正文，避免重复解析同一层楼。
func (a *Adapter) storyFloors(candidates []*goquery.Selection, skip map[*goquery.Selection]bool, texts map[*goquery.Selection]string) []*goquery.Selection {
	result := make([]*goquery.Selection, 0, len(candidates))
	for _, node := range candidates {
		if skip != nil && skip[node] {
			continue
		}
		text, ok := texts[node]
		if !ok {
			text = a.cleanedBodyText(node)
		}
		if a.looksLikeStoryFloorText(text) {
			result = append(result, node)
		}
	}
	return result
}

// LooksLikeStoryFloor 判断一个“非楼主”楼层可能是正文，而不是读者评论。
func (a *Adapter) LooksLikeStoryFloor(node *goquery.Selection) bool {
	return a.looksLikeStoryFloorText(a.cleanedBodyText(node))
}

// looksLikeStoryFloorText：章节行是最强信号；没有章节行时只认“够长、段落够多、不像回帖”的楼层。
func (a *Adapter) looksLikeStoryFloorText(text string) bool {
	if !a.HasMeaningfulContentText(text) {
		return false
	}
	if a.ContainsChapterHeading(text) {
		return true
	}
	if htmltext.WordCount(text) < storyFloorMinWords {
		return false
	}
	if len(strings.Split(text, "\n\n")) < storyFloorMinParagraphs {
		return false
	}
	// 开篇就是客套话/催更话的，按评论处理。
	return !commentFloorRe.MatchString(text)
}

// ContainsChapterHeading 判断正文里有没有「第N章/节/回」这类章节行。
func (a *Adapter) ContainsChapterHeading(text string) bool {
	for _, line := range strings.Split(text, "\n\n") {
		line = strings.TrimSpace(line)
		if line == "" || len([]rune(line)) > 200 {
			continue
		}
		if chapterMarkerRe.MatchString(line) {
			return true
		}
	}
	return false
}

func (a *Adapter) CleanedBodyCharCount(node *goquery.Selection) int {
	return htmltext.WordCount(a.cleanedBodyText(node))
}

// cleanedBodyText 取楼层正文（去掉评分/签名等噪声并做正文归并），供字数与正文特征判断复用。
func (a *Adapter) cleanedBodyText(node *goquery.Selection) string {
	doc, err := goquery.NewDocumentFromReader(strings.NewReader(outerHTML(node)))
	if err != nil {
		return ""
	}
	cloned := firstSelection(doc.Selection, []string{"div[id^='postmessage_']"})
	if cloned.Length() == 0 {
		cloned = doc.Selection
	}
	a.RemoveForumNoiseNodes(cloned)
	text, _, _ := htmltext.CleanHTML(outerHTML(cloned))
	return a.NormalizeForumContentText(text)
}

func containsSelection(list []*goquery.Selection, target *goquery.Selection) bool {
	for _, node := range list {
		if node == target {
			return true
		}
	}
	return false
}

func (a *Adapter) HasMeaningfulContentText(value string) bool {
	return symbolMeaningRe.MatchString(htmltext.CleanText(value))
}

func (a *Adapter) CleanAuthorName(author string) string {
	text := htmltext.CleanText(author)
	text = authorNamePrefixRe.ReplaceAllString(text, "")
	if match := authorMetaTokenRe.FindStringIndex(text); match != nil {
		text = text[:match[0]]
	}
	return strings.TrimRight(strings.TrimSpace(text), " :：,，-_—、|/")
}

func (a *Adapter) ExtractAuthor(root *goquery.Selection) string {
	return a.CleanAuthorName(htmltext.FirstText(root, []string{".authi a", "a[href*='space-uid']", ".postauthor"}))
}

func (a *Adapter) NodeAuthor(node *goquery.Selection) string {
	// 不同风格模板的楼层包装不一样（table#pid 或 div#post_xxx），
	// 统一向上找最近的、包含单个 td.postauthor 的祖先。
	for current := node; current != nil && current.Length() > 0; current = current.Parent() {
		if goquery.NodeName(current) == "body" {
			break
		}
		postauthors := current.Find("td.postauthor")
		if postauthors.Length() > 1 {
			break
		}
		if author := a.ExtractAuthor(current); author != "" {
			return author
		}
		if postauthors.Length() == 1 {
			if author := a.CleanAuthorName(postauthors.First().Text()); author != "" {
				return author
			}
		}
	}
	return ""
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
	parsed, err := url.Parse(rawURL)
	if err != nil || parsed == nil {
		return ""
	}
	return parsed.Query().Get("tid")
}

func (a *Adapter) ExtractForumID(rawURL string) string {
	if match := forumIDRe.FindStringSubmatch(rawURL); match != nil {
		return match[1]
	}
	parsed, err := url.Parse(rawURL)
	if err != nil || parsed == nil {
		return ""
	}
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
	authorID := a.ExtractAuthorID(currentURL)
	return a.nextDiscuzPageURL(doc.Selection, currentPage, a.ExtractThreadPageParts, func(pageNo int) string {
		if authorID != "" {
			return a.AuthorThreadURL(tid, authorID, pageNo)
		}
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
	parsed, err := url.Parse(rawURL)
	if err != nil || parsed == nil {
		return "", 0
	}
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
	parsed, err := url.Parse(rawURL)
	if err != nil || parsed == nil {
		return "", 0
	}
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
	sourceURL := a.CanonicalURL(tid)
	// 目录里给的 “只看楼主” 链接带 authorid，保留它，后续翻页才能一直只看楼主。
	if authorID := a.ExtractAuthorID(rawURL); authorID != "" {
		sourceURL = a.AuthorThreadURL(tid, authorID, 1)
	}
	return model.DetailRef{SiteCode: SiteCode, SourceID: tid, SourceURL: sourceURL}
}

// ExtractAuthorID 取 “只看楼主 / 只看该作者” 链接里的 authorid。
func (a *Adapter) ExtractAuthorID(rawURL string) string {
	parsed, err := url.Parse(rawURL)
	if err != nil {
		return ""
	}
	return strings.TrimSpace(parsed.Query().Get("authorid"))
}

// AuthorThreadURL 生成只显示指定作者的帖子地址（Discuz 的 authorid 视图）。
func (a *Adapter) AuthorThreadURL(tid, authorID string, pageNo int) string {
	return fmt.Sprintf("%s/viewthread.php?tid=%s&authorid=%s&page=%d", BaseURL, tid, authorID, pageNo)
}

func (a *Adapter) IsThreadURL(rawURL string) bool {
	normalized := a.NormalizeURL(rawURL)
	parsed, err := url.Parse(normalized)
	if err != nil || parsed == nil {
		return false
	}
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

// DetailCommentPageLimit 取「连续多少页纯评论页后停止翻页」，0 表示关闭提前收工、翻到底。
//
// 取值优先级（高 → 低），与其它站点参数一致：任务级覆盖站点级：
//  1. 任务 options.detailCommentPageLimit（建任务时按任务覆盖，前端「采集策略」可填）
//  2. 站点参数 _site_options.detailCommentPageLimit（页面「站点设置 → 适配器参数」）
//  3. defaultDetailCommentPageLimit（2）
//
// 只有显式给了值才覆盖；值为空 / 非数字时逐级回退，避免前端空字符串把默认值打成 0。
func (a *Adapter) DetailCommentPageLimit(request map[string]any) int {
	if value := anyValue(mapValue(request, "options"), "detailCommentPageLimit"); value != nil {
		if limit, ok := nonNegativeInt(value); ok {
			return limit
		}
	}
	if value := anyValue(mapValue(request, "_site_options"), "detailCommentPageLimit"); value != nil {
		if limit, ok := nonNegativeInt(value); ok {
			return limit
		}
	}
	return defaultDetailCommentPageLimit
}

// nonNegativeInt 只接受合法的非负整数（含 JSON 数字与纯数字字符串），其余一律交回上一级。
func nonNegativeInt(value any) (int, bool) {
	switch typed := value.(type) {
	case int:
		if typed >= 0 {
			return typed, true
		}
	case int64:
		if typed >= 0 {
			return int(typed), true
		}
	case float64:
		if typed >= 0 && typed == math.Trunc(typed) {
			return int(typed), true
		}
	case string:
		text := strings.TrimSpace(typed)
		if text == "" {
			return 0, false
		}
		if parsed, err := strconv.Atoi(text); err == nil && parsed >= 0 {
			return parsed, true
		}
	}
	return 0, false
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
	// 从后往前挑：跳过版本/状态标签（`[原创全本]`、`【第一部完】`、`【全文完】`），
	// 也跳过剥完只剩空串的 token；第一个能作为书名的就是系列名。
	for i := len(tokens) - 1; i >= 0; i-- {
		tokenTitle := tokens[i].title
		if a.isSeriesNoiseTag(tokenTitle) || isCompletionStatusToken(tokenTitle) {
			continue
		}
		seriesTitle := tokenTitle
		chapterSuffix := ""
		if marker := chapterMarkerRe.FindStringIndex(tokenTitle); marker != nil {
			seriesTitle = tokenTitle[:marker[0]]
			chapterSuffix = tokenTitle[marker[0]:]
		}
		cleaned := a.cleanSeriesTitle(seriesTitle)
		if cleaned == "" {
			continue
		}
		return &bracketInfo{title: cleaned, end: tokens[i].end, chapterSuffix: chapterSuffix}
	}
	return nil
}

// isCompletionStatusToken 判断方括号 token 是不是「完结状态」（`第一部完`、`全文完`、`全`）。
// 这类 token 常常紧跟在书名后面，旧逻辑会把书名顶掉。
func isCompletionStatusToken(value string) bool {
	text := strings.TrimSpace(value)
	if text == "" {
		return false
	}
	if looksLikeStatusWord(text) {
		return true
	}
	if patternFor(keyTitleCompletionPart).MatchString(text) {
		return true
	}
	if strings.HasSuffix(text, "部完") || strings.HasSuffix(text, "部完结") {
		return true
	}
	return false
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
	return a.StripCategoryTagPrefix(text, "")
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
	// 版本/状态/范围类标签的正则统一走规则库（sis001.title.seriesNoiseTag）
	if patternFor(keyTitleSeriesNoise).MatchString(value) {
		return true
	}
	return len([]rune(value)) <= 12 && (strings.Contains(value, "文学作者") || strings.Contains(value, "文學作者") || strings.Contains(value, "版务") || strings.Contains(value, "公告") || strings.Contains(value, "转载") || strings.Contains(value, "轉載"))
}

func (a *Adapter) stripTrailingStatus(text string) string {
	value := strings.TrimSpace(text)
	for {
		next := patternFor(keyTitleRangeSuffix).ReplaceAllString(value, "")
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
	normalEvidence := hasAnySelector(root, a.Metadata().NormalSelectors)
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
	return spaceOnlyRe.ReplaceAllString(value, "")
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
