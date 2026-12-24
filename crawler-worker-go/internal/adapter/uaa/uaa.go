package uaa

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"html"
	"log"
	"math/rand"
	"net/url"
	"regexp"
	"strconv"
	"strings"
	"time"

	"github.com/PuerkitoBio/goquery"
	"github.com/playwright-community/playwright-go"

	"file-sync-system/crawler-worker-go/internal/illustration"
	"file-sync-system/crawler-worker-go/internal/model"
	htmltext "file-sync-system/crawler-worker-go/internal/text"
	"file-sync-system/crawler-worker-go/internal/timeutil"
	"file-sync-system/crawler-worker-go/internal/verification"
)

const (
	SiteCode                      = "uaa"
	BaseURL                       = "https://www.uaa.com"
	DefaultChapterReadDelay       = 30 * time.Second
	DefaultChapterReadDelayJitter = 2 * time.Second
	maxUAAAllListPages            = 10_000
)

var updateParenRe = regexp.MustCompile(`[（(]\s*([^()（）]+?)\s*[）)]`)

type Adapter struct{}

type ChapterRef struct {
	ID    string
	URL   string
	Title string
	// 分卷：UAA 目录里 type=2 的节点是卷，卷内章节的章号从「第1章」重新开始。
	// 没有分卷信息的来源保持零值。
	VolumeSourceID string
	VolumeNo       int
	VolumeTitle    string
}

type CoverData = illustration.CoverData

type ExistingChapter struct {
	SourceID string
	Title    string
}

type ArticleSummary struct {
	Exists         bool
	SourceID       string
	WordCount      int
	ContentHash    string
	HasCoverBase64 bool
	Chapters       []ExistingChapter
	Metadata       map[string]any
}

type ParseDetailOptions struct {
	ReadyChapters   func(source, title, author string) map[string]bool
	ArticleSummary  func(siteCode, sourceID string) (ArticleSummary, error)
	SaveChapter     func(article model.Article, chapter model.Chapter) error
	DownloadCover   func(coverURL string) (CoverData, error)
	ParseChapter    func(chapterRef ChapterRef, chapterNo int, novelTitle, author string) (model.Chapter, error)
	ChapterProgress func(ref model.DetailRef, bookTitle string, total, done, chapterNo int, chapterTitle string)
	// ChapterSkipped 声明「本章没有入库，且是主动跳过」。与 ChapterProgress 分离的原因：
	// ChapterProgress 同时用于「已入库」和「已跳过」，界面无法区分，历史上曾把额度耗尽后的
	// 跳过渲染成「已处理 第N章」，让人误以为还在抓会员章节（2026-12-02 误报）。
	// reason 取值见 SkipReason*；done 仍是含跳过的累计章数（进度条语义不变）。
	ChapterSkipped func(ref model.DetailRef, bookTitle string, total, done, chapterNo int, chapterTitle, reason string)
	ChapterDelay   time.Duration
	ChapterJitter  time.Duration
	CancelCheck    func(context.Context) error
	// ReserveChapter 在读取每章正文前预留 1 次每日额度；nil 表示该账户不限或未启用。
	ReserveChapter func(context.Context) error
	// ReleaseChapter 在没拿到有效正文时退回额度（478 不退回）。
	ReleaseChapter func(context.Context)
	// BackfillVolumes 把目录里的分卷信息回填到**已有正文**的章节（只改元数据、不重抓正文）。
	// 增量采集会跳过已有正文的章节，存量书因此永远拿不到卷字段（V43），
	// worker 在解析完目录后一次性把整批卷信息交给后端。
	BackfillVolumes func(siteCode, sourceID string, chapters []ChapterVolumeInfo) error
}

// ChapterVolumeInfo 是一条「章节 sourceId → 卷信息」的映射，用于分卷元数据回填。
type ChapterVolumeInfo struct {
	SourceSeq      int    `json:"sourceSeq,omitempty"` // 登录后完整目录中的位置，含无分卷章节
	SourceID       string `json:"sourceId"`
	ChapterNo      int    `json:"chapterNo,omitempty"`
	VolumeSourceID string `json:"volumeSourceId,omitempty"`
	VolumeNo       int    `json:"volumeNo,omitempty"`
	VolumeTitle    string `json:"volumeTitle,omitempty"`
}

// 跳过原因：用于 ChapterSkipped 回调与任务日志，前端按此展示「跳过 N 章（原因）」。
const (
	// SkipReasonQuotaAccount 当前会员号今日额度用尽，本章未读。
	SkipReasonQuotaAccount = "quota_account"
	// SkipReasonQuotaAll 会员池全部用尽，本章整批跳过（不再逐章试 reserve）。
	SkipReasonQuotaAll = "quota_all"
	// SkipReasonNoMemberAccount 任务没有可用会员号，会员章只能跳过。
	SkipReasonNoMemberAccount = "no_member_account"
	// SkipReasonExisting 该章早已入库（有正文），无需重抓。
	SkipReasonExisting = "existing"
	// SkipReasonCaptcha 该章因 478 待人工验证而跳过。
	SkipReasonCaptcha = "captcha"
	// SkipReasonGuestLocked 游客模式下该章需要登录。
	SkipReasonGuestLocked = "guest_locked"
	// SkipReasonEmptyContent 拿到了响应但正文为空/占位，不算入库。
	SkipReasonEmptyContent = "empty_content"
)

func New() *Adapter {
	return &Adapter{}
}

func (a *Adapter) Metadata() model.Metadata {
	return model.Metadata{
		Code:           SiteCode,
		AllowedDomains: []string{"uaa.com", "www.uaa.com"},
		NormalSelectors: []string{
			".reader-body",
			".reader-body p",
			"h1.nd-t1",
			"h1.reader-chap",
			"#ndcBody a.ndc-row",
			".nd-synopsis",
			".cn-lcard",
			".chapter_box .article",
			".chapter_box",
			"a[href*='/novel/chapter?id=']",
		},
	}
}

func (a *Adapter) BuildListURLs(request map[string]any) ([]string, error) {
	scope := mapValue(request, "scope")
	startURL := stringValue(scope, "startUrl")
	if startURL == "" {
		startURL = BaseURL
	}
	if a.isDetailTask(request) || a.IsDetailURL(startURL) {
		return []string{absoluteURL(BaseURL, startURL)}, nil
	}

	base, err := a.listBaseURL(request)
	if err != nil {
		return nil, err
	}
	pageCount := 1
	if !a.FetchAllListPages(request) {
		pageCount = max(1, a.RequestedMaxPages(request))
	}
	return listPageURLs(base, 1, pageCount), nil
}

// EnumerateListURLs 读取第一页的分页信息，返回“全部”模式下的所有列表页。
func (a *Adapter) EnumerateListURLs(ctx context.Context, page playwright.Page, request map[string]any) ([]string, error) {
	base, err := a.listBaseURL(request)
	if err != nil {
		return nil, err
	}
	if client, apiErr := newUAAClient(ctx, request); apiErr != nil {
		// API 模式已启用：登录/接口不可用属于致命错误，回退浏览器只会撞 Cloudflare 验证。
		return nil, apiErr
	} else if client != nil {
		result, err := client.searchNovels(ctx, uaaAPIListQuery(base, 1))
		if err != nil {
			return nil, fmt.Errorf("UAA App 列表接口失败: %w", err)
		}
		totalPages := result.TotalPage
		if totalPages < 1 {
			totalPages = 1
		}
		if totalPages > maxUAAAllListPages {
			totalPages = maxUAAAllListPages
		}
		return listPageURLs(base, 1, totalPages), nil
	}
	session, err := newHTTPSession(ctx, page, request)
	if err != nil {
		return nil, err
	}
	defer session.close()
	body, err := session.get(ctx, listPageURL(base, 1), jsonAccept, maxJSONResponseBytes)
	if err != nil {
		return nil, err
	}
	totalPages, err := a.ParseListTotalPage(body)
	if err != nil {
		return nil, err
	}
	if totalPages < 1 {
		totalPages = 1
	}
	if totalPages > maxUAAAllListPages {
		totalPages = maxUAAAllListPages
	}
	return listPageURLs(base, 1, totalPages), nil
}

