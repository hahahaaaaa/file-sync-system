package uaa

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"net/url"
	"sort"
	"strconv"
	"strings"
)

// 漫画走独立路径 /comic/app/comic/*，与小说 /novel/app/novel/* 协议层同构：
// 同 startup 线路池、同 {result,code,msg,model} 信封、同 token 头、同 viewId 准入。
const (
	uaaAPIComicSearchPath  = "/comic/app/comic/search"
	uaaAPIComicCatalogPath = "/comic/app/comic/catalog/"
	uaaAPIComicChapterPath = "/comic/app/comic/chapter"
	uaaAPIComicIntroPath   = "/comic/app/comic/intro"

	// 付费章游客态只返回 2 张预览图；code=1 时按锁定处理，不下载完整内容。
	uaaAPIComicPreviewImageCount = 2
)

// ComicChapter 是漫画单话：内容形态是图片数组而不是文本 lines。
type ComicChapter struct {
	ComicID        string
	ChapterID      string
	Title          string
	ChapterNo      int
	Images         []string
	OriginalImages []string
	// Locked 表示游客态 / 无权限：仅有预览图，不能当作完整内容入库。
	Locked  bool
	Message string
}

type uaaAPIComicChapter struct {
	ID             string   `json:"id"`
	ComicID        string   `json:"comicId"`
	Title          string   `json:"title"`
	Sort           int      `json:"sort"`
	Images         []string `json:"images"`
	OriginalImages []string `json:"originalImages"`
	Price          float64  `json:"price"`
	Limit          string   `json:"limit"`
	ImageCount     int      `json:"imageCount"`
}

// ComicSearch 搜索漫画（必须同时带 page + size，缺参服务端 HTTP 500）。
func (c *ReadClient) ComicSearch(ctx context.Context, keyword string, page, size int) (ReadSearchPage, error) {
	query := url.Values{}
	query.Set("keyword", strings.TrimSpace(keyword))
	query.Set("page", strconv.Itoa(readPageNumber(page)))
	query.Set("size", strconv.Itoa(readPageSize(size)))
	query.Set("orderType", strconv.Itoa(uaaAPIListOrderLatestUpdate))

	var result uaaAPIListPage
	if err := c.client.getModel(ctx, uaaAPIComicSearchPath+"?"+query.Encode(), &result, true); err != nil {
		return ReadSearchPage{}, err
	}
	items := make([]ReadBookItem, 0, len(result.Data))
	for _, raw := range result.Data {
		item := ReadBookItem{
			NovelID:       anyString(raw["id"]),
			Title:         anyString(raw["title"]),
			Author:        anyString(raw["authors"]),
			Category:      anyString(raw["categories"]),
			CoverURL:      comicSearchCover(raw),
			Intro:         firstNonEmpty(anyString(raw["brief"]), anyString(raw["description"])),
			LatestChapter: anyString(raw["latestUpdate"]),
		}
		if item.NovelID == "" {
			continue
		}
		items = append(items, item)
	}
	return ReadSearchPage{
		Items:       items,
		CurrentPage: result.CurrentPage,
		PageSize:    result.PageSize,
		TotalCount:  result.TotalCount,
		TotalPage:   result.TotalPage,
	}, nil
}

func comicSearchCover(raw map[string]any) string {
	return comicCoverURL(anyFirstString(raw["coverUrl"]), anyFirstString(raw["cover"]))
}

// 只使用接口提供的图片域名，不为相对路径猜测主机。
func comicCoverURL(coverURL, cover string) string {
	for _, value := range []string{coverURL, cover} {
		value = strings.TrimSpace(value)
		if strings.HasPrefix(value, "//") {
			value = "https:" + value
		}
		parsed, err := url.Parse(value)
		if err == nil && parsed.Hostname() != "" && (parsed.Scheme == "https" || parsed.Scheme == "http") {
			return value
		}
	}
	return ""
}

// ComicCover 只补查简介，不加载目录、图片或正文。
func (c *ReadClient) ComicCover(ctx context.Context, item ReadBookItem) string {
	if cover := comicCoverURL(item.CoverURL, ""); cover != "" {
		return cover
	}
	var intro uaaAPIIntro
	if ctx.Err() != nil || c.client.getModel(ctx, uaaAPIComicIntroPath+"?id="+url.QueryEscape(item.NovelID), &intro, true) != nil {
		return ""
	}
	return comicCoverURL(intro.CoverURL, intro.Cover)
}

