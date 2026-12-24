package pixiv

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"log"
	"net/http"
	"net/url"
	"sort"
	"strconv"
	"strings"
	"time"

	"github.com/playwright-community/playwright-go"

	"file-sync-system/crawler-worker-go/internal/adapter/uaa"
	"file-sync-system/crawler-worker-go/internal/httpx"
	"file-sync-system/crawler-worker-go/internal/model"
	htmltext "file-sync-system/crawler-worker-go/internal/text"
	"file-sync-system/crawler-worker-go/internal/timeutil"
)

const (
	SiteCode        = "pixiv"
	BaseURL         = "https://www.pixiv.net"
	ImageHost       = "i.pximg.net"
	MaxCoverSize    = 5_242_880
	NewListLimit    = 20
	SearchPageSize  = 30
	RankingPageSize = 50
	SeriesLimit     = 30
	MaxRankingPage  = 2
	MaxSearchPage   = 25
	// MaxNewPages 「最近更新」按 lastId 游标最多翻多少页（每页 20 条）；「全部」时用它封顶。
	MaxNewPages = 20
	// MaxSeriesPages 系列目录按 last_order 游标最多翻多少页（每页 ≤30 章），防止死循环。
	MaxSeriesPages = 60
)

type Adapter struct{}

// requestBaseURL 返回接口基址：默认是线上 Pixiv，单测可用 setBaseURL 换成 httptest 服务。
var baseURLOverride string

func requestBaseURL() string {
	if baseURLOverride != "" {
		return baseURLOverride
	}
	return BaseURL
}

func New() *Adapter { return &Adapter{} }

func (a *Adapter) Metadata() model.Metadata {
	return model.Metadata{
		Code:            SiteCode,
		AllowedDomains:  []string{"www.pixiv.net", "pixiv.net", ImageHost},
		NormalSelectors: []string{"#novel-body", ".novel-body", "main"},
	}
}

func (a *Adapter) BuildListURLs(request map[string]any) ([]string, error) {
	scope := mapValue(request, "scope")
	filters := mapValue(scope, "filters")
	startURL := stringValue(scope, "startUrl")
	options := mapValue(request, "_site_options")
	if startURL != "" && isDetailURL(startURL) {
		return []string{normalizeURL(startURL)}, nil
	}
	if startURL != "" && isSeriesURL(startURL) {
		return []string{normalizeURL(startURL)}, nil
	}
	listType := firstNonEmpty(stringValue(filters, "listType"), stringValue(options, "listTypes"))
	if listType == "" || listType == "[]" {
		listType = "new"
	}
	switch listType {
	case "new":
		return []string{newListURL(options)}, nil
	case "ranking":
		mode := firstNonEmpty(stringValue(filters, "rankingMode"), "daily_r18")
		pages := requestedMaxPages(request, optionInt(options, "maxRankingPage", MaxRankingPage))
		urls := make([]string, 0, pages)
		for page := 1; page <= pages; page++ {
			urls = append(urls, rankingURL(mode, page))
		}
		return urls, nil
	case "user":
		userID := firstNonEmpty(stringValue(filters, "userId"), stringValue(filters, "uid"))
		if userID == "" {
			return nil, fmt.Errorf("Pixiv 用户作品需要 filters.userId")
		}
		return []string{fmt.Sprintf("%s/ajax/user/%s/profile/all?lang=zh", requestBaseURL(), url.PathEscape(userID))}, nil
	default:
		word := firstNonEmpty(stringValue(filters, "word"), firstKeyword(options))
		if word == "" {
			return nil, fmt.Errorf("Pixiv 搜索需要关键词 word 或站点参数 keywords")
		}
		pages := requestedMaxPages(request, MaxSearchPage)
		urls := make([]string, 0, pages)
		for page := 1; page <= pages; page++ {
			urls = append(urls, searchURL(word, page))
		}
		return urls, nil
	}
}

func (a *Adapter) EnumerateListURLs(ctx context.Context, page playwright.Page, request map[string]any) ([]string, error) {
	urls, err := a.BuildListURLs(request)
	if err != nil || len(urls) == 0 {
		return nil, err
	}
	session, err := newHTTPSession(request)
	if err != nil {
		return nil, err
	}
	if strings.Contains(urls[0], "/ajax/search/novels/") {
		body, err := session.get(ctx, urls[0])
		if err != nil {
			return nil, err
		}
		_, lastPage, _, err := parseNovelList(body)
		if err != nil {
			return nil, err
		}
		max := requestedMaxPages(request, MaxSearchPage)
		if lastPage < 1 {
			lastPage = 1
		}
		if lastPage > max {
			lastPage = max
		}
		filters := mapValue(mapValue(request, "scope"), "filters")
		word := firstNonEmpty(stringValue(filters, "word"), firstKeyword(mapValue(request, "_site_options")))
		result := make([]string, 0, lastPage)
		for pageNo := 1; pageNo <= lastPage; pageNo++ {
			result = append(result, searchURL(word, pageNo))
		}
		return result, nil
	}
	return urls, nil
}

func (a *Adapter) DiscoverDetails(ctx context.Context, page playwright.Page, currentURL string, request map[string]any) ([]model.DetailRef, error) {
	if isSeriesURL(currentURL) {
		seriesID := seriesIDFromURL(currentURL)
		if seriesID != "" {
			refs, complete, err := a.seriesRefs(ctx, seriesID, request)
			if err != nil {
				if errors.Is(err, ErrNotFound) {
					log.Printf("pixiv series gone, skip series=%s", seriesID)
					return nil, nil
				}
				return nil, err
			}
			if !complete {
				log.Printf("pixiv series catalog incomplete series=%s chapters=%d", seriesID, len(refs))
			}
			return refs, nil
		}
	}
	if isDetailURL(currentURL) {
		id := novelIDFromURL(currentURL)
		if isNumericID(id) {
			return []model.DetailRef{{
				SiteCode:  SiteCode,
				SourceID:  id,
				SourceURL: showURL(id),
				Title:     "",
			}}, nil
		}
	}
	session, err := newHTTPSession(request)
	if err != nil {
		return nil, err
	}
	if isNewListURL(currentURL) {
		return a.discoverNewList(ctx, session, currentURL, request)
	}
	body, err := session.get(ctx, currentURL)
	if err != nil {
		return nil, err
	}
	items, _, _, err := parseNovelList(body)
	if err != nil {
		return nil, err
	}
	refs, stats := a.buildRefs(items, request)
	if len(stats) > 0 {
		log.Printf("pixiv filter stats url=%s %v", currentURL, stats)
	}
	return refs, nil
}