func (a *Adapter) listBaseURL(request map[string]any) (*url.URL, error) {
	scope := mapValue(request, "scope")
	filters := mapValue(scope, "filters")
	startURL := stringValue(scope, "startUrl")
	if startURL == "" {
		startURL = BaseURL
	}
	parsed, err := url.Parse(absoluteURL(BaseURL, startURL))
	if err != nil {
		return nil, err
	}
	query := parseOrderedQuery(parsed.RawQuery)
	if parsed.Path != "/novel/load" {
		for _, key := range []string{"keyword", "searchType", "author", "category", "finished", "space", "source", "tag", "sort"} {
			value := stringValue(filters, key)
			if value != "" {
				query.Set(key, value)
			}
		}
		if orderType := query.Get("orderType"); orderType == "" {
			if sortValue := query.Get("sort"); sortValue != "" {
				query.Set("orderType", sortValue)
				query.Del("sort")
			}
		}
		parsed.Path = "/novel/load"
	}
	if query.Get("size") == "" {
		query.Set("size", "20")
	}
	if query.Get("orderType") == "" {
		query.Set("orderType", "1")
	}
	parsed.RawQuery = query.Encode()
	return parsed, nil
}

func listPageURLs(base *url.URL, first, last int) []string {
	urls := make([]string, 0, max(0, last-first+1))
	for pageNo := first; pageNo <= last; pageNo++ {
		urls = append(urls, listPageURL(base, pageNo))
	}
	return urls
}

func listPageURL(base *url.URL, pageNo int) string {
	cloned := *base
	query := parseOrderedQuery(base.RawQuery)
	query.Set("page", strconv.Itoa(pageNo))
	cloned.RawQuery = query.Encode()
	return cloned.String()
}

func (a *Adapter) ParseListTotalPage(body []byte) (int, error) {
	decoder := json.NewDecoder(bytes.NewReader(body))
	var payload struct {
		Result string `json:"result"`
		Msg    string `json:"msg"`
		Model  struct {
			TotalPage int `json:"totalPage"`
		} `json:"model"`
	}
	if err := decoder.Decode(&payload); err != nil {
		return 0, err
	}
	if payload.Result != "" && !strings.EqualFold(payload.Result, "success") {
		return 0, fmt.Errorf("UAA 列表接口返回失败: %s", payload.Msg)
	}
	return payload.Model.TotalPage, nil
}

func (a *Adapter) DiscoverDetails(ctx context.Context, page playwright.Page, currentURL string, request map[string]any) ([]model.DetailRef, error) {
	select {
	case <-ctx.Done():
		return nil, ctx.Err()
	default:
	}
	target := absoluteURL(BaseURL, currentURL)
	if client, apiErr := newUAAClient(ctx, request); apiErr != nil {
		return nil, apiErr
	} else if client != nil {
		// API 模式不启动浏览器：列表 URL 走列表接口，详情/章节 URL 直接返回单条 ref，
		// 否则会落到下面的 HTML session 分支并报「读取 UAA cookie 需要浏览器页面」
		// （追更整本重抓 task 35 就是这样失败的）。
		if a.IsListLoadURL(target) {
			return a.discoverListFromAPI(ctx, client, target)
		}
		if a.IsDetailURL(target) || a.IsChapterURL(target) {
			novelID, chapterID := uaaAPITarget(target, "")
			sourceID := firstNonEmpty(chapterID, novelID)
			if sourceID == "" {
				sourceID = a.ExtractID(target)
			}
			if sourceID == "" {
				sourceID = target
			}
			return []model.DetailRef{{SiteCode: SiteCode, SourceID: sourceID, SourceURL: target}}, nil
		}
	}
	session, err := newHTTPSession(ctx, page, request)
	if err != nil {
		return nil, err
	}
	defer session.close()
	if a.IsListLoadURL(target) {
		body, err := session.get(ctx, target, jsonAccept, maxJSONResponseBytes)
		if err != nil {
			return nil, err
		}
		return a.ParseListJSON(body, timeutil.NowShanghai())
	}
	body, err := session.get(ctx, target, htmlAccept, maxHTMLResponseBytes)
	if err != nil {
		return nil, err
	}
	html := string(body)
	if a.IsDetailURL(target) {
		if a.isRecrawlChapterTask(request) && a.IsChapterURL(target) {
			sourceID := a.ExtractID(target)
			if sourceID == "" {
				sourceID = target
			}
			return []model.DetailRef{{SiteCode: SiteCode, SourceID: sourceID, SourceURL: target}}, nil
		}
		ref, ok, err := a.DetailRefFromHTML(html, target)
		if err != nil || !ok {
			return nil, err
		}
		return []model.DetailRef{ref}, nil
	}
	return a.ExtractDetailRefs(html, target, timeutil.NowShanghai())
}

func (a *Adapter) discoverListFromAPI(ctx context.Context, client *uaaAPIClient, target string) ([]model.DetailRef, error) {
	parsed, err := url.Parse(target)
	if err != nil {
		return nil, err
	}
	result, err := client.searchNovels(ctx, uaaAPIListQuery(parsed, 0))
	if err != nil {
		return nil, fmt.Errorf("UAA App 列表接口失败: %w", err)
	}
	return a.parseListItems(result.Data, timeutil.NowShanghai()), nil
}

// uaaAPIListQuery 把网页列表参数转换成 App 搜索接口参数。App 端 orderType=2
// 才是按更新时间倒序；网页的 orderType 枚举与 App 不一致，不能直接透传。
func uaaAPIListQuery(base *url.URL, pageNo int) url.Values {
	source := base.Query()
	query := url.Values{}
	query.Set("keyword", strings.TrimSpace(source.Get("keyword")))
	if pageNo <= 0 {
		pageNo = 1
		if value, err := strconv.Atoi(strings.TrimSpace(source.Get("page"))); err == nil && value > 0 {
			pageNo = value
		}
	}
	query.Set("page", strconv.Itoa(pageNo))
	size := strings.TrimSpace(source.Get("size"))
	if size == "" {
		size = "20"
	}
	query.Set("size", size)
	query.Set("orderType", strconv.Itoa(uaaAPIListOrderLatestUpdate))
	category := strings.TrimSpace(source.Get("category"))
	if category == "" {
		category = strings.TrimSpace(source.Get("tag"))
	}
	// 网页列表的 category 可能是数字 ID，App 搜索只认分类名；数字 ID 会导致空结果。
	if category != "" {
		if _, err := strconv.Atoi(category); err != nil {
			query.Set("category", category)
		} else {
			log.Printf("uaa api list ignores numeric category filter %q", category)
		}
	}
	return query
}

