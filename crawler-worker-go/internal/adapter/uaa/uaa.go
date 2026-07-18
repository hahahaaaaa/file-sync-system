package uaa

import (
	"context"
	"crypto/sha256"
	"encoding/base64"
	"encoding/hex"
	"fmt"
	"math/rand"
	"net/url"
	"regexp"
	"strconv"
	"strings"
	"time"

	"github.com/PuerkitoBio/goquery"
	"github.com/playwright-community/playwright-go"

	"file-sync-system/crawler-worker-go/internal/model"
	htmltext "file-sync-system/crawler-worker-go/internal/text"
	"file-sync-system/crawler-worker-go/internal/timeutil"
	"file-sync-system/crawler-worker-go/internal/verification"
)

const (
	SiteCode                      = "uaa"
	BaseURL                       = "https://www.uaa.com"
	MaxCoverSizeBytes             = 5_242_880
	DefaultChapterReadDelay       = 30 * time.Second
	DefaultChapterReadDelayJitter = 2 * time.Second
)

var updateParenRe = regexp.MustCompile(`[（(]\s*([^()（）]+?)\s*[）)]`)

type Adapter struct{}

type ChapterRef struct {
	ID    string
	URL   string
	Title string
}

type CoverData struct {
	Base64    string
	MimeType  string
	SizeBytes int
	Hash      string
}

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
	ArticleSummary func(siteCode, sourceID string) (ArticleSummary, error)
	SaveChapter    func(article model.Article, chapter model.Chapter) error
	DownloadCover  func(coverURL string) (CoverData, error)
	ParseChapter   func(chapterRef ChapterRef, chapterNo int, novelTitle, author string) (model.Chapter, error)
	ChapterDelay   time.Duration
	ChapterJitter  time.Duration
	CancelCheck    func(context.Context) error
}

func New() *Adapter {
	return &Adapter{}
}

func (a *Adapter) SiteCode() string {
	return SiteCode
}

func (a *Adapter) AllowedDomains() []string {
	return []string{"uaa.com", "www.uaa.com"}
}

func (a *Adapter) NormalContentSelectors() []string {
	return []string{
		".chapter_box .article",
		".chapter_box",
		"a[href*='/novel/chapter?id=']",
	}
}

func (a *Adapter) BuildListURLs(request map[string]any) ([]string, error) {
	scope := mapValue(request, "scope")
	filters := mapValue(scope, "filters")
	startURL := stringValue(scope, "startUrl")
	if startURL == "" {
		startURL = BaseURL + "/novel/list"
	}
	if a.isDetailTask(request) || a.IsDetailURL(startURL) {
		return []string{absoluteURL(BaseURL, startURL)}, nil
	}

	parsed, err := url.Parse(absoluteURL(BaseURL, startURL))
	if err != nil {
		return nil, err
	}
	query := parseOrderedQuery(parsed.RawQuery)
	for _, key := range []string{"keyword", "searchType", "author", "category", "finished", "space", "source", "tag", "sort"} {
		value := stringValue(filters, key)
		if value != "" {
			query.Set(key, value)
		}
	}

	pageCount := 1
	if !a.FetchAllListPages(request) {
		pageCount = max(1, a.RequestedMaxPages(request))
	}
	urls := make([]string, 0, pageCount)
	for pageNo := 1; pageNo <= pageCount; pageNo++ {
		query.Set("page", strconv.Itoa(pageNo))
		parsed.Path = "/novel/list"
		parsed.RawQuery = query.Encode()
		urls = append(urls, parsed.String())
	}
	return urls, nil
}

func (a *Adapter) DiscoverDetails(ctx context.Context, page playwright.Page, currentURL string, request map[string]any) ([]model.DetailRef, error) {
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
	html, err := page.Content()
	if err != nil {
		return nil, err
	}
	if a.IsDetailURL(currentURL) {
		if a.isRecrawlChapterTask(request) && a.IsChapterURL(currentURL) {
			sourceID := a.ExtractID(currentURL)
			if sourceID == "" {
				sourceID = currentURL
			}
			return []model.DetailRef{{SiteCode: SiteCode, SourceID: sourceID, SourceURL: absoluteURL(BaseURL, currentURL)}}, nil
		}
		ref, ok, err := a.DetailRefFromHTML(html, currentURL)
		if err != nil || !ok {
			return nil, err
		}
		return []model.DetailRef{ref}, nil
	}
	return a.ExtractDetailRefs(html, currentURL, timeutil.NowShanghai())
}