// discoverNewList 按 lastId 游标把「最近更新」翻到 maxPages 页。
// /ajax/novel/new 的分页游标只能从上一页响应里拿，没法像搜索那样拼 p=1..N，
// 所以在一次 DiscoverDetails 内部串行翻页（否则 maxPages 和「全部」对它都不生效）。
func (a *Adapter) discoverNewList(ctx context.Context, session *httpSession, startURL string, request map[string]any) ([]model.DetailRef, error) {
	limit := newListLimitFromURL(startURL)
	pages := newListPageBudget(request)
	items, err := a.collectNewListItems(ctx, limit, pages, requestDelay(request), func(target string) ([]byte, error) {
		return session.get(ctx, target)
	})
	if err != nil {
		return nil, err
	}
	refs, stats := a.buildRefs(items, request)
	if len(stats) > 0 {
		log.Printf("pixiv filter stats list=new pages=%d %v", pages, stats)
	}
	return refs, nil
}

// collectNewListItems 串行翻「最近更新」：每页读 body.lastId 作为下一页游标。
// 首页失败必须返回错误（否则任务会被误判为「成功但没有内容」）；
// 后续页失败时保留已拿到的结果，拿不到新游标就停。
func (a *Adapter) collectNewListItems(ctx context.Context, limit, pages int, delay time.Duration, fetch func(string) ([]byte, error)) ([]novelItem, error) {
	if pages < 1 {
		pages = 1
	}
	result := make([]novelItem, 0, pages*limit)
	seen := make(map[string]bool, cap(result))
	lastID := ""
	for pageNo := 1; pageNo <= pages; pageNo++ {
		body, err := fetch(newListURLWithCursor(limit, lastID))
		if err != nil {
			if pageNo == 1 {
				log.Printf("pixiv new list first page failed lastId=%s: %v", lastID, err)
				return nil, fmt.Errorf("Pixiv 最近更新第 1 页抓取失败: %w", err)
			}
			log.Printf("pixiv new list stop at page=%d lastId=%s: %v", pageNo, lastID, err)
			break
		}
		items, _, cursor, err := parseNovelList(body)
		if err != nil {
			if pageNo == 1 {
				log.Printf("pixiv new list first page parse failed lastId=%s: %v", lastID, err)
				return nil, fmt.Errorf("Pixiv 最近更新第 1 页解析失败: %w", err)
			}
			log.Printf("pixiv new list stop at page=%d lastId=%s: %v", pageNo, lastID, err)
			break
		}
		log.Printf("pixiv new list page=%d/%d lastId=%s items=%d", pageNo, pages, lastID, len(items))
		for _, item := range items {
			if seen[item.ID] {
				continue
			}
			seen[item.ID] = true
			result = append(result, item)
		}
		if len(items) == 0 || cursor == "" || cursor == lastID {
			break
		}
		lastID = cursor
		sleepCtx(ctx, delay)
	}
	return result, nil
}

// buildRefs 把列表项过过滤闸门后转成 DetailRef，并返回按原因统计的丢弃数。
func (a *Adapter) buildRefs(items []novelItem, request map[string]any) ([]model.DetailRef, map[string]int) {
	filter := filterFromOptions(request)
	refs := make([]model.DetailRef, 0, len(items))
	stats := map[string]int{}
	for _, item := range items {
		// 没有正式书名（标题只有标点/空白）的作品先在这里丢掉，避免围绕它建出
		// 「列表采集 · 《.》」这种任务条目在详情阶段才发现没内容可抓。
		if !hasNovelTitle(item.Title) {
			stats["untitled"]++
			continue
		}
		// 书名黑名单：站内被大量套用、内容与书名无关的引流系列（如「五等分的雨姐」）
		// 在这里就丢弃，不进入详情队列，也不再为每个同名系列各跑一次系列目录请求。
		if ok, banned := filter.AcceptTitle(firstNonEmpty(item.SeriesTitle, item.Title)); !ok {
			stats["title:"+banned]++
			continue
		}
		ok, reason := filter.Accept(item.Language, item.XRestrict)
		if !ok {
			stats[reason]++
			continue
		}
		refs = append(refs, model.DetailRef{
			SiteCode:        SiteCode,
			SourceID:        item.ID,
			SourceURL:       showURL(item.ID),
			Title:           item.Title,
			Author:          item.Author,
			Tags:            item.Tags,
			ChapterNo:       item.SeriesOrder,
			SeriesKey:       item.SeriesID,
			SeriesTitle:     item.SeriesTitle,
			SourceUpdatedAt: timeutil.ParsePixivTime(item.CreateDate),
		})
	}
	return refs, stats
}

func (a *Adapter) GroupDetailRefs(refs []model.DetailRef, request map[string]any) []model.DetailRef {
	groups := make(map[string][]model.DetailRef)
	order := make([]string, 0)
	for _, ref := range refs {
		key := normalizeSeriesID(ref.SeriesKey)
		if key == "" {
			order = append(order, "single:"+ref.SourceID)
			groups["single:"+ref.SourceID] = []model.DetailRef{ref}
			continue
		}
		if _, ok := groups[key]; !ok {
			order = append(order, key)
		}
		groups[key] = append(groups[key], ref)
	}
	result := make([]model.DetailRef, 0, len(order))
	for _, key := range order {
		items := groups[key]
		if len(items) == 0 {
			continue
		}
		if !strings.HasPrefix(key, "single:") {
			sort.SliceStable(items, func(i, j int) bool {
				return items[i].ChapterNo < items[j].ChapterNo
			})
			merged := items[0]
			merged.SourceID = "series-" + strings.TrimPrefix(key, "series-")
			merged.SourceURL = seriesURL(key)
			merged.ChapterRefs = items
			merged.Title = firstNonEmpty(merged.SeriesTitle, merged.Title)
			result = append(result, merged)
			continue
		}
		result = append(result, items[0])
	}
	return result
}