// ParseListJSON 解析 /novel/load 列表接口返回的 model.data。
func (a *Adapter) ParseListJSON(body []byte, fetchedAt time.Time) ([]model.DetailRef, error) {
	decoder := json.NewDecoder(bytes.NewReader(body))
	decoder.UseNumber()
	var payload struct {
		Result string `json:"result"`
		Msg    string `json:"msg"`
		Model  struct {
			Data []map[string]any `json:"data"`
		} `json:"model"`
	}
	if err := decoder.Decode(&payload); err != nil {
		return nil, err
	}
	if payload.Result != "" && !strings.EqualFold(payload.Result, "success") {
		return nil, fmt.Errorf("UAA 列表接口返回失败: %s", payload.Msg)
	}
	return a.parseListItems(payload.Model.Data, fetchedAt), nil
}

func (a *Adapter) parseListItems(items []map[string]any, fetchedAt time.Time) []model.DetailRef {
	refs := make([]model.DetailRef, 0, len(items))
	seen := map[string]int{}
	for _, item := range items {
		sourceID := itemString(item, "id")
		if sourceID == "" {
			continue
		}
		updatedText := firstNonEmpty(itemString(item, "updateTimeFormat"), itemString(item, "onlineTimeFormat"))
		updatedAt := timeutil.ParseUAARelativeDatetime(updatedText, fetchedAt)
		ref := model.DetailRef{
			SiteCode:                 SiteCode,
			SourceID:                 sourceID,
			SourceURL:                a.CanonicalURL(sourceID),
			Title:                    htmltext.CleanText(itemString(item, "title")),
			Author:                   htmltext.CleanText(itemString(item, "authors")),
			Category:                 firstCategory(itemString(item, "categories")),
			Status:                   itemStatus(itemString(item, "finished")),
			Tags:                     splitList(itemString(item, "tags")),
			Intro:                    htmltext.CleanText(itemString(item, "brief")),
			SourceUpdatedAt:          updatedAt,
			SourceUpdatedText:        updatedText,
			SourceLatestChapterTitle: htmltext.CleanText(itemString(item, "latestUpdate")),
		}
		if updatedAt != "" {
			ref.SourceUpdatedKind = "relative_latest_chapter"
		}
		if index, ok := seen[sourceID]; ok {
			refs[index] = ref
			continue
		}
		seen[sourceID] = len(refs)
		refs = append(refs, ref)
	}
	return refs
}

func itemString(item map[string]any, key string) string {
	switch value := item[key].(type) {
	case string:
		return strings.TrimSpace(value)
	case json.Number:
		return value.String()
	case float64:
		return strconv.FormatFloat(value, 'f', -1, 64)
	case bool:
		return strconv.FormatBool(value)
	case nil:
		return ""
	default:
		return strings.TrimSpace(fmt.Sprint(value))
	}
}

func firstCategory(value string) string {
	values := splitList(value)
	if len(values) == 0 {
		return ""
	}
	return values[0]
}

func splitList(value string) []string {
	values := make([]string, 0)
	for _, part := range strings.FieldsFunc(value, func(r rune) bool {
		return r == ',' || r == '，' || r == '|'
	}) {
		if text := htmltext.CleanText(part); text != "" {
			values = append(values, text)
		}
	}
	return values
}

func itemStatus(finished string) string {
	switch strings.TrimSpace(finished) {
	case "1":
		return "已完结"
	case "0":
		return "连载中"
	default:
		return ""
	}
}

func (a *Adapter) ParseDetail(ctx context.Context, page playwright.Page, ref model.DetailRef, request map[string]any) ([]model.Article, error) {
	if client, err := newUAAClient(ctx, request); err != nil {
		// API 模式已启用：登录失败（如账号被禁用）直接停任务，不回到浏览器解析。
		return nil, err
	} else if client != nil {
		// API 模式同样要全量落库封面与正文图片：这里补上 HTML 分支才注入的下载回调。
		options := parseOptionsFromRequest(request)
		options.DownloadCover = func(coverURL string) (CoverData, error) {
			return DownloadImage(ctx, client.httpClient, coverURL, nil)
		}
		articles, apiErr := a.ParseDetailAPI(ctx, ref, client, request, options)
		if apiErr != nil {
			return nil, apiErr
		}
		return articles, nil
	}
	session, err := newHTTPSession(ctx, page, request)
	if err != nil {
		return nil, err
	}
	defer session.close()
	body, err := session.get(ctx, ref.SourceURL, htmlAccept, maxHTMLResponseBytes)
	if err != nil {
		return nil, err
	}
	options := parseOptionsFromRequest(request)
	options.DownloadCover = func(coverURL string) (CoverData, error) {
		return session.downloadCover(ctx, coverURL)
	}
	options.ParseChapter = func(chapterRef ChapterRef, chapterNo int, novelTitle, author string) (model.Chapter, error) {
		select {
		case <-ctx.Done():
			return model.Chapter{}, ctx.Err()
		default:
		}
		if err := checkCancelled(ctx, request); err != nil {
			return model.Chapter{}, err
		}
		var chapterBody []byte
		err := readWithAccount(ctx, request, func(readCtx context.Context) error {
			if err := checkCancelled(readCtx, request); err != nil {
				return err
			}
			var readErr error
			chapterBody, readErr = session.get(readCtx, chapterRef.URL, htmlAccept, maxHTMLResponseBytes)
			return readErr
		})
		if err != nil {
			return model.Chapter{}, err
		}
		chapter, err := a.ParseChapterHTML(chapterRef, string(chapterBody), chapterNo, novelTitle, author)
		if err != nil {
			return model.Chapter{}, err
		}
		if strings.TrimSpace(chapter.ContentText) == "" {
			return model.Chapter{}, fmt.Errorf("UAA 章节正文为空，可能登录失效或受 VIP/付费限制: %s", chapterRef.URL)
		}
		if len(chapter.Images) > 0 {
			urls := make([]string, len(chapter.Images))
			for i, image := range chapter.Images {
				urls[i] = image.SourceURL
			}
			_, _, chapter.Images = inlineChapterImages(urls, options.DownloadCover)
		}
		return chapter, nil
	}
	return a.ParseDetailHTML(ref, string(body), options)
}

func checkCancelled(ctx context.Context, request map[string]any) error {
	checker, ok := request["_cancel_check"].(func(context.Context) error)
	if !ok {
		return nil
	}
	return checker(ctx)
}

func waitBeforeChapterRead(ctx context.Context, request map[string]any) error {
	delay := durationValue(request["_uaa_content_read_delay"], DefaultChapterReadDelay)
	jitter := durationValue(request["_uaa_content_read_delay_jitter"], DefaultChapterReadDelayJitter)
	if jitter > 0 {
		delta := rand.Float64()*float64(jitter*2) - float64(jitter)
		delay += time.Duration(delta)
	}
	if delay <= 0 {
		return nil
	}
	timer := time.NewTimer(delay)
	defer timer.Stop()
	select {
	case <-ctx.Done():
		return ctx.Err()
	case <-timer.C:
		return nil
	}
}