// ComicCatalog 拉取漫画简介 + 完整话目录（目录是路径参数 catalog/{comicId}）。
func (c *ReadClient) ComicCatalog(ctx context.Context, comicID string) (ReadCatalog, error) {
	if strings.TrimSpace(comicID) == "" {
		return ReadCatalog{}, fmt.Errorf("comicId 不能为空")
	}
	var intro uaaAPIIntro
	_ = c.client.getModel(ctx, uaaAPIComicIntroPath+"?id="+url.QueryEscape(comicID), &intro, true)

	var model struct {
		ChapterCount int          `json:"chapterCount"`
		Menus        []uaaAPIMenu `json:"menus"`
	}
	if err := c.client.getModel(ctx, uaaAPIComicCatalogPath+url.PathEscape(comicID), &model, true); err != nil {
		return ReadCatalog{}, err
	}
	refs := make([]uaaAPIChapterRef, 0, len(model.Menus))
	var walk func(items []uaaAPIMenu)
	walk = func(items []uaaAPIMenu) {
		for _, item := range items {
			// 与小说目录一致：只有 type=1 的节点才是话；付费/免费由 price/member/vip/limit 判定
			if item.Type == 1 && item.ID != "" {
				refs = append(refs, uaaAPIChapterRef{
					ID: item.ID, Title: item.Title, Sort: item.Sort,
					OnlineTime: item.OnlineTime, Limit: item.Limit, Price: item.Price,
				})
			}
			if len(item.Children) > 0 {
				walk(item.Children)
			}
		}
	}
	walk(model.Menus)
	sort.SliceStable(refs, func(i, j int) bool { return refs[i].Sort < refs[j].Sort })

	chapters := make([]ReadCatalogChapter, 0, len(refs))
	for index, ref := range refs {
		chapterNo := ref.Sort
		if chapterNo <= 0 {
			chapterNo = index + 1
		}
		chapters = append(chapters, ReadCatalogChapter{
			ChapterID: ref.ID,
			Title:     firstNonEmpty(ref.Title, fmt.Sprintf("第 %d 话", chapterNo)),
			ChapterNo: chapterNo,
		})
	}
	return ReadCatalog{
		NovelID:  firstNonEmpty(intro.ID, comicID),
		Title:    intro.Title,
		Author:   intro.Authors,
		Intro:    firstNonEmpty(intro.Brief, intro.Description),
		CoverURL: comicCoverURL(intro.CoverURL, intro.Cover),
		Category: anyFirstString(intro.Categories),
		Status:   anyString(intro.Status),
		Chapters: chapters,
	}, nil
}

// ComicChapter 取单话图片。付费章游客态 code=1 但仍返回 2 张预览图：
// 必须看 code 判断锁定，不能因为 model 非空就当作有权限。
func (c *ReadClient) ComicChapter(ctx context.Context, chapterID string) (ComicChapter, error) {
	if strings.TrimSpace(chapterID) == "" {
		return ComicChapter{}, fmt.Errorf("chapterId 不能为空")
	}
	viewID := c.client.currentViewID(ctx)
	path := fmt.Sprintf("%s?id=%s&viewId=%s", uaaAPIComicChapterPath,
		url.QueryEscape(chapterID), url.QueryEscape(viewID))
	envelope, status, raw, err := c.client.getEnvelope(ctx, path)
	if err != nil {
		return ComicChapter{}, err
	}
	if status < 200 || status >= 300 {
		return ComicChapter{}, fmt.Errorf("漫画接口 HTTP %d: %s", status, strings.TrimSpace(raw))
	}
	if envelope.Code == 478 {
		return ComicChapter{}, errUAACaptchaRequired
	}
	var chapter uaaAPIComicChapter
	if len(envelope.Model) > 0 {
		decoder := json.NewDecoder(bytes.NewReader(envelope.Model))
		decoder.UseNumber()
		if err := decoder.Decode(&chapter); err != nil {
			return ComicChapter{}, err
		}
	}
	locked := envelope.Code != 0
	if locked && len(chapter.Images) > uaaAPIComicPreviewImageCount {
		// code 非 0 但图片数量超过预览上限，说明服务端实际给了完整内容，按可用处理
		locked = false
	}
	c.client.noteChapterRead()
	return ComicChapter{
		ComicID:        chapter.ComicID,
		ChapterID:      firstNonEmpty(chapter.ID, chapterID),
		Title:          chapter.Title,
		ChapterNo:      chapter.Sort,
		Images:         chapter.Images,
		OriginalImages: chapter.OriginalImages,
		Locked:         locked,
		Message:        envelope.message(),
	}, nil
}