func (a *Adapter) ParseDetail(ctx context.Context, page playwright.Page, ref model.DetailRef, request map[string]any) ([]model.Article, error) {
	session, err := newHTTPSession(request)
	if err != nil {
		return nil, err
	}
	chapterRefs := ref.ChapterRefs
	seriesID := ref.SeriesKey
	if seriesID == "" && isSeriesURL(ref.SourceURL) {
		seriesID = seriesIDFromURL(ref.SourceURL)
	}
	// 列表页只带「当轮出现过的那几章」；只要知道 seriesId 就去拉完整目录，
	// 不能因为 ChapterRefs 非空就跳过，否则系列永远只入库列表快照里的章节。
	tocComplete := false
	seriesIntro := ""
	if seriesID != "" {
		catalog, complete, catalogErr := a.seriesRefs(ctx, seriesID, request)
		if catalogErr != nil {
			// 拿不到目录就没有系列简介，不做付费引流判定，按原逻辑继续抓。
			log.Printf("pixiv series catalog failed series=%s: %v", seriesID, catalogErr)
		} else if len(catalog) > 0 {
			chapterRefs = mergeChapterRefs(catalog, chapterRefs)
			tocComplete = complete
			seriesIntro = catalog[0].Intro
			ref.Title = firstNonEmpty(catalog[0].SeriesTitle, ref.SeriesTitle, ref.Title)
			ref.Author = firstNonEmpty(catalog[0].Author, ref.Author)
			ref.Intro = firstNonEmpty(ref.Intro, seriesIntro)
			log.Printf("pixiv series catalog series=%s chapters=%d complete=%v", seriesID, len(chapterRefs), complete)
		}
	}
	// 书名黑名单：系列目录拿到真实系列名后立刻判定，命中就整本不抓、不发起任何章节请求。
	// 详情任务（直接贴链接）不经过列表层的 buildRefs，必须在这里再拦一次。
	if seriesID != "" && tocComplete {
		catalogTitle := firstNonEmpty(ref.SeriesTitle, ref.Title)
		if ok, banned := filterFromOptions(request).AcceptTitle(catalogTitle); !ok {
			log.Printf("pixiv title blacklist skip sourceId=%s series=%s title=%s", ref.SourceID, seriesID, banned)
			return nil, &SkipError{Reason: "title_blacklist", Message: "已跳过书名黑名单作品：" + banned, Keyword: banned}
		}
	}
	// 系列简介命中付费引流关键词：整本不抓，且不发起任何章节请求（§B3.9）。
	if seriesID != "" && tocComplete {
		if ok, reason, keyword := filterFromOptions(request).AcceptIntro(seriesIntro); !ok {
			log.Printf("pixiv purchase intro skip sourceId=%s series=%s keyword=%s", ref.SourceID, seriesID, keyword)
			return nil, &SkipError{Reason: reason, Message: "已跳过付费引流作品", Keyword: keyword}
		}
	}
	if len(chapterRefs) == 0 {
		chapterRefs = []model.DetailRef{{
			SiteCode:  SiteCode,
			SourceID:  ref.SourceID,
			SourceURL: showURL(ref.SourceID),
		}}
	}
	details := make([]novelDetail, 0, len(chapterRefs))
	// 整本抓取时一章一个请求，按任务配置的请求间隔放慢，避免一次性打出几百个请求被限流。
	chapterDelay := requestDelay(request)
	filter := filterFromOptions(request)
	// 抓一章、存一章：pipeline 注入的 _save_chapter 回调（内部走 SaveArticleChapter，一章一个事务）。
	// 边抓边存，中途失败不会把这一本已抓到的章节一起丢掉，任务详情里也能实时看到逐章推进；
	// 拿不到回调（例如单测直接调 ParseDetail）时退回「整本返回、由 pipeline 统一保存」。
	saveChapter, _ := request["_save_chapter"].(func(model.Article, model.Chapter) error)
	// 边抓边存时把本书总章数交给 pipeline：落库回调写的「抓取并入库第 N 章（n/N）」日志带上进度。
	reportChapter, _ := request["_chapter_progress"].(func(ref model.DetailRef, bookTitle string, chapterTotal, done, chapterNo int, chapterTitle string))
	if saveChapter != nil {
		request["_chapter_total"] = len(chapterRefs)
	}
	// articleHeader 缓存首章落库时的文章头（已剥离封面 base64），后续章复用它，避免重复上传封面。
	var articleHeader []model.Article
	var ready map[string]bool
	if lookup, ok := request["_ready_chapters"].(func(string, string, string) map[string]bool); ok && saveChapter != nil {
		ready = lookup(ref.SourceID, ref.Title, ref.Author)
	}
	skipped := 0
	for index, chapter := range chapterRefs {
		if index > 0 && index%20 == 0 {
			log.Printf("pixiv series detail series=%s progress=%d/%d", seriesID, index, len(chapterRefs))
		}
		id := chapter.SourceID
		if id == "" {
			id = novelIDFromURL(chapter.SourceURL)
		}
		if !isNumericID(id) {
			continue
		}
		if saveChapter != nil && ready[id] {
			skipped++
			if reportChapter != nil && (index+1 == len(chapterRefs) || skipped%50 == 0) {
				reportChapter(ref, ref.Title, len(chapterRefs), index+1, chapter.ChapterNo, chapter.ChapterTitle)
			}
			continue
		}
		if index > skipped {
			sleepCtx(ctx, chapterDelay)
		}
		body, err := session.get(ctx, detailURL(id))
		if err != nil {
			// 单章被删除/转私有（404）不该让整本甚至整个任务失败：跳过这一章继续。
			if errors.Is(err, ErrNotFound) {
				log.Printf("pixiv novel gone, skip id=%s", id)
				continue
			}
			return nil, err
		}
		detail, err := parseNovelDetail(id, body)
		if err != nil {
			return nil, err
		}
		// 没有正式书名（标题只有标点，例如「.」「…」「《》」）：这类作品按噪声跳过整本，
		// 不把占位标题写进书库。
		if !hasNovelTitle(detail.Title) && !hasNovelTitle(ref.Title) {
			log.Printf("pixiv untitled novel skip sourceId=%s id=%s title=%q", ref.SourceID, id, detail.Title)
			return nil, &SkipError{Reason: "untitled", Message: "已跳过没有正式书名的作品"}
		}
		// 书名黑名单兜底：没有系列目录（单篇作品）时按作品标题判定；
		// 系列在拿到目录时已经判过，这里再判一次成本为零，也覆盖目录拿不全的情况。
		if ok, banned := filter.AcceptTitle(firstNonEmpty(detail.Title, ref.Title)); !ok {
			log.Printf("pixiv title blacklist skip sourceId=%s id=%s title=%s", ref.SourceID, id, banned)
			return nil, &SkipError{Reason: "title_blacklist", Message: "已跳过书名黑名单作品：" + banned, Keyword: banned}
		}
		// 简介过滤：单篇先取详情才能看到简介；系列则看「第一章的章节简介」——
		// 系列 meta.Caption 经常为空或与章节简介不同（AI 引流、外链广告都写在章节简介里），
		// 第一章命中就整本跳过，避免把几十章抓完才入库。
		if index == 0 {
			if ok, reason, keyword := filter.AcceptIntro(detail.Description); !ok {
				log.Printf("pixiv purchase intro skip sourceId=%s series=%s keyword=%s", ref.SourceID, seriesID, keyword)
				return nil, &SkipError{Reason: reason, Message: "已跳过付费引流作品", Keyword: keyword}
			}
		}
		if detail.SeriesOrder == 0 {
			detail.SeriesOrder = index + 1
		}
		details = append(details, detail)
		if saveChapter == nil {
			continue
		}
		// 第一帧（或第一章）先落一次文章头：封面、简介、元信息随首章一起入库，
		// 后面每章只带轻量文章头，不重复上传封面。
		var parent *model.Article
		if len(articleHeader) == 0 {
			first := buildPixivArticle(ctx, session, ref, seriesID, tocComplete, details, true)
			// 逐章接口只有本次抓取的部分内容，全书字数由后端在每次提交时汇总。
			first.WordCount = 0
			if seriesID != "" {
				first.Metadata["seriesChapterCount"] = len(chapterRefs)
			}
			parent = &first
			articleHeader = []model.Article{withoutCover(first)}
		} else {
			header := articleHeader[0]
			parent = &header
		}
		var item model.Chapter
		if len(parent.Chapters) > 0 {
			item = parent.Chapters[0]
			parent.Chapters = nil
		} else {
			item = buildPixivChapter(ctx, session, detail, index+1)
		}
		if err := saveChapter(*parent, item); err != nil {
			// 已入库的章节保留：退回给 pipeline 统一处理保存失败（暂停/记失败/继续下一本）。
			return nil, err
		}
		// 每章落库后立刻推进任务进度（任务详情实时显示《书名》已处理 n/N），不等整本抓完。
		if reportChapter != nil {
			reportChapter(ref, parent.Title, len(chapterRefs), index+1, item.ChapterNo, item.Title)
		}
	}
	if skipped > 0 {
		log.Printf("pixiv incremental sourceId=%s ready=%d fetched=%d", ref.SourceID, skipped, len(details))
	}
	if len(details) == 0 {
		return nil, nil
	}
	if len(articleHeader) > 0 {
		// 已经逐章落库：把首章那次的文章头交回 pipeline（标识「这本书已抓完」），
		// 但清空章节与文章级正文——pipeline 据内容判重/收缩保护/收尾，不能拿旧快照再保存一遍。
		summary := articleHeader[0]
		summary.Chapters = nil
		summary.ContentText = ""
		summary.ContentMarkdown = ""
		summary.ContentHTML = ""
		return []model.Article{summary}, nil
	}
	return []model.Article{buildPixivArticle(ctx, session, ref, seriesID, tocComplete, details, true)}, nil
}