func (a *Adapter) ExtractDetailRefs(rawHTML, currentURL string, fetchedAt time.Time) ([]model.DetailRef, error) {
	doc, err := goquery.NewDocumentFromReader(strings.NewReader(rawHTML))
	if err != nil {
		return nil, err
	}
	// 新版列表页（cine 主题）使用 a.cn-lcard 卡片，卡片本身就是详情链接。
	if refs := a.ExtractCnlcardRefs(doc, fetchedAt); len(refs) > 0 {
		return refs, nil
	}
	items := doc.Find("li.novel_li_2")
	if items.Length() == 0 {
		items = doc.Find(".novel_item_2")
	}
	if items.Length() == 0 {
		items = fallbackItems(doc)
	}

	seen := map[string]int{}
	refs := make([]model.DetailRef, 0)
	items.Each(func(_ int, item *goquery.Selection) {
		link := firstSelection(item, []string{
			".brief_box_2 .title a[href*='/novel/intro?id=']",
			".title a[href*='/novel/intro?id=']",
			".cover_box_2 a[href*='/novel/intro?id=']",
			"a[href*='/novel/intro?id=']",
		})
		if link.Length() == 0 {
			return
		}
		href, ok := link.Attr("href")
		if !ok || href == "" {
			return
		}
		sourceID := a.ExtractID(absoluteURL(BaseURL, href))
		if sourceID == "" {
			return
		}
		title := htmltext.CleanText(link.Text())
		if title == "" {
			title = attrValue(link, "title")
		}
		tags := make([]string, 0)
		item.Find(".brief_box_2 .info_box a[href*='tag='], a[href*='tag=']").Each(func(_ int, tag *goquery.Selection) {
			if value := htmltext.CleanText(tag.Text()); value != "" {
				tags = append(tags, value)
			}
		})
		updatedText := a.ExtractUpdateText(item)
		updatedAt := timeutil.ParseUAARelativeDatetime(updatedText, fetchedAt)
		latestChapterTitle := htmltext.FirstText(item, []string{".update_state_box .update_desc"})
		ref := model.DetailRef{
			SiteCode:                 SiteCode,
			SourceID:                 sourceID,
			SourceURL:                a.CanonicalURL(sourceID),
			Title:                    title,
			Author:                   htmltext.CleanText(firstSelection(item, []string{".brief_box_2 .info_box a[href*='author=']", "a[href*='author=']"}).Text()),
			Category:                 htmltext.CleanText(firstSelection(item, []string{".brief_box_2 .info_box a[href*='category=']", "a[href*='category=']"}).Text()),
			Status:                   htmltext.FirstText(item, []string{".cover_box_2 .state", ".state"}),
			Tags:                     tags,
			SourceUpdatedAt:          updatedAt,
			SourceUpdatedText:        updatedText,
			SourceLatestChapterTitle: latestChapterTitle,
		}
		if updatedAt != "" {
			ref.SourceUpdatedKind = "relative_latest_chapter"
		}
		if index, ok := seen[sourceID]; ok {
			refs[index] = ref
			return
		}
		seen[sourceID] = len(refs)
		refs = append(refs, ref)
	})
	return refs, nil
}

// ExtractCnlcardRefs 解析新版 cine 列表卡片（a.cn-lcard）。
func (a *Adapter) ExtractCnlcardRefs(doc *goquery.Document, fetchedAt time.Time) []model.DetailRef {
	cards := doc.Find("a.cn-lcard")
	if cards.Length() == 0 {
		cards = doc.Find(".cn-lcard")
	}
	refs := make([]model.DetailRef, 0, cards.Length())
	seen := map[string]int{}
	cards.Each(func(_ int, card *goquery.Selection) {
		link := card
		if !card.Is("a") {
			link = card.Find("a[href*='/novel/intro?id=']").First()
		}
		href := attrValue(link, "href")
		if href == "" {
			return
		}
		sourceID := a.ExtractID(absoluteURL(BaseURL, href))
		if sourceID == "" {
			return
		}
		title := firstNonEmpty(
			htmltext.FirstText(card, []string{".cn-lcard__t"}),
			attrValue(card, "data-title"),
			attrValue(link, "title"),
		)
		author := htmltext.CleanText(htmltext.FirstText(card, []string{".cn-lcard__byname"}))
		author = strings.TrimSpace(strings.TrimSuffix(strings.TrimSpace(author), "著"))
		updatedText := relativeUpdateText(htmltext.FirstText(card, []string{".cn-lcard__ft"}))
		updatedAt := timeutil.ParseUAARelativeDatetime(updatedText, fetchedAt)
		ref := model.DetailRef{
			SiteCode:                 SiteCode,
			SourceID:                 sourceID,
			SourceURL:                a.CanonicalURL(sourceID),
			Title:                    title,
			Author:                   htmltext.CleanText(author),
			Category:                 htmltext.FirstText(card, []string{".cn-lcard__catlink"}),
			Status:                   htmltext.FirstText(card, []string{".cn-st", ".cn-poster__tag"}),
			Tags:                     cardTags(card),
			Intro:                    htmltext.FirstText(card, []string{".cn-lcard__d"}),
			SourceUpdatedAt:          updatedAt,
			SourceUpdatedText:        updatedText,
			SourceLatestChapterTitle: htmltext.FirstText(card, []string{".cn-lcard__ch"}),
		}
		if updatedAt != "" {
			ref.SourceUpdatedKind = "relative_latest_chapter"
		}
		if index, ok := seen[sourceID]; ok {
			refs[index] = ref
			return
		}
		seen[sourceID] = len(refs)
		refs = append(refs, ref)
	})
	return refs
}

func cardTags(card *goquery.Selection) []string {
	tags := make([]string, 0)
	card.Find(".cn-lcard__tags span").Each(func(_ int, tag *goquery.Selection) {
		if value := htmltext.CleanText(tag.Text()); value != "" {
			tags = append(tags, value)
		}
	})
	if len(tags) == 0 {
		for _, value := range strings.Split(attrValue(card, "data-tags"), "|") {
			if value = htmltext.CleanText(value); value != "" {
				tags = append(tags, value)
			}
		}
	}
	return tags
}

func relativeUpdateText(value string) string {
	value = htmltext.CleanText(value)
	value = strings.Trim(value, "（）() ")
	value = strings.TrimPrefix(value, "（")
	value = strings.TrimSuffix(value, "）")
	return strings.TrimSpace(value)
}

