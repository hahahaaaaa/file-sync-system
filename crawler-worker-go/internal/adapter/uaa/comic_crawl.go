package uaa

import (
	"context"
	"fmt"
	"log"
	"regexp"
	"strings"
	"sync"
	"time"

	"file-sync-system/crawler-worker-go/internal/model"
)

// 漫画采集：与小说同一条任务链路（CRAWL_DETAIL + content_type=comic），
// 只是「正文」从文本换成了图片数组。目录 / 会员判定 / 线路池 / 账号池全部复用小说那套。
//
// worker 只负责下载：图片以 base64 回传后端，上传 silo 与写 object key 由后端完成
// （worker 不持有对象存储凭证）。

var comicIDPattern = regexp.MustCompile(`/comic/(\d+)`)

// 站点实际用的是 /comic/intro.htm?id=xxx 这种形式，ID 只在 query 里。
var comicQueryIDPattern = regexp.MustCompile(`(?i)[?&]id=(\d+)`)

// ComicCrawlHooks 由 pipeline 注入：保存章节、进度、取消检查。
type ComicCrawlHooks struct {
	Attempt     func(model.AccountItem) (func(context.Context) error, func(context.Context))
	SaveChapter func(article model.Article, chapter model.Chapter) error
	Progress    func(done, total int, chapterTitle string)
	CancelCheck func(ctx context.Context) error
	// OnlyChapterIDs 非空时只抓这些话（追更增量：后端已算好差集），否则按目录全量。
	OnlyChapterIDs []string
	// LoadExisting 返回该作品已入库的话（sourceId 列表、标题列表）；返回空表示全量抓。
	// 用于增量采集时跳过已抓过的话，避免重复下载图片与重复扣额度。
	LoadExisting func(comicID string) (ids []string, titles []string)
	// Delay 话与话之间的间隔，避免连续打接口被限流。
	Delay time.Duration
}

// ComicCrawlResult 是一次漫画采集的统计。
type ComicCrawlResult struct {
	ComicID        string
	TotalChapters  int
	SavedChapters  int
	LockedChapters int
	FailedChapters int
	// SkippedChapters 目录重复（同一 chapterId / 同名同话）或已入库被跳过的条目数。
	SkippedChapters int
	Warnings        []string
}