// buildPixivArticle 把整本详情组装成一篇 article。
// withCover=true 时顺带下载封面（封面随首章入库）：逐章模式下只有第一帧才需要，后续章复用缓存头。
func buildPixivArticle(ctx context.Context, session *httpSession, ref model.DetailRef, seriesID string, tocComplete bool,
	details []novelDetail, withCover bool) model.Article {
	first := details[0]
	article := model.Article{
		SiteCode:        SiteCode,
		SourceID:        ref.SourceID,
		SourceURL:       ref.SourceURL,
		Title:           firstNonEmpty(ref.Title, first.Title, "Pixiv 作品 "+ref.SourceID),
		Author:          firstNonEmpty(ref.Author, first.Author),
		Intro:           firstNonEmpty(ref.Intro, stripHTML(first.Description)),
		CoverURL:        first.CoverURL,
		Category:        firstNonEmpty(ref.Category, first.Genre),
		Tags:            firstNonEmptySlice(ref.Tags, first.Tags),
		SourceUpdatedAt: timeutil.ParsePixivTime(first.UploadDate),
		Metadata: map[string]any{
			"language":    first.Language,
			"xRestrict":   first.XRestrict,
			"seriesId":    first.SeriesID,
			"seriesTitle": first.SeriesTitle,
		},
	}
	// xRestrict 是年龄限制，Pixiv 没有肉量字段。作品和章节均省略 pornRate。
	// 封面随采集一起下载（与 UAA 一致）：任务代理已由 runtime-config 下发到 session，
	// 入库时后端直接把 base64 写 silo，书库首次展示不再触发懒回填/图片代理兜底。
	if withCover {
		if coverURL := strings.TrimSpace(article.CoverURL); coverURL != "" {
			if cover, coverErr := downloadPixivCover(ctx, session, coverURL); coverErr != nil {
				log.Printf("pixiv cover download failed sourceId=%s url=%s err=%v", ref.SourceID, coverURL, coverErr)
			} else {
				article.CoverBase64 = cover.Base64
				article.CoverMimeType = cover.MimeType
				article.CoverSizeBytes = cover.SizeBytes
				article.CoverHash = cover.Hash
			}
		}
	}
	for index, detail := range details {
		chapter := buildPixivChapter(ctx, session, detail, index+1)
		article.Chapters = append(article.Chapters, chapter)
		// 字数必须按**清洗后的正文**统计：pixiv 正文是 HTML，直接数字符会把 <p>/<br>/实体算进去
		article.WordCount += htmltext.WordCount(chapter.ContentText)
	}
	if len(article.Chapters) > 0 {
		article.ContentText = article.Chapters[0].ContentText
		article.ContentHash = article.Chapters[0].ContentHash
	}
	if seriesID != "" {
		// 系列：记录目录规模；没拿到完整目录时打标记，避免把局部当完整。
		article.Metadata["seriesChapterCount"] = len(article.Chapters)
		if !tocComplete {
			article.Metadata["tocIncomplete"] = true
		}
	}
	return article
}