func (a *Adapter) ParseDetailHTML(ref model.DetailRef, rawHTML string, options ParseDetailOptions) ([]model.Article, error) {
	doc, err := goquery.NewDocumentFromReader(strings.NewReader(rawHTML))
	if err != nil {
		return nil, err
	}
	root := doc.Selection
	novelTitle := firstNonEmpty(
		htmltext.FirstText(root, []string{"h1.nd-t1", ".nd-t1", ".brief_box .title", ".brief_box_2 .title", ".novel_title", "h1"}),
		ref.Title,
	)
	if err := a.RejectVerificationHTML(root, novelTitle, rawHTML, ref.SourceURL); err != nil {
		return nil, err
	}
	author := firstNonEmpty(htmltext.FirstText(root, []string{".nd-author__lk", "a[href*='author=']", ".author"}), ref.Author)
	category := firstNonEmpty(htmltext.FirstText(root, []string{".nd-meta__lk[href*='category=']", ".nd-pill--cat", "a[href*='category=']", ".category"}), ref.Category)
	intro := firstNonEmpty(htmltext.FirstText(root, []string{".nd-synopsis", ".brief_box", ".txt.ellipsis", ".intro", ".description"}), ref.Intro)
	tags := selectedTagTexts(root, ".nd-tagline a[href*='tag=']")
	if len(tags) == 0 {
		tags = selectedTagTexts(root, ".nd-pill[href*='tag=']")
	}
	if len(tags) == 0 {
		tags = selectedTagTexts(root, "a[href*='tag=']")
	}
	if len(tags) == 0 {
		tags = ref.Tags
	}
	status := firstNonEmpty(htmltext.FirstText(root, []string{".nd-tag--done", ".nd-tag", ".cn-st"}), ref.Status)
	if status != "" {
		ref.Status = status
	}
	coverURL := htmltext.Attr(root, []string{".nd-cover img", ".cover_box img", ".cover img", ".novel_cover img", ".brief_box img"}, "src")
	if coverURL != "" {
		coverURL = absoluteURL(BaseURL, coverURL)
	}
	var coverData CoverData
	if coverURL != "" && options.DownloadCover != nil {
		coverData, _ = options.DownloadCover(coverURL)
	}

	chapterRefs, err := a.ExtractChapterRefs(rawHTML, ref.SourceURL)
	if err != nil {
		return nil, err
	}
	saveIncrementally := options.SaveChapter != nil
	var summary ArticleSummary
	if saveIncrementally && options.ArticleSummary != nil {
		summary, _ = options.ArticleSummary(SiteCode, ref.SourceID)
	}
	existingIDs := existingChapterSourceIDs(summary)
	if saveIncrementally && options.ReadyChapters != nil {
		existingIDs = options.ReadyChapters(ref.SourceID, novelTitle, author)
	}
	existingWordCount := summary.WordCount
	existingContentHash := summary.ContentHash

	if options.ChapterProgress != nil && len(chapterRefs) > 0 {
		options.ChapterProgress(ref, novelTitle, len(chapterRefs), 0, 0, "")
	}

	chapters := make([]model.Chapter, 0)
	chapterHashes := make([]string, 0)
	totalWordCount := 0
	for i, chapterRef := range chapterRefs {
		chapterSourceID := firstNonEmpty(chapterRef.ID, strconv.Itoa(i+1))
		if saveIncrementally && existingIDs[chapterSourceID] {
			if options.ChapterProgress != nil {
				options.ChapterProgress(ref, novelTitle, len(chapterRefs), i+1, i+1, chapterRef.Title)
			}
			continue
		}
		if options.ParseChapter == nil {
			return nil, fmt.Errorf("parse chapter callback is required for UAA chapter detail: %s", chapterRef.URL)
		}
		chapter, err := options.ParseChapter(chapterRef, i+1, novelTitle, author)
		if err != nil {
			return nil, err
		}
		if chapter.ContentText == "" {
			if options.ChapterProgress != nil {
				options.ChapterProgress(ref, novelTitle, len(chapterRefs), i+1, i+1, chapterRef.Title)
			}
			continue
		}
		if chapter.SourceID == "" {
			chapter.SourceID = chapterSourceID
		}
		// HTML 目录暂不解析卷标题行（页面结构随版本变化，没有稳定样本）：
		// 有卷信息时由 chapterRef 带下来，否则保持空，后端按「未知卷」展示。
		if chapter.VolumeSourceID == "" {
			chapter.VolumeSourceID = chapterRef.VolumeSourceID
			chapter.VolumeNo = chapterRef.VolumeNo
			chapter.VolumeTitle = chapterRef.VolumeTitle
		}
		if chapter.SourceURL == "" {
			chapter.SourceURL = chapterRef.URL
		}
		if chapter.ContentMarkdown == "" {
			chapter.ContentMarkdown = chapter.ContentText
		}
		if chapter.ContentHash == "" {
			chapter.ContentHash = htmltext.ContentHash(chapter.Title, author, chapter.ContentText)
		}
		chapters = append(chapters, chapter)
		totalWordCount += htmltext.WordCount(chapter.ContentText)
		chapterHashes = append(chapterHashes, chapter.ContentHash)

		if saveIncrementally {
			parent := a.BuildParentArticle(ref, novelTitle, author, category, intro, coverURL, coverData, tags, len(chapterRefs), true)
			parent.WordCount = existingWordCount + totalWordCount
			parent.ContentHash = a.IncrementalContentHash(novelTitle, author, existingContentHash, chapterHashes)
			if err := options.SaveChapter(parent, chapter); err != nil {
				return nil, err
			}
		}
		if options.ChapterProgress != nil {
			options.ChapterProgress(ref, novelTitle, len(chapterRefs), i+1, i+1, chapter.Title)
		}
	}

	if len(chapterRefs) > 0 {
		if len(chapters) == 0 {
			if saveIncrementally && coverData.Base64 != "" && !summary.HasCoverBase64 {
				parent := a.BuildParentArticle(ref, novelTitle, author, category, intro, coverURL, coverData, tags, len(chapterRefs), true)
				parent.WordCount = existingWordCount
				parent.ContentHash = firstNonEmpty(existingContentHash, htmltext.ContentHash(novelTitle, author, ""))
				return []model.Article{parent}, nil
			}
			return []model.Article{}, nil
		}
		parent := a.BuildParentArticle(ref, novelTitle, author, category, intro, coverURL, coverData, tags, len(chapterRefs), saveIncrementally)
		parent.WordCount = existingWordCount + totalWordCount
		parent.ContentHash = a.IncrementalContentHash(novelTitle, author, existingContentHash, chapterHashes)
		if !saveIncrementally {
			parent.Chapters = chapters
		}
		return []model.Article{parent}, nil
	}

	contentNode := firstSelection(root, []string{".chapter_box .article", ".chapter_content", ".novel_content", "#content", "article"})
	rawContent := outerHTML(contentNode)
	contentText, contentHTML, contentMarkdown := htmltext.CleanHTML(rawContent)
	contentHTML = inlineHTMLImages(contentHTML, options.DownloadCover)
	contentMarkdown = inlineHTMLImages(contentMarkdown, options.DownloadCover)
	article := model.Article{
		SiteCode:        SiteCode,
		SourceID:        ref.SourceID,
		SourceURL:       ref.SourceURL,
		Title:           novelTitle,
		Author:          author,
		Category:        category,
		Intro:           intro,
		CoverURL:        coverURL,
		CoverBase64:     coverData.Base64,
		CoverMimeType:   coverData.MimeType,
		CoverSizeBytes:  coverData.SizeBytes,
		CoverHash:       coverData.Hash,
		Status:          ref.Status,
		WordCount:       htmltext.WordCount(contentText),
		ContentText:     contentText,
		ContentHTML:     contentHTML,
		ContentMarkdown: contentMarkdown,
		ContentHash:     htmltext.ContentHash(novelTitle, author, contentText),
		SourceUpdatedAt: timeutil.ToNaiveLocalISO(ref.SourceUpdatedAt),
		Tags:            tags,
		Metadata: a.WithSourceUpdateMetadata(ref, map[string]any{
			"parser":        "UaaNovelAdapter",
			"commentsSaved": false,
			"novelSourceId": ref.SourceID,
			"novelTitle":    novelTitle,
		}),
	}
	if options.ChapterProgress != nil {
		options.ChapterProgress(ref, novelTitle, 1, 1, 1, novelTitle)
	}
	return []model.Article{article}, nil
}