// CrawlComic 拉目录 → 逐话取图片 → 交给后端落库。
// 目录返回多少话就抓多少话：作品的话数不设上限，页数上限只作用于列表采集。
func CrawlComic(ctx context.Context, request map[string]any, hooks ComicCrawlHooks) (ComicCrawlResult, error) {
	comicID := comicIDFromRequest(request)
	if comicID == "" {
		return ComicCrawlResult{}, fmt.Errorf("缺少漫画 ID：请在起始地址填写 https://www.uaa.com/comic/{id} 或 options.comicId")
	}
	apiClient, err := newUAAClient(ctx, request)
	if err != nil {
		return ComicCrawlResult{}, err
	}
	if apiClient == nil {
		return ComicCrawlResult{}, fmt.Errorf("UAA App API 未启用，漫画采集依赖 App API（CRAWLER_UAA_API_ENABLED）")
	}
	read := &ReadClient{client: apiClient}

	catalog, err := read.ComicCatalog(ctx, comicID)
	if err != nil {
		return ComicCrawlResult{}, err
	}
	if strings.TrimSpace(catalog.Title) == "" {
		return ComicCrawlResult{}, fmt.Errorf("漫画目录为空或接口未返回有效数据（comicId=%s）", comicID)
	}

	chapters := catalog.Chapters
	// 目录去重：UAA 的漫画目录会把同一话重复返回（多卷/分页重叠、同名不同 id），
	// 这里按 chapterId + 标题/话号 去重，保留第一次出现，避免重复下载与重复上传对象存储。
	chapters, duplicateChapters := dedupeCatalogChapters(chapters)
	total := len(chapters)
	if len(hooks.OnlyChapterIDs) > 0 {
		// 追更增量：只抓后端算好的新增话，已入库的话不再重复下载与上传。
		only := make(map[string]bool, len(hooks.OnlyChapterIDs))
		for _, id := range hooks.OnlyChapterIDs {
			if id = strings.TrimSpace(id); id != "" {
				only[id] = true
			}
		}
		filtered := make([]ReadCatalogChapter, 0, len(only))
		for _, chapter := range chapters {
			if only[chapter.ChapterID] {
				filtered = append(filtered, chapter)
			}
		}
		chapters = filtered
		total = len(chapters)
	}

	// 增量跳过：后端 summary 下发的已入库话（sourceId 或标题命中）一律不再抓。
	skippedExisting := 0
	var skipIDs, skipTitles []string
	if len(hooks.OnlyChapterIDs) == 0 && hooks.LoadExisting != nil {
		skipIDs, skipTitles = hooks.LoadExisting(comicID)
	}
	if len(skipIDs) > 0 || len(skipTitles) > 0 {
		skipIDsSet := make(map[string]bool, len(skipIDs))
		for _, id := range skipIDs {
			if id = strings.TrimSpace(id); id != "" {
				skipIDsSet[id] = true
			}
		}
		skipTitlesSet := make(map[string]bool, len(skipTitles))
		for _, title := range skipTitles {
			if title = normalizeChapterTitle(title); title != "" {
				skipTitlesSet[title] = true
			}
		}
		kept := make([]ReadCatalogChapter, 0, len(chapters))
		for _, chapter := range chapters {
			id := strings.TrimSpace(chapter.ChapterID)
			title := normalizeChapterTitle(chapter.Title)
			if (id != "" && skipIDsSet[id]) || (title != "" && skipTitlesSet[title]) {
				skippedExisting++
				continue
			}
			kept = append(kept, chapter)
		}
		chapters = kept
		total = len(chapters)
	}

	article := model.Article{
		SiteCode:    SiteCode,
		SourceID:    comicID,
		SourceURL:   BaseURL + "/comic/" + comicID,
		Title:       catalog.Title,
		Author:      catalog.Author,
		Category:    catalog.Category,
		Intro:       catalog.Intro,
		CoverURL:    catalog.CoverURL,
		Status:      catalog.Status,
		ContentType: "comic",
	}

	// 封面随任务下载（与小说一致）：走任务代理，后端收到 base64 后写 silo；
	// 否则只能等小说库打开时懒回填，首次进入列表会没图，且懒回填会和采集抢图片下载预算。
	if coverURL := strings.TrimSpace(catalog.CoverURL); coverURL != "" {
		cover, err := read.DownloadImage(ctx, coverURL)
		if err != nil {
			log.Printf("comic cover download failed comic=%s url=%s err=%v", comicID, coverURL, err)
		} else {
			article.CoverBase64 = cover.Base64
			article.CoverMimeType = cover.MimeType
			article.CoverSizeBytes = cover.SizeBytes
			article.CoverHash = cover.Hash
		}
	}

	result := ComicCrawlResult{ComicID: comicID, TotalChapters: total,
		SkippedChapters: duplicateChapters + skippedExisting}
	if duplicateChapters > 0 {
		result.Warnings = append(result.Warnings,
			fmt.Sprintf("目录里有 %d 条重复话（同一 chapterId 或同名同话），已跳过不重复下载", duplicateChapters))
		log.Printf("comic catalog dedupe comic=%s duplicates=%d kept=%d", comicID, duplicateChapters, total)
	}
	if skippedExisting > 0 {
		result.Warnings = append(result.Warnings,
			fmt.Sprintf("已入库的 %d 话已跳过（增量采集）", skippedExisting))
		log.Printf("comic crawl skip existing comic=%s skipped=%d remaining=%d", comicID, skippedExisting, total)
	}
	for index, chapter := range chapters {
		if hooks.CancelCheck != nil {
			if err := hooks.CancelCheck(ctx); err != nil {
				return result, err
			}
		}
		detail, err := readComicWithQuota(ctx, request, read, chapter.ChapterID, hooks)
		if err != nil {
			if IsDailyQuotaError(err) || IsDailyQuotaCheckError(err) || IsCaptchaRequired(err) {
				return result, err
			}
			result.FailedChapters++
			result.Warnings = append(result.Warnings, fmt.Sprintf("第 %s 话读取失败: %v", chapter.Title, err))
			log.Printf("comic crawl chapter failed comic=%s chapter=%s err=%v", comicID, chapter.ChapterID, err)
			continue
		}
		if detail.Locked {
			result.LockedChapters++
			result.Warnings = append(result.Warnings,
				fmt.Sprintf("第 %s 话需要登录态或付费，已跳过（当前账号无权限）", chapter.Title))
			continue
		}
		images, failures := downloadComicImages(ctx, read, detail.Images)
		if len(images) == 0 {
			result.FailedChapters++
			result.Warnings = append(result.Warnings, fmt.Sprintf("第 %s 话未取到图片，已跳过", chapter.Title))
			continue
		}
		if failures > 0 {
			result.Warnings = append(result.Warnings,
				fmt.Sprintf("第 %s 话有 %d 张图片下载失败，已按剩余 %d 张入库", chapter.Title, failures, len(images)))
		}
		chapterNo := chapter.ChapterNo
		if chapterNo <= 0 {
			chapterNo = index + 1
		}
		entity := model.Chapter{
			SourceID:    chapter.ChapterID,
			ChapterNo:   chapterNo,
			Title:       firstNonEmpty(chapter.Title, fmt.Sprintf("第 %d 话", chapterNo)),
			SourceURL:   BaseURL + "/comic/" + comicID + "/" + chapter.ChapterID,
			ContentType: "comic",
			Images:      images,
		}
		if hooks.SaveChapter != nil {
			if err := hooks.SaveChapter(article, entity); err != nil {
				result.FailedChapters++
				result.Warnings = append(result.Warnings, fmt.Sprintf("第 %s 话入库失败: %v", chapter.Title, err))
				continue
			}
		}
		result.SavedChapters++
		if hooks.Progress != nil {
			hooks.Progress(index+1, total, entity.Title)
		}
		if hooks.Delay > 0 {
			select {
			case <-ctx.Done():
				return result, ctx.Err()
			case <-time.After(hooks.Delay):
			}
		}
	}
	log.Printf("comic crawl done comic=%s total=%d saved=%d locked=%d failed=%d",
		comicID, total, result.SavedChapters, result.LockedChapters, result.FailedChapters)
	return result, nil
}