// buildPixivChapter 把单章详情转成可落库章节；fallbackNo 用于 SeriesOrder 缺失时按目录顺序补齐。
func buildPixivChapter(ctx context.Context, session *httpSession, detail novelDetail, fallbackNo int) model.Chapter {
	content, images := inlineImages(ctx, session, detail)
	chapter := model.Chapter{
		Images:          images,
		SourceID:        detail.ID,
		ChapterNo:       detail.SeriesOrder,
		Title:           detail.Title,
		ContentText:     content,
		ContentMarkdown: content,
		ContentHash:     htmltext.ContentHash(detail.Title, detail.Author, content),
		SourceURL:       showURL(detail.ID),
	}
	if chapter.ChapterNo <= 0 {
		chapter.ChapterNo = fallbackNo
	}
	return chapter
}

// withoutCover 返回不带封面 base64 的文章头：逐章保存时封面只随首章上传一次，
// 后续章不必把几百 KB 的 base64 重复发几百遍。
func withoutCover(article model.Article) model.Article {
	article.Chapters = nil
	article.CoverBase64 = ""
	article.CoverMimeType = ""
	article.CoverSizeBytes = 0
	article.CoverHash = ""
	return article
}

// FetchHTTP 用 Cookie + UA + 代理直接抓 JSON/HTML，不启动浏览器。
func (a *Adapter) FetchHTTP(ctx context.Context, rawURL string, request map[string]any) (string, error) {
	session, err := newHTTPSession(request)
	if err != nil {
		return "", err
	}
	return session.getText(ctx, rawURL)
}

func (a *Adapter) UseDirectHTTP(request map[string]any) bool {
	if provider, ok := request["_http_cookie_provider"].(*httpx.CookieProvider); ok && provider != nil {
		// 这里只判断「是否走 HTTP 直连」，不要顺手触发一次 Cookie 读取：读 Cookie 会请求
		// CloakBrowser Manager，失败时会被上层包装成任务级错误。真正的 Cookie 读取与报错
		// 留给首个请求（session.get）上报，错误信息才对得上原因。
		return true
	}
	cookie, _ := request["_http_cookie"].(string)
	return strings.TrimSpace(cookie) != ""
}

func (a *Adapter) HTTPCookieDomain() string { return "pixiv.net" }

// seriesRefs 拉系列完整目录：按 last_order 游标逐页翻（每页 ≤30 章）。
// 返回的 complete=false 表示没拿全（翻页上限或接口异常），调用方要写 metadata.tocIncomplete。
func (a *Adapter) seriesRefs(ctx context.Context, seriesID string, request map[string]any) ([]model.DetailRef, bool, error) {
	seriesID = normalizeSeriesID(seriesID)
	if seriesID == "" {
		return nil, false, nil
	}
	session, err := newHTTPSession(request)
	if err != nil {
		return nil, false, err
	}
	items, complete, err := a.fetchSeriesItems(ctx, seriesID, seriesContentLimit(request), requestDelay(request), func(target string) ([]byte, error) {
		return session.get(ctx, target)
	})
	if err != nil {
		if errors.Is(err, ErrNotFound) {
			// 系列被删除/转私有：目录拿不到，交给调用方按「跳过」处理。
			log.Printf("pixiv series gone series=%s", seriesID)
			return nil, false, ErrNotFound
		}
		return nil, false, err
	}
	if len(items) == 0 {
		return nil, complete, nil
	}
	meta, metaErr := a.fetchSeriesMeta(ctx, seriesID, request)
	if metaErr != nil {
		log.Printf("pixiv series metadata load failed series=%s: %v", seriesID, metaErr)
	}
	refs := make([]model.DetailRef, 0, len(items))
	for index, item := range items {
		refs = append(refs, model.DetailRef{
			SiteCode:     SiteCode,
			SourceID:     item.ID,
			SourceURL:    showURL(item.ID),
			ChapterNo:    item.Order,
			SeriesKey:    seriesID,
			SeriesTitle:  meta.Title,
			ChapterTitle: item.Title,
			Author:       meta.Author,
			Category:     meta.Genre,
			Tags:         meta.Tags,
			Intro:        meta.Caption,
		})
		if refs[index].ChapterNo <= 0 {
			refs[index].ChapterNo = index + 1
		}
	}
	sort.SliceStable(refs, func(i, j int) bool { return refs[i].ChapterNo < refs[j].ChapterNo })
	return refs, complete, nil
}