func (a *Adapter) ParseChapterHTML(chapterRef ChapterRef, rawHTML string, chapterNo int, articleTitle, author string) (model.Chapter, error) {
	doc, err := goquery.NewDocumentFromReader(strings.NewReader(rawHTML))
	if err != nil {
		return model.Chapter{}, err
	}
	root := doc.Selection
	chapterTitle := firstNonEmpty(
		htmltext.FirstText(root, []string{".chapter_box h1", "h1.reader-chap", ".reader-chap", ".chapter_box .title", ".chapter_title", "h1"}),
		chapterRef.Title,
		fmt.Sprintf("第 %d 章", chapterNo),
	)
	if err := a.RejectVerificationHTML(root, chapterTitle, rawHTML, chapterRef.URL); err != nil {
		return model.Chapter{}, err
	}
	var images []model.ChapterImage
	body := firstSelection(root, []string{".reader-body", ".chapter_box .article", ".chapter_content", ".novel_content", "#content", "article"})
	body.Find("img").Each(func(_ int, img *goquery.Selection) {
		src := firstNonEmpty(img.AttrOr("data-src", ""), img.AttrOr("src", ""))
		if !isLikelyImageURL(src) {
			return
		}
		images = append(images, model.ChapterImage{Order: len(images) + 1, SourceURL: src})
		if img.ParentsFiltered("p").Length() > 0 {
			img.ReplaceWithHtml("\n[插图]\n")
		} else {
			img.ReplaceWithHtml("<p>[插图]</p>")
		}
	})
	contentText, contentHTML, contentMarkdown := extractReaderBody(root)
	if contentText == "" {
		// 兼容旧版桌面详情页：.chapter_box .article 等容器。
		contentNode := firstSelection(root, []string{".chapter_box .article", ".chapter_content", ".novel_content", "#content", "article"})
		contentText, contentHTML, contentMarkdown = htmltext.CleanHTML(outerHTML(contentNode))
	}
	chapterID := firstNonEmpty(a.ExtractID(chapterRef.URL), chapterRef.ID, strconv.Itoa(chapterNo))
	return model.Chapter{
		SourceID:        chapterID,
		Images:          images,
		ChapterNo:       chapterNo,
		Title:           chapterTitle,
		ContentText:     contentText,
		ContentHTML:     contentHTML,
		ContentMarkdown: firstNonEmpty(contentMarkdown, contentText),
		ContentHash:     htmltext.ContentHash(firstNonEmpty(chapterTitle, articleTitle), author, contentText),
		SourceURL:       chapterRef.URL,
	}, nil
}

// extractReaderBody 按 uaa-crawler main.go 的正文解析方式读取 .reader-body：
// 优先逐段取 <p>，过滤登录/VIP/广告提示行；没有 <p> 时退化为按行切分正文文本。
func extractReaderBody(root *goquery.Selection) (contentText, contentHTML, contentMarkdown string) {
	body := root.Find(".reader-body").First()
	if body.Length() == 0 {
		return "", "", ""
	}
	lines := make([]string, 0)
	paragraphs := make([]string, 0)
	body.Find("p").Each(func(_ int, paragraph *goquery.Selection) {
		text := htmltext.CleanText(paragraph.Text())
		if text == "" || badContentLine(text) {
			return
		}
		lines = append(lines, text)
		if fragment, err := goquery.OuterHtml(paragraph); err == nil {
			paragraphs = append(paragraphs, fragment)
		}
	})
	if len(lines) == 0 {
		for _, line := range strings.Split(body.Text(), "\n") {
			text := htmltext.CleanText(line)
			if text == "" || badContentLine(text) {
				continue
			}
			lines = append(lines, text)
			paragraphs = append(paragraphs, "<p>"+html.EscapeString(text)+"</p>")
		}
	}
	contentText = strings.Join(lines, "\n")
	if len(paragraphs) > 0 {
		contentHTML = strings.Join(paragraphs, "\n")
	}
	if contentHTML == "" && contentText != "" {
		contentHTML = "<p>" + html.EscapeString(contentText) + "</p>"
	}
	return contentText, contentHTML, contentText
}

func badContentLine(value string) bool {
	markers := []string{
		"以下正文内容已隐藏",
		"立即登录",
		"开通VIP",
		"解锁全站",
		"最新热门",
		"永久域名",
		"UAA热门",
		"最佳浏览",
		"VPN",
		"电报",
		"t.me",
		"18禁",
		"付费章节",
	}
	for _, marker := range markers {
		if strings.Contains(value, marker) {
			return true
		}
	}
	return false
}

func (a *Adapter) DetailRefFromHTML(rawHTML, currentURL string) (model.DetailRef, bool, error) {
	doc, err := goquery.NewDocumentFromReader(strings.NewReader(rawHTML))
	if err != nil {
		return model.DetailRef{}, false, err
	}
	sourceID := a.ExtractNovelID(currentURL)
	if sourceID == "" {
		if href := attrValue(doc.Find("a[href*='/novel/intro?id=']").First(), "href"); href != "" {
			sourceID = a.ExtractNovelID(absoluteURL(BaseURL, href))
		}
	}
	if sourceID == "" {
		return model.DetailRef{}, false, nil
	}
	root := doc.Selection
	tags := selectedTagTexts(root, ".nd-tagline a[href*='tag=']")
	if len(tags) == 0 {
		tags = selectedTagTexts(root, ".nd-pill[href*='tag=']")
	}
	if len(tags) == 0 {
		tags = selectedTagTexts(root, "a[href*='tag=']")
	}
	ref := model.DetailRef{
		SiteCode:  SiteCode,
		SourceID:  sourceID,
		SourceURL: a.CanonicalURL(sourceID),
		Title:     htmltext.FirstText(root, []string{"h1.nd-t1", ".nd-t1", ".brief_box .title", ".brief_box_2 .title", ".novel_title", "h1"}),
		Author:    htmltext.FirstText(root, []string{".nd-author__lk", "a[href*='author=']", ".author"}),
		Category:  htmltext.FirstText(root, []string{".nd-meta__lk[href*='category=']", ".nd-pill--cat", "a[href*='category=']", ".category"}),
		Intro:     htmltext.FirstText(root, []string{".nd-synopsis", ".brief_box", ".txt.ellipsis", ".intro", ".description"}),
		Status:    htmltext.FirstText(root, []string{".nd-tag--done", ".nd-tag", ".cn-st"}),
		Tags:      tags,
	}
	if ref.Title == "" {
		ref.Title = htmltext.CleanText(firstSelection(root, []string{"a.current[href='#']", ".current"}).Text())
	}
	return ref, true, nil
}

func (a *Adapter) ExtractChapterRefs(rawHTML, pageURL string) ([]ChapterRef, error) {
	doc, err := goquery.NewDocumentFromReader(strings.NewReader(rawHTML))
	if err != nil {
		return nil, err
	}
	refs := make([]ChapterRef, 0)
	seen := map[string]int{}
	add := func(link *goquery.Selection) {
		href := attrValue(link, "href")
		if href == "" {
			return
		}
		chapterURL := absoluteURL(pageURL, href)
		chapterID := a.ExtractID(chapterURL)
		if chapterID == "" {
			return
		}
		// 新版目录 a.ndc-row 的文本包含字数/肉量等元信息，优先使用 title 属性；
		// 没有 title 时只取第一行，避免把 "9448字·33%肉·游客" 写进章节标题。
		title := htmltext.CleanText(attrValue(link, "title"))
		if title == "" {
			title = firstLineText(link.Text())
		}
		if index, ok := seen[chapterID]; ok {
			if a.PreferChapterTitle(refs[index].Title, title) {
				refs[index].Title = title
			}
			return
		}
		seen[chapterID] = len(refs)
		refs = append(refs, ChapterRef{ID: chapterID, URL: chapterURL, Title: title})
	}
	// 目录优先，保证章节顺序与页面目录一致。
	doc.Find("#ndcBody a.ndc-row").Each(func(_ int, link *goquery.Selection) {
		add(link)
	})
	doc.Find("a[href*='/novel/chapter?id=']").Each(func(_ int, link *goquery.Selection) {
		add(link)
	})
	return refs, nil
}

func firstLineText(value string) string {
	value = htmltext.CleanText(value)
	if index := strings.IndexByte(value, '\n'); index >= 0 {
		value = value[:index]
	}
	return htmltext.CleanText(value)
}