// comicImageConcurrency 一话内并发下载图片数：漫画一话常见 30~60 张，
// 串行下载会让单本漫画耗时 1~2 分钟（表现为任务"卡住"），并发 4 路约快 3 倍。
const comicImageConcurrency = 4

// downloadComicImages 下载一话的全部图片；返回可用图片（按原顺序）与失败张数。
func downloadComicImages(ctx context.Context, read *ReadClient, urls []string) ([]model.ChapterImage, int) {
	type slot struct {
		image model.ChapterImage
		ok    bool
	}
	slots := make([]slot, len(urls))
	semaphore := make(chan struct{}, comicImageConcurrency)
	var wait sync.WaitGroup
	var mu sync.Mutex
	failures := 0
	for index, raw := range urls {
		raw = strings.TrimSpace(raw)
		if raw == "" {
			continue
		}
		wait.Add(1)
		semaphore <- struct{}{}
		go func(index int, raw string) {
			defer wait.Done()
			defer func() { <-semaphore }()
			data, err := read.DownloadImage(ctx, raw)
			if err != nil {
				mu.Lock()
				failures++
				mu.Unlock()
				log.Printf("comic image download failed order=%d url=%s err=%v", index+1, raw, err)
				return
			}
			slots[index] = slot{ok: true, image: model.ChapterImage{
				SourceURL: raw,
				Mime:      data.MimeType,
				SHA256:    data.Hash,
				Base64:    data.Base64,
			}}
		}(index, raw)
	}
	wait.Wait()
	images := make([]model.ChapterImage, 0, len(urls))
	for _, item := range slots {
		if !item.ok {
			continue
		}
		image := item.image
		image.Order = len(images) + 1
		images = append(images, image)
	}
	return images, failures
}

// DownloadImage 用 API 客户端的 HTTP 连接（带任务代理）下载图片。
func (c *ReadClient) DownloadImage(ctx context.Context, rawURL string) (CoverData, error) {
	return DownloadImage(ctx, c.client.httpClient, rawURL, map[string]string{
		"Referer": BaseURL + "/",
	})
}

// comicListPageSize 是漫画列表接口的每页条数（站点上限 50）。
const comicListPageSize = 20

// ListComicIDs 按「最近更新」翻 maxPages 页漫画列表，返回顺序去重的 comicId。
// maxPages <= 0 表示翻到接口返回的最后一页；这正是任务里的「页数上限」，与小说列表同一个含义。
func ListComicIDs(ctx context.Context, request map[string]any, maxPages int) ([]string, error) {
	apiClient, err := newUAAClient(ctx, request)
	if err != nil {
		return nil, err
	}
	if apiClient == nil {
		return nil, fmt.Errorf("UAA App API 未启用，漫画列表依赖 App API（CRAWLER_UAA_API_ENABLED）")
	}
	read := &ReadClient{client: apiClient}
	ids := make([]string, 0, comicListPageSize)
	seen := make(map[string]bool, comicListPageSize)
	for page := 1; ; page++ {
		if err := ctx.Err(); err != nil {
			return ids, err
		}
		pageResult, err := read.ComicSearch(ctx, "", page, comicListPageSize)
		if err != nil {
			return ids, fmt.Errorf("漫画列表接口失败（第 %d 页）: %w", page, err)
		}
		for _, item := range pageResult.Items {
			id := strings.TrimSpace(item.NovelID)
			if id == "" || seen[id] {
				continue
			}
			seen[id] = true
			ids = append(ids, id)
		}
		if maxPages > 0 && page >= maxPages {
			break
		}
		if len(pageResult.Items) == 0 {
			break
		}
		if pageResult.TotalPage > 0 && page >= pageResult.TotalPage {
			break
		}
	}
	return ids, nil
}