func (a *Adapter) ParseDetail(ctx context.Context, page playwright.Page, ref model.DetailRef, request map[string]any) ([]model.Article, error) {
	if _, err := page.Goto(ref.SourceURL, playwright.PageGotoOptions{WaitUntil: playwright.WaitUntilStateDomcontentloaded}); err != nil {
		return nil, err
	}
	readyPage, err := a.EnsurePageReady(ctx, page, ref.SourceURL, request)
	if err != nil {
		return nil, err
	}
	page = readyPage
	html, err := page.Content()
	if err != nil {
		return nil, err
	}
	options := parseOptionsFromRequest(request)
	options.DownloadCover = func(coverURL string) (CoverData, error) {
		return DownloadCoverFromPage(page, coverURL)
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
		if err := waitBeforeChapterRead(ctx, request); err != nil {
			return model.Chapter{}, err
		}
		if err := checkCancelled(ctx, request); err != nil {
			return model.Chapter{}, err
		}
		if _, err := page.Goto(chapterRef.URL, playwright.PageGotoOptions{WaitUntil: playwright.WaitUntilStateDomcontentloaded}); err != nil {
			return model.Chapter{}, err
		}
		readyPage, err := a.EnsurePageReady(ctx, page, chapterRef.URL, request)
		if err != nil {
			return model.Chapter{}, err
		}
		page = readyPage
		chapterHTML, err := page.Content()
		if err != nil {
			return model.Chapter{}, err
		}
		return a.ParseChapterHTML(chapterRef, chapterHTML, chapterNo, novelTitle, author)
	}
	return a.ParseDetailHTML(ref, html, options)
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

func (a *Adapter) EnsurePageReady(ctx context.Context, page playwright.Page, url string, request map[string]any) (playwright.Page, error) {
	ensure, ok := request["_ensure_page_ready"].(func(context.Context, playwright.Page, string, []string) (playwright.Page, error))
	if !ok {
		return page, nil
	}
	return ensure(ctx, page, url, a.NormalContentSelectors())
}

func (a *Adapter) ExtractDetailRefs(rawHTML, currentURL string, fetchedAt time.Time) ([]model.DetailRef, error) {
	doc, err := goquery.NewDocumentFromReader(strings.NewReader(rawHTML))
	if err != nil {
		return nil, err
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

func (a *Adapter) ParseDetailHTML(ref model.DetailRef, rawHTML string, options ParseDetailOptions) ([]model.Article, error) {
	doc, err := goquery.NewDocumentFromReader(strings.NewReader(rawHTML))
	if err != nil {
		return nil, err
	}
	root := doc.Selection
	novelTitle := firstNonEmpty(
		htmltext.FirstText(root, []string{".brief_box .title", ".brief_box_2 .title", ".novel_title", "h1"}),
		ref.Title,
	)
	if err := a.RejectVerificationHTML(root, novelTitle, rawHTML, ref.SourceURL); err != nil {
		return nil, err
	}
	author := firstNonEmpty(htmltext.FirstText(root, []string{"a[href*='author=']", ".author"}), ref.Author)
	category := firstNonEmpty(htmltext.FirstText(root, []string{"a[href*='category=']", ".category"}), ref.Category)
	intro := firstNonEmpty(htmltext.FirstText(root, []string{".brief_box", ".txt.ellipsis", ".intro", ".description"}), ref.Intro)
	tags := selectedTexts(root, "a[href*='tag=']")
	if len(tags) == 0 {
		tags = ref.Tags
	}
	coverURL := htmltext.Attr(root, []string{".cover_box img", ".cover img", ".novel_cover img", ".brief_box img"}, "src")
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
	existingWordCount := summary.WordCount
	existingContentHash := summary.ContentHash

	chapters := make([]model.Chapter, 0)
	chapterHashes := make([]string, 0)
	totalWordCount := 0
	for i, chapterRef := range chapterRefs {
		chapterSourceID := firstNonEmpty(chapterRef.ID, strconv.Itoa(i+1))
		if saveIncrementally && existingIDs[chapterSourceID] {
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
			continue
		}
		if chapter.SourceID == "" {
			chapter.SourceID = chapterSourceID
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
	return []model.Article{article}, nil
}

func (a *Adapter) ParseChapterHTML(chapterRef ChapterRef, rawHTML string, chapterNo int, articleTitle, author string) (model.Chapter, error) {
	doc, err := goquery.NewDocumentFromReader(strings.NewReader(rawHTML))
	if err != nil {
		return model.Chapter{}, err
	}
	root := doc.Selection
	chapterTitle := firstNonEmpty(
		htmltext.FirstText(root, []string{".chapter_box h1", ".chapter_box .title", ".chapter_title", "h1"}),
		chapterRef.Title,
		fmt.Sprintf("第 %d 章", chapterNo),
	)
	if err := a.RejectVerificationHTML(root, chapterTitle, rawHTML, chapterRef.URL); err != nil {
		return model.Chapter{}, err
	}
	contentNode := firstSelection(root, []string{".chapter_box .article", ".chapter_content", ".novel_content", "#content", "article"})
	contentText, contentHTML, _ := htmltext.CleanHTML(outerHTML(contentNode))
	chapterID := firstNonEmpty(a.ExtractID(chapterRef.URL), chapterRef.ID, strconv.Itoa(chapterNo))
	return model.Chapter{
		SourceID:    chapterID,
		ChapterNo:   chapterNo,
		Title:       chapterTitle,
		ContentText: contentText,
		ContentHTML: contentHTML,
		ContentHash: htmltext.ContentHash(firstNonEmpty(chapterTitle, articleTitle), author, contentText),
		SourceURL:   chapterRef.URL,
	}, nil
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
	tags := selectedTexts(root, "a[href*='tag=']")
	ref := model.DetailRef{
		SiteCode:  SiteCode,
		SourceID:  sourceID,
		SourceURL: a.CanonicalURL(sourceID),
		Title:     htmltext.FirstText(root, []string{".brief_box .title", ".brief_box_2 .title", ".novel_title", "h1"}),
		Author:    htmltext.FirstText(root, []string{"a[href*='author=']", ".author"}),
		Category:  htmltext.FirstText(root, []string{"a[href*='category=']", ".category"}),
		Intro:     htmltext.FirstText(root, []string{".brief_box", ".txt.ellipsis", ".intro", ".description"}),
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
	doc.Find("a[href*='/novel/chapter?id=']").Each(func(_ int, link *goquery.Selection) {
		href := attrValue(link, "href")
		if href == "" {
			return
		}
		chapterURL := absoluteURL(pageURL, href)
		chapterID := a.ExtractID(chapterURL)
		if chapterID == "" {
			return
		}
		title := htmltext.CleanText(link.Text())
		if index, ok := seen[chapterID]; ok {
			if a.PreferChapterTitle(refs[index].Title, title) {
				refs[index].Title = title
			}
			return
		}
		seen[chapterID] = len(refs)
		refs = append(refs, ChapterRef{ID: chapterID, URL: chapterURL, Title: title})
	})
	return refs, nil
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

func DownloadCoverFromPage(page playwright.Page, coverURL string) (CoverData, error) {
	if coverURL == "" {
		return CoverData{}, nil
	}
	response, err := page.Request().Get(coverURL, playwright.APIRequestContextGetOptions{
		Timeout: playwright.Float(30000),
	})
	if err != nil {
		return CoverData{}, err
	}
	defer response.Dispose()
	if !response.Ok() {
		return CoverData{}, fmt.Errorf("cover download failed HTTP %d: %s", response.Status(), coverURL)
	}
	contentType := response.Headers()["content-type"]
	if !strings.HasPrefix(contentType, "image/") {
		return CoverData{}, fmt.Errorf("cover URL returned non-image type %s: %s", contentType, coverURL)
	}
	body, err := response.Body()
	if err != nil {
		return CoverData{}, err
	}
	if len(body) > MaxCoverSizeBytes {
		return CoverData{}, fmt.Errorf("cover image exceeds %d bytes: %s", MaxCoverSizeBytes, coverURL)
	}
	hash := sha256.Sum256(body)
	return CoverData{
		Base64:    base64.StdEncoding.EncodeToString(body),
		MimeType:  strings.TrimSpace(strings.Split(contentType, ";")[0]),
		SizeBytes: len(body),
		Hash:      hex.EncodeToString(hash[:]),
	}, nil
}

func parseOptionsFromRequest(request map[string]any) ParseDetailOptions {
	options := ParseDetailOptions{}
	if request == nil {
		return options
	}
	if fn, ok := request["_article_summary"].(func(siteCode, sourceID string) (ArticleSummary, error)); ok {
		options.ArticleSummary = fn
	}
	if fn, ok := request["_save_chapter"].(func(article model.Article, chapter model.Chapter) error); ok {
		options.SaveChapter = fn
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

func selectedTexts(root *goquery.Selection, selector string) []string {
	values := make([]string, 0)
	root.Find(selector).Each(func(_ int, selection *goquery.Selection) {
		value := htmltext.CleanText(selection.Text())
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

func (q orderedQuery) Encode() string {
	parts := make([]string, 0, len(q.keys))
	for _, key := range q.keys {
		value := q.values[key]
		parts = append(parts, url.QueryEscape(key)+"="+url.QueryEscape(value))
	}
	return strings.Join(parts, "&")
}