func (a *Adapter) PreferChapterTitle(current, candidate string) bool {
	if candidate == "" {
		return false
	}
	if current == "" {
		return true
	}
	if current == "开始阅读" && candidate != "开始阅读" {
		return true
	}
	return strings.HasPrefix(candidate, "第") && !strings.HasPrefix(current, "第")
}

func (a *Adapter) NextListPageURL(rawHTML, currentURL string) (string, error) {
	doc, err := goquery.NewDocumentFromReader(strings.NewReader(rawHTML))
	if err != nil {
		return "", err
	}
	normalizedCurrent := a.NormalizeListURL(currentURL)
	currentPage := a.ExtractListPageNo(normalizedCurrent)
	if currentPage == 0 {
		currentPage = 1
	}
	var next string
	doc.Find("div.arrow_box a[title='下一页'][href*='/novel/list'], a[title='下一页'][href*='/novel/list']").EachWithBreak(func(_ int, link *goquery.Selection) bool {
		href := attrValue(link, "href")
		if href == "" {
			return true
		}
		candidate := a.NormalizeListURL(absoluteURL(normalizedCurrent, href))
		if candidate != normalizedCurrent {
			next = candidate
			return false
		}
		return true
	})
	if next != "" {
		return next, nil
	}
	later := 0
	doc.Find("a[href*='/novel/list'][href*='page=']").Each(func(_ int, link *goquery.Selection) {
		pageNo := a.ExtractListPageNo(attrValue(link, "href"))
		if pageNo > currentPage && (later == 0 || pageNo < later) {
			later = pageNo
		}
	})
	if later > 0 {
		return a.ListURLWithPage(normalizedCurrent, later), nil
	}
	return "", nil
}

func (a *Adapter) MaxListPageNo(rawHTML string) (int, error) {
	doc, err := goquery.NewDocumentFromReader(strings.NewReader(rawHTML))
	if err != nil {
		return 0, err
	}
	maxPage := 0
	doc.Find("a[href*='/novel/list'][href*='page=']").Each(func(_ int, link *goquery.Selection) {
		if pageNo := a.ExtractListPageNo(attrValue(link, "href")); pageNo > maxPage {
			maxPage = pageNo
		}
	})
	return maxPage, nil
}

func (a *Adapter) ExtractUpdateText(item *goquery.Selection) string {
	box := item.Find(".update_state_box").First()
	if box.Length() == 0 {
		return ""
	}
	value := htmltext.CleanText(box.Text())
	if value == "" {
		return ""
	}
	if match := updateParenRe.FindStringSubmatch(value); match != nil {
		return htmltext.CleanText(match[1])
	}
	value = regexp.MustCompile(`最新\s*[:：]?`).ReplaceAllString(value, "")
	if desc := htmltext.FirstText(item, []string{".update_state_box .update_desc"}); desc != "" {
		value = strings.ReplaceAll(value, desc, "")
	}
	return htmltext.CleanText(value)
}

func (a *Adapter) BuildParentArticle(ref model.DetailRef, novelTitle, author, category, intro, coverURL string, coverData CoverData, tags []string, chapterTotal int, chaptersSavedIncrementally bool) model.Article {
	metadata := a.WithSourceUpdateMetadata(ref, map[string]any{
		"parser":        "UaaNovelAdapter",
		"novelSourceId": ref.SourceID,
		"novelTitle":    novelTitle,
		"chapterTotal":  chapterTotal,
	})
	if chaptersSavedIncrementally {
		metadata["chaptersSavedIncrementally"] = true
	}
	return model.Article{
		SiteCode:        SiteCode,
		SourceID:        ref.SourceID,
		SourceURL:       ref.SourceURL,
		Title:           novelTitle,
		Author:          author,
		Category:        category,
		Intro:           intro,
		CoverURL:        coverURL,
		CoverBase64:     coverData.Base64,
		CoverMimeType:   coverData.MimeType,
		CoverSizeBytes:  coverData.SizeBytes,
		CoverHash:       coverData.Hash,
		Status:          ref.Status,
		SourceUpdatedAt: timeutil.ToNaiveLocalISO(ref.SourceUpdatedAt),
		Tags:            tags,
		Metadata:        metadata,
	}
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
	if ref.SourceLatestChapterTitle != "" {
		metadata["sourceLatestChapterTitle"] = ref.SourceLatestChapterTitle
	}
	return metadata
}

func (a *Adapter) IncrementalContentHash(novelTitle, author, existingContentHash string, newChapterHashes []string) string {
	parts := make([]string, 0, len(newChapterHashes)+1)
	if existingContentHash != "" {
		parts = append(parts, existingContentHash)
	}
	for _, hash := range newChapterHashes {
		if hash != "" {
			parts = append(parts, hash)
		}
	}
	return htmltext.ContentHash(novelTitle, author, strings.Join(parts, "\n"))
}