// fetchSeriesItems 按 contentOrder 游标翻系列目录。接口按 contentOrder 倒序返回，
// 把当前页最后一条（最小）的 order 传给 last_order 就能拿到下一页；不足一页即到底。
// fetch 由调用方注入，方便单测。
func (a *Adapter) fetchSeriesItems(ctx context.Context, seriesID string, limit int, delay time.Duration, fetch func(string) ([]byte, error)) ([]seriesItem, bool, error) {
	if limit <= 0 || limit > SeriesLimit {
		limit = SeriesLimit
	}
	result := make([]seriesItem, 0, limit)
	seen := make(map[string]bool, limit)
	lastOrder := 0
	for page := 0; page < MaxSeriesPages; page++ {
		body, err := fetch(seriesContentURLWithCursor(seriesID, lastOrder, limit))
		if err != nil {
			return result, false, err
		}
		items := collectSeriesIDs(body)
		added := 0
		cursor := 0
		for _, item := range items {
			if item.ID != "" && seen[item.ID] {
				continue
			}
			seen[item.ID] = true
			result = append(result, item)
			added++
			if item.Order > 0 && (cursor == 0 || item.Order < cursor) {
				cursor = item.Order
			}
		}
		if len(items) < limit || added == 0 {
			log.Printf("pixiv series page=%d last_order=%d items=%d added=%d done", page+1, lastOrder, len(items), added)
			return result, true, nil
		}
		if cursor <= 1 || cursor == lastOrder {
			return result, true, nil
		}
		log.Printf("pixiv series page=%d last_order=%d items=%d added=%d next=%d", page+1, lastOrder, len(items), added, cursor)
		lastOrder = cursor
		sleepCtx(ctx, delay)
	}
	log.Printf("pixiv series catalog truncated series=%s pages=%d chapters=%d", seriesID, MaxSeriesPages, len(result))
	return result, false, nil
}

// mergeChapterRefs 合并系列目录与列表页章节：按作品 id 去重，按章号升序（章号为 0 的排最后）。
func mergeChapterRefs(primary, extra []model.DetailRef) []model.DetailRef {
	seen := make(map[string]bool, len(primary)+len(extra))
	merged := make([]model.DetailRef, 0, len(primary)+len(extra))
	for _, group := range [][]model.DetailRef{primary, extra} {
		for _, ref := range group {
			id := ref.SourceID
			if id == "" {
				id = novelIDFromURL(ref.SourceURL)
			}
			if id == "" || seen[id] {
				continue
			}
			seen[id] = true
			if ref.SourceID == "" {
				ref.SourceID = id
			}
			if ref.SourceURL == "" {
				ref.SourceURL = showURL(id)
			}
			merged = append(merged, ref)
		}
	}
	sort.SliceStable(merged, func(i, j int) bool {
		left, right := merged[i].ChapterNo, merged[j].ChapterNo
		switch {
		case left == right:
			return merged[i].SourceID < merged[j].SourceID
		case left == 0:
			return false
		case right == 0:
			return true
		default:
			return left < right
		}
	})
	return merged
}

type seriesMeta struct {
	Title    string
	Caption  string
	Author   string
	Genre    string
	Tags     []string
	CoverURL string
}

func (a *Adapter) fetchSeriesMeta(ctx context.Context, seriesID string, request map[string]any) (seriesMeta, error) {
	session, err := newHTTPSession(request)
	if err != nil {
		return seriesMeta{}, err
	}
	body, err := session.get(ctx, seriesMetaURL(seriesID))
	if err != nil {
		return seriesMeta{}, err
	}
	return parseSeriesMeta(body)
}

func parseSeriesMeta(data []byte) (seriesMeta, error) {
	env, err := parseEnvelope(data)
	if err != nil {
		return seriesMeta{}, err
	}
	var root map[string]any
	if err := json.Unmarshal(env.Body, &root); err != nil {
		return seriesMeta{}, fmt.Errorf("Pixiv 系列详情解析失败: %w", err)
	}
	meta := seriesMeta{
		Title:   stringAny(root["title"]),
		Caption: stripHTML(stringAny(root["caption"])),
		Author:  stringAny(root["userName"]),
		Genre:   stringAny(root["genreId"]),
		Tags:    tagsAny(root["tags"]),
	}
	if cover, ok := root["cover"].(map[string]any); ok {
		if urls, ok := cover["urls"].(map[string]any); ok {
			meta.CoverURL = firstString(urls["original"], urls["1200x1200"], urls["480mw"])
		}
	}
	if meta.CoverURL == "" {
		if first, ok := root["firstEpisode"].(map[string]any); ok {
			meta.CoverURL = stringAny(first["url"])
		}
	}
	return meta, nil
}

type seriesItem struct {
	ID    string
	Order int
	Title string
}

// collectSeriesIDs 只从 body.page.seriesContents 取章节列表：
// 章号在 series.contentOrder 里，接口按它倒序返回。
// 不能在整个 body 上泛走：body.thumbnails 里也有带 id/title 的对象，会重复采集。
func collectSeriesIDs(data []byte) []seriesItem {
	env, err := parseEnvelope(data)
	if err != nil {
		return nil
	}
	var root map[string]any
	if err := json.Unmarshal(env.Body, &root); err != nil {
		return nil
	}
	page, _ := root["page"].(map[string]any)
	contents, _ := page["seriesContents"].([]any)
	result := make([]seriesItem, 0, len(contents))
	for _, raw := range contents {
		item, ok := raw.(map[string]any)
		if !ok {
			continue
		}
		id := stringAny(item["id"])
		title := stringAny(item["title"])
		if id == "" || title == "" {
			continue
		}
		order := 0
		if series, ok := item["series"].(map[string]any); ok {
			order = intAnyDefault(series["contentOrder"], series["order"], 0)
		}
		if order == 0 {
			order = intAnyDefault(item["order"], item["contentOrder"], 0)
		}
		result = append(result, seriesItem{ID: id, Order: order, Title: title})
	}
	return result
}