// dedupeCatalogChapters 去重目录：
//  1. 同一 chapterId 只保留第一次出现；
//  2. 同一「标题 + 话号」也视为重复（站点常用不同 id 重复返回同一话），保留第一次出现。
// 空 chapterId / 空标题的条目无法判重，原样保留。
func dedupeCatalogChapters(chapters []ReadCatalogChapter) ([]ReadCatalogChapter, int) {
	if len(chapters) <= 1 {
		return chapters, 0
	}
	seenIDs := make(map[string]bool, len(chapters))
	seenTitleNos := make(map[string]bool, len(chapters))
	unique := make([]ReadCatalogChapter, 0, len(chapters))
	duplicates := 0
	for _, chapter := range chapters {
		id := strings.TrimSpace(chapter.ChapterID)
		if id != "" {
			if seenIDs[id] {
				duplicates++
				continue
			}
			seenIDs[id] = true
		}
		title := normalizeChapterTitle(chapter.Title)
		if title != "" && chapter.ChapterNo > 0 {
			titleKey := fmt.Sprintf("%s#%d", title, chapter.ChapterNo)
			if seenTitleNos[titleKey] {
				duplicates++
				continue
			}
			seenTitleNos[titleKey] = true
		}
		unique = append(unique, chapter)
	}
	return unique, duplicates
}

// normalizeChapterTitle 统一标题：去首尾空白、把连续空白压成一个空格（中文标题基本原样）。
func normalizeChapterTitle(title string) string {
	return strings.Join(strings.Fields(strings.TrimSpace(title)), " ")
}

// 漫画整话与小说正文共用同一个按账户预留额度的入口。
func readComicWithQuota(ctx context.Context, request map[string]any, read *ReadClient, chapterID string, hooks ComicCrawlHooks) (ComicChapter, error) {
	if hooks.Attempt == nil {
		return ComicChapter{}, ErrDailyQuotaCheckFailed
	}
	tried := make(map[int64]bool)
	var captcha error
	for {
		account, ok, err := ChooseTaskAccount(ctx, request, tried)
		if err != nil {
			return ComicChapter{}, err
		}
		if !ok {
			if captcha != nil {
				return ComicChapter{}, captcha
			}
			return ComicChapter{}, ErrDailyQuotaExhausted
		}
		tried[account.ID] = true
		switched := currentAccountID(request) != account.ID
		if err := switchAccount(ctx, request, read.client, account); err != nil {
			return ComicChapter{}, err
		}
		reserve, release := hooks.Attempt(account)
		var detail ComicChapter
		fetch := func(readCtx context.Context) error {
			if switched {
				if err := read.client.loginShared(readCtx); err != nil {
					return err
				}
			}
			if err := reserve(readCtx); err != nil {
				return err
			}
			var readErr error
			detail, readErr = read.ComicChapter(readCtx, chapterID)
			if IsCaptchaRequired(readErr) || (readErr == nil && !detail.Locked && len(detail.Images) > 0) {
				consumeChapterQuota(request, account.ID)
			} else {
				refund, cancel := context.WithTimeout(context.WithoutCancel(ctx), 5*time.Second)
				defer cancel()
				release(refund)
			}
			return readErr
		}
		if request["_uaa_schedule"] != nil {
			err = readWithAccount(ctx, request, fetch)
		} else {
			err = fetch(ctx)
		}
		if IsDailyQuotaError(err) {
			addExhaustedAccount(request, account.ID)
			continue
		}
		if IsCaptchaRequired(err) {
			if report, ok := request["_uaa_usage"].(func(model.AccountItem, string)); ok {
				report(account, "VERIFICATION_REQUIRED")
			}
			disableAccountForTask(request, account.ID)
			captcha = err
			continue
		}
		return detail, err
	}
}

// comicIDFromRequest 依次从 options.comicId、scope.startUrl 里取漫画 ID。
func comicIDFromRequest(request map[string]any) string {
	if options := mapValue(request, "options"); options != nil {
		if value := strings.TrimSpace(stringValue(options, "comicId")); value != "" {
			return value
		}
	}
	startURL := strings.TrimSpace(stringValue(mapValue(request, "scope"), "startUrl"))
	if match := comicIDPattern.FindStringSubmatch(startURL); len(match) == 2 {
		return match[1]
	}
	if match := comicQueryIDPattern.FindStringSubmatch(startURL); len(match) == 2 {
		return match[1]
	}
	if startURL != "" && isDigits(startURL) {
		return startURL
	}
	return ""
}

func isDigits(value string) bool {
	for _, r := range value {
		if r < '0' || r > '9' {
			return false
		}
	}
	return value != ""
}