func (a *Adapter) ShouldRefreshExistingChapter(request map[string]any, ref model.DetailRef, chapterRef ChapterRef) bool {
	if a.isDetailTask(request) {
		return true
	}
	options := mapValue(request, "options")
	if !boolValue(options, "skipUnchangedByListUpdatedAt") || ref.SourceUpdatedAt == "" {
		return false
	}
	return htmltext.CleanText(ref.SourceLatestChapterTitle) != "" &&
		htmltext.CleanText(ref.SourceLatestChapterTitle) == htmltext.CleanText(chapterRef.Title)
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

func (a *Adapter) ExtractNovelID(rawURL string) string {
	parsed, err := url.Parse(absoluteURL(BaseURL, rawURL))
	if err != nil || parsed.Path != "/novel/intro" {
		return ""
	}
	return a.ExtractID(parsed.String())
}

func (a *Adapter) ExtractID(rawURL string) string {
	parsed, err := url.Parse(rawURL)
	if err != nil {
		return ""
	}
	return parsed.Query().Get("id")
}

func (a *Adapter) IsDetailURL(rawURL string) bool {
	parsed, err := url.Parse(absoluteURL(BaseURL, rawURL))
	if err != nil {
		return false
	}
	return parsed.Path == "/novel/intro" || parsed.Path == "/novel/chapter"
}

func (a *Adapter) IsListLoadURL(rawURL string) bool {
	parsed, err := url.Parse(absoluteURL(BaseURL, rawURL))
	if err != nil {
		return false
	}
	return parsed.Path == "/novel/load"
}

func (a *Adapter) IsChapterURL(rawURL string) bool {
	parsed, err := url.Parse(absoluteURL(BaseURL, rawURL))
	return err == nil && parsed.Path == "/novel/chapter"
}

func (a *Adapter) ExtractListPageNo(rawURL string) int {
	parsed, err := url.Parse(absoluteURL(BaseURL, rawURL))
	if err != nil {
		return 0
	}
	value := parsed.Query().Get("page")
	if value == "" {
		return 1
	}
	parsedInt, err := strconv.Atoi(value)
	if err != nil {
		return 0
	}
	return parsedInt
}

func (a *Adapter) NormalizeListURL(rawURL string) string {
	parsed, err := url.Parse(absoluteURL(BaseURL, rawURL))
	if err != nil {
		return rawURL
	}
	parsed.Fragment = ""
	return parsed.String()
}

func (a *Adapter) ListURLWithPage(rawURL string, pageNo int) string {
	parsed, err := url.Parse(absoluteURL(BaseURL, rawURL))
	if err != nil {
		return rawURL
	}
	query := parseOrderedQuery(parsed.RawQuery)
	query.Set("page", strconv.Itoa(pageNo))
	if parsed.Path == "" {
		parsed.Path = "/novel/list"
	}
	parsed.RawQuery = query.Encode()
	return parsed.String()
}

func (a *Adapter) CanonicalURL(sourceID string) string {
	return BaseURL + "/novel/intro?id=" + sourceID
}

func parseOptionsFromRequest(request map[string]any) ParseDetailOptions {
	options := ParseDetailOptions{}
	if request == nil {
		return options
	}
	if fn, ok := request["_article_summary"].(func(siteCode, sourceID string) (ArticleSummary, error)); ok {
		options.ArticleSummary = fn
	}
	options.ReadyChapters, _ = request["_ready_chapters"].(func(string, string, string) map[string]bool)
	if fn, ok := request["_save_chapter"].(func(article model.Article, chapter model.Chapter) error); ok {
		options.SaveChapter = fn
	}
	if fn, ok := request["_chapter_progress"].(func(ref model.DetailRef, bookTitle string, total, done, chapterNo int, chapterTitle string)); ok {
		options.ChapterProgress = fn
	}
	if fn, ok := request["_chapter_skipped"].(func(ref model.DetailRef, bookTitle string, total, done, chapterNo int, chapterTitle, reason string)); ok {
		options.ChapterSkipped = fn
	}
	if fn, ok := request["_reserve_chapter"].(func(context.Context) error); ok {
		options.ReserveChapter = fn
	}
	if fn, ok := request["_release_chapter"].(func(context.Context)); ok {
		options.ReleaseChapter = fn
	}
	if fn, ok := request["_backfill_volumes"].(func(siteCode, sourceID string, chapters []ChapterVolumeInfo) error); ok {
		options.BackfillVolumes = fn
	}
	return options
}

func fallbackItems(doc *goquery.Document) *goquery.Selection {
	seen := map[*goquery.Selection]bool{}
	var selections []*goquery.Selection
	doc.Find("a[href*='/novel/intro?id=']").Each(func(_ int, link *goquery.Selection) {
		container := link.ParentsFiltered("li").First()
		if container.Length() == 0 {
			container = link.Parent()
		}
		if container.Length() == 0 || seen[container] {
			return
		}
		seen[container] = true
		selections = append(selections, container)
	})
	if len(selections) == 0 {
		return doc.Find("__empty__")
	}
	merged := selections[0]
	for _, selection := range selections[1:] {
		merged = merged.AddSelection(selection)
	}
	return merged
}

func firstSelection(root *goquery.Selection, selectors []string) *goquery.Selection {
	for _, selector := range selectors {
		node := root.Find(selector).First()
		if node.Length() > 0 {
			return node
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

func selectedTagTexts(root *goquery.Selection, selector string) []string {
	values := make([]string, 0)
	root.Find(selector).Each(func(_ int, selection *goquery.Selection) {
		clone := selection.Clone()
		clone.Find("em").Remove()
		value := htmltext.CleanText(clone.Text())
		value = strings.TrimSpace(strings.TrimPrefix(value, "#"))
		if value != "" {
			values = append(values, value)
		}
	})
	return values
}

func outerHTML(selection *goquery.Selection) string {
	if selection == nil || selection.Length() == 0 {
		return ""
	}
	html, _ := goquery.OuterHtml(selection)
	return html
}

func existingChapterSourceIDs(summary ArticleSummary) map[string]bool {
	ids := map[string]bool{}
	for _, chapter := range summary.Chapters {
		if chapter.SourceID != "" {
			ids[chapter.SourceID] = true
		}
	}
	return ids
}

func attrValue(selection *goquery.Selection, name string) string {
	value, _ := selection.Attr(name)
	return strings.TrimSpace(value)
}

func absoluteURL(base, href string) string {
	baseURL, err := url.Parse(base)
	if err != nil {
		return href
	}
	ref, err := url.Parse(href)
	if err != nil {
		return href
	}
	return baseURL.ResolveReference(ref).String()
}

func firstNonEmpty(values ...string) string {
	for _, value := range values {
		if value != "" {
			return value
		}
	}
	return ""
}

func (a *Adapter) isDetailTask(request map[string]any) bool {
	return strings.ToLower(stringValue(request, "taskType")) == "crawl_detail"
}

func (a *Adapter) isRecrawlChapterTask(request map[string]any) bool {
	return stringValue(mapValue(request, "options"), "recrawlChapterId") != ""
}

func mapValue(values map[string]any, key string) map[string]any {
	value, ok := values[key]
	if !ok {
		return map[string]any{}
	}
	if typed, ok := value.(map[string]any); ok {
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
	value := anyValue(values, key)
	switch typed := value.(type) {
	case string:
		return typed
	case fmt.Stringer:
		return typed.String()
	case nil:
		return ""
	default:
		return fmt.Sprint(typed)
	}
}

func boolValue(values map[string]any, key string) bool {
	value := anyValue(values, key)
	switch typed := value.(type) {
	case bool:
		return typed
	case string:
		normalized := strings.ToLower(strings.TrimSpace(typed))
		return normalized == "true" || normalized == "1" || normalized == "yes" || normalized == "on"
	default:
		return false
	}
}

func durationValue(value any, fallback time.Duration) time.Duration {
	switch typed := value.(type) {
	case time.Duration:
		return typed
	case int:
		if typed < 0 {
			return fallback
		}
		return time.Duration(typed) * time.Second
	case int64:
		if typed < 0 {
			return fallback
		}
		return time.Duration(typed) * time.Second
	case float64:
		if typed < 0 {
			return fallback
		}
		return time.Duration(typed * float64(time.Second))
	case string:
		parsed, err := strconv.ParseFloat(strings.TrimSpace(typed), 64)
		if err != nil || parsed < 0 {
			return fallback
		}
		return time.Duration(parsed * float64(time.Second))
	default:
		return fallback
	}
}

func intFromAny(value any, fallback int) int {
	switch typed := value.(type) {
	case int:
		return typed
	case int64:
		return int(typed)
	case float64:
		return int(typed)
	case string:
		parsed, err := strconv.Atoi(typed)
		if err == nil {
			return parsed
		}
	}
	return fallback
}

type orderedQuery struct {
	keys   []string
	values map[string]string
}

func parseOrderedQuery(raw string) orderedQuery {
	query := orderedQuery{values: map[string]string{}}
	if raw == "" {
		return query
	}
	for _, part := range strings.Split(raw, "&") {
		if part == "" {
			continue
		}
		key, value, _ := strings.Cut(part, "=")
		key, _ = url.QueryUnescape(key)
		value, _ = url.QueryUnescape(value)
		query.Set(key, value)
	}
	return query
}

func (q *orderedQuery) Set(key, value string) {
	if _, ok := q.values[key]; !ok {
		q.keys = append(q.keys, key)
	}
	q.values[key] = value
}

func (q orderedQuery) Get(key string) string {
	return q.values[key]
}

func (q *orderedQuery) Del(key string) {
	if _, ok := q.values[key]; !ok {
		return
	}
	delete(q.values, key)
	keys := q.keys[:0]
	for _, existing := range q.keys {
		if existing != key {
			keys = append(keys, existing)
		}
	}
	q.keys = keys
}

func (q orderedQuery) Encode() string {
	parts := make([]string, 0, len(q.keys))
	for _, key := range q.keys {
		value := q.values[key]
		parts = append(parts, url.QueryEscape(key)+"="+url.QueryEscape(value))
	}
	return strings.Join(parts, "&")
}