func searchURL(word string, page int) string {
	values := url.Values{}
	values.Set("word", word)
	values.Set("order", "date_d")
	values.Set("mode", "r18")
	values.Set("p", strconv.Itoa(page))
	values.Set("s_mode", "s_tag_full")
	values.Set("type", "all")
	values.Set("lang", "zh")
	values.Set("work_lang", "zh-cn")
	return fmt.Sprintf("%s/ajax/search/novels/%s?%s", requestBaseURL(), url.PathEscape(word), values.Encode())
}

func newListURL(options map[string]any) string {
	return newListURLWithCursor(optionInt(options, "newListLimit", NewListLimit), "0")
}

// newListURLWithCursor 生成「最近更新」某页的地址：lastId 由上一页响应的 body.lastId 提供。
func newListURLWithCursor(limit int, lastID string) string {
	if limit <= 0 || limit > NewListLimit {
		limit = NewListLimit
	}
	if strings.TrimSpace(lastID) == "" {
		lastID = "0"
	}
	return fmt.Sprintf("%s/ajax/novel/new?lastId=%s&limit=%d&r18=true&mode=all&lang=zh", requestBaseURL(), url.QueryEscape(lastID), limit)
}

func rankingURL(mode string, page int) string {
	values := url.Values{}
	values.Set("mode", mode)
	values.Set("p", strconv.Itoa(page))
	values.Set("lang", "zh")
	return fmt.Sprintf("%s/ajax/ranking/novel?%s", requestBaseURL(), values.Encode())
}

func detailURL(id string) string {
	return fmt.Sprintf("%s/ajax/novel/%s?lang=zh", requestBaseURL(), url.PathEscape(id))
}

func showURL(id string) string {
	return fmt.Sprintf("%s/novel/show.php?id=%s", requestBaseURL(), url.PathEscape(id))
}

func seriesURL(id string) string {
	return fmt.Sprintf("%s/novel/series/%s", requestBaseURL(), url.PathEscape(id))
}

func seriesContentURL(id string) string {
	return seriesContentURLWithCursor(id, 0, SeriesLimit)
}

// seriesContentURLWithCursor 生成系列目录某页的地址：last_order 传上一页最后一条的 contentOrder。
func seriesContentURLWithCursor(id string, lastOrder, limit int) string {
	if limit <= 0 || limit > SeriesLimit {
		limit = SeriesLimit
	}
	if lastOrder < 0 {
		lastOrder = 0
	}
	return fmt.Sprintf("%s/ajax/novel/series_content/%s?last_order=%d&limit=%d&lang=zh", requestBaseURL(), url.PathEscape(id), lastOrder, limit)
}

func seriesMetaURL(id string) string {
	return fmt.Sprintf("%s/ajax/novel/series/%s", requestBaseURL(), url.PathEscape(id))
}

func isDetailURL(value string) bool {
	lowered := strings.ToLower(value)
	// 只认 Pixiv 的作品详情入口；/ajax/novel/new、/novel 列表页不能当详情。
	return strings.Contains(lowered, "/novel/show.php") || strings.Contains(lowered, "/novel/show.php?id=") || strings.Contains(lowered, "/novel/show.php/")
}

func isSeriesURL(value string) bool {
	lowered := strings.ToLower(value)
	return strings.Contains(lowered, "/novel/series/") || strings.Contains(lowered, "seriesid=")
}

func novelIDFromURL(value string) string {
	parsed, err := url.Parse(value)
	if err != nil {
		return ""
	}
	id := parsed.Query().Get("id")
	if isNumericID(id) {
		return id
	}
	return ""
}

func isNumericID(value string) bool {
	text := strings.TrimSpace(value)
	if text == "" {
		return false
	}
	for _, ch := range text {
		if ch < '0' || ch > '9' {
			return false
		}
	}
	return true
}

func seriesIDFromURL(value string) string {
	parsed, err := url.Parse(value)
	if err != nil {
		return ""
	}
	if id := parsed.Query().Get("seriesId"); id != "" {
		return normalizeSeriesID(id)
	}
	lowered := strings.ToLower(parsed.Path)
	marker := "/novel/series/"
	index := strings.Index(lowered, marker)
	if index >= 0 {
		return normalizeSeriesID(strings.Trim(parsed.Path[index+len(marker):], "/"))
	}
	return ""
}

func normalizeURL(value string) string {
	if strings.HasPrefix(value, "http") {
		return value
	}
	return BaseURL + value
}

func filterFromOptions(request map[string]any) Filter {
	options := mapValue(request, "_site_options")
	// 书名黑名单：站点参数是常驻配置（所有任务生效），任务里也允许临时追加/覆盖同名项。
	skipTitles := optionStrings(options, "skipTitles")
	if taskOptions, ok := request["options"].(map[string]any); ok && taskOptions != nil {
		if override := optionStrings(taskOptions, "skipTitles"); len(override) > 0 {
			skipTitles = override
		}
	}
	return Filter{
		RequireSimplifiedChinese: optionBool(options, "requireZhCn", true),
		RequireR18:               optionBool(options, "requireR18", true),
		MaxXRestrict:             optionInt(options, "xRestrictMax", 2),
		// 默认开启：系列/作品简介命中付费引流关键词就不抓。
		SkipPurchaseIntro: optionBool(options, "skipPurchaseIntro", true),
		PurchaseKeywords:  optionStrings(options, "purchaseKeywords"),
		SkipTitles:        skipTitles,
	}
}

// optionStrings 读取站点参数里的字符串数组；类型不符时返回 nil（由调用方用默认值兜底）。
func optionStrings(options map[string]any, key string) []string {
	value, ok := options[key]
	if !ok || value == nil {
		return nil
	}
	switch typed := value.(type) {
	case []string:
		return typed
	case []any:
		result := make([]string, 0, len(typed))
		for _, item := range typed {
			if text, ok := item.(string); ok && strings.TrimSpace(text) != "" {
				result = append(result, strings.TrimSpace(text))
			}
		}
		return result
	case string:
		parts := strings.FieldsFunc(typed, func(r rune) bool { return r == ',' || r == '，' || r == '\n' })
		result := make([]string, 0, len(parts))
		for _, part := range parts {
			if trimmed := strings.TrimSpace(part); trimmed != "" {
				result = append(result, trimmed)
			}
		}
		return result
	default:
		return nil
	}
}

func requestedMaxPages(request map[string]any, fallback int) int {
	scope := mapValue(request, "scope")
	if value, ok := scope["maxPages"].(float64); ok {
		page := int(value)
		if page <= 0 {
			return fallback
		}
		return page
	}
	if value, ok := scope["maxPages"].(int); ok {
		if value <= 0 {
			return fallback
		}
		return value
	}
	return 1
}

func isNewListURL(value string) bool {
	return strings.Contains(strings.ToLower(value), "/ajax/novel/new")
}

// newListLimitFromURL 沿用任务给的第一页 limit（默认 20，接口上限 20）。
func newListLimitFromURL(value string) int {
	parsed, err := url.Parse(value)
	if err != nil {
		return NewListLimit
	}
	limit, err := strconv.Atoi(parsed.Query().Get("limit"))
	if err != nil || limit <= 0 || limit > NewListLimit {
		return NewListLimit
	}
	return limit
}

// newListPageBudget 「最近更新」翻几页：显式 maxPages 就按它；「全部」（maxPages<=0 或
// fetchAllListPages=true）按 MaxNewPages 封顶，避免游标翻页无限跑。
func newListPageBudget(request map[string]any) int {
	if fetchAllListPages(request) {
		return MaxNewPages
	}
	pages := requestedMaxPages(request, MaxNewPages)
	if pages < 1 {
		pages = 1
	}
	if pages > MaxNewPages {
		pages = MaxNewPages
	}
	return pages
}

// fetchAllListPages 与 pipeline 的口径一致：显式打开「全部」，或 maxPages<=0。
func fetchAllListPages(request map[string]any) bool {
	if optionBool(mapValue(request, "options"), "fetchAllListPages", false) {
		return true
	}
	return optionInt(mapValue(request, "scope"), "maxPages", 1) <= 0
}

// seriesContentLimit 系列目录每页条数（站点参数 seriesContentLimit，接口上限 30）。
func seriesContentLimit(request map[string]any) int {
	limit := optionInt(mapValue(request, "_site_options"), "seriesContentLimit", SeriesLimit)
	if limit <= 0 || limit > SeriesLimit {
		limit = SeriesLimit
	}
	return limit
}

// requestDelay 页面之间的停顿，由 pipeline 用 CRAWLER_REQUEST_DELAY_SECONDS 注入。
func requestDelay(request map[string]any) time.Duration {
	if value, ok := request["_request_delay"].(time.Duration); ok {
		return value
	}
	return 0
}

func sleepCtx(ctx context.Context, delay time.Duration) {
	if delay <= 0 {
		return
	}
	select {
	case <-ctx.Done():
	case <-time.After(delay):
	}
}

func firstKeyword(options map[string]any) string {
	value, ok := options["keywords"]
	if !ok {
		return ""
	}
	switch typed := value.(type) {
	case []any:
		for _, item := range typed {
			if text, ok := item.(string); ok && strings.TrimSpace(text) != "" {
				return strings.TrimSpace(text)
			}
		}
	case []string:
		for _, text := range typed {
			if strings.TrimSpace(text) != "" {
				return strings.TrimSpace(text)
			}
		}
	case string:
		return strings.TrimSpace(typed)
	}
	return ""
}

func optionString(options map[string]any, key, fallback string) string {
	if value, ok := options[key].(string); ok && strings.TrimSpace(value) != "" {
		return value
	}
	return fallback
}

func optionInt(options map[string]any, key string, fallback int) int {
	if value, ok := options[key].(float64); ok {
		return int(value)
	}
	if value, ok := options[key].(int); ok {
		return value
	}
	return fallback
}

func optionBool(options map[string]any, key string, fallback bool) bool {
	if value, ok := options[key].(bool); ok {
		return value
	}
	return fallback
}

func mapValue(request map[string]any, key string) map[string]any {
	if value, ok := request[key].(map[string]any); ok {
		return value
	}
	return map[string]any{}
}

func stringValue(values map[string]any, key string) string {
	if value, ok := values[key].(string); ok {
		return strings.TrimSpace(value)
	}
	return ""
}

func firstNonEmpty(values ...string) string {
	for _, value := range values {
		if text := strings.TrimSpace(value); text != "" {
			return text
		}
	}
	return ""
}

func stripHTML(value string) string {
	replacer := strings.NewReplacer("<br />", "\n", "<br/>", "\n", "<br>", "\n")
	text := replacer.Replace(value)
	for strings.Contains(text, "<") {
		start := strings.Index(text, "<")
		end := strings.Index(text[start:], ">")
		if end < 0 {
			break
		}
		text = text[:start] + text[start+end+1:]
	}
	return strings.TrimSpace(strings.ReplaceAll(text, "\u2028", "\n"))
}

// downloadPixivCover 用任务有效代理下载封面；pixiv 图床需要主站 Referer。
func downloadPixivCover(ctx context.Context, session *httpSession, coverURL string) (uaa.CoverData, error) {
	proxyAddr, _ := session.request["_http_proxy"].(string)
	client := &http.Client{
		Timeout:   60 * time.Second,
		Transport: &http.Transport{Proxy: httpx.ProxyFuncFor(proxyAddr)},
	}
	return uaa.DownloadImage(ctx, client, coverURL, map[string]string{"Referer": BaseURL + "/"})
}
