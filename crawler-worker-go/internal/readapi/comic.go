package readapi

import (
	"context"
	"errors"
	"net/http"
	"strings"
	"time"

	"file-sync-system/crawler-worker-go/internal/adapter/uaa"
)

// 漫画只读接口：与小说阅读接口同构，复用同一账号池、线路池与超时预算。
// 查询与目录不扣额度，取整话与小说共享每日章节额度。

func (s *Server) handleComicSearch(w http.ResponseWriter, r *http.Request) {
	var body readRequest
	if !s.prepare(w, r, &body) {
		return
	}
	// 搜索必须同时带 page + size，否则服务端直接 HTTP 500
	page := body.Page
	if page <= 0 {
		page = 1
	}
	size := body.Size
	if size <= 0 {
		size = 20
	}
	s.withAccount(r.Context(), body.AccountID, body, w, func(ctx context.Context, client *uaa.ReadClient, account uaa.ReadAccount, defaults uaa.ReadDefaults) {
		result, err := client.ComicSearch(ctx, body.Keyword, page, size)
		if err != nil {
			s.fail(ctx, w, account, err, "comic-search")
			return
		}
		items := make([]map[string]any, 0, len(result.Items))
		coverCtx, cancel := context.WithTimeout(ctx, 8*time.Second)
		defer cancel()
		for _, item := range result.Items {
			items = append(items, map[string]any{
				"comicId":       item.NovelID,
				"title":         item.Title,
				"author":        item.Author,
				"category":      item.Category,
				"coverUrl":      client.ComicCover(coverCtx, item),
				"intro":         item.Intro,
				"latestChapter": item.LatestChapter,
			})
		}
		writeJSON(w, http.StatusOK, map[string]any{
			"ok":          true,
			"currentPage": result.CurrentPage,
			"pageSize":    result.PageSize,
			"totalCount":  result.TotalCount,
			"totalPage":   result.TotalPage,
			"items":       items,
		})
	})
}

func (s *Server) handleComicCatalog(w http.ResponseWriter, r *http.Request) {
	var body readRequest
	if !s.prepare(w, r, &body) {
		return
	}
	// 兼容两种入参命名：后端统一用 novelId 传 comicId，也接受 comicId
	comicID := firstNonEmptyString(strings.TrimSpace(body.NovelID), strings.TrimSpace(body.ComicID))
	if comicID == "" {
		writeError(w, http.StatusBadRequest, "comicId 不能为空")
		return
	}
	s.withAccount(r.Context(), body.AccountID, body, w, func(ctx context.Context, client *uaa.ReadClient, account uaa.ReadAccount, defaults uaa.ReadDefaults) {
		catalog, err := client.ComicCatalog(ctx, comicID)
		if err != nil {
			s.fail(ctx, w, account, err, "comic-catalog")
			return
		}
		chapters := make([]map[string]any, 0, len(catalog.Chapters))
		for _, chapter := range catalog.Chapters {
			chapters = append(chapters, map[string]any{
				"chapterId": chapter.ChapterID,
				"title":     chapter.Title,
				"chapterNo": chapter.ChapterNo,
			})
		}
		writeJSON(w, http.StatusOK, map[string]any{
			"ok":        true,
			"comicId":   catalog.NovelID,
			"title":     catalog.Title,
			"author":    catalog.Author,
			"intro":     catalog.Intro,
			"coverUrl":  catalog.CoverURL,
			"category":  catalog.Category,
			"status":    catalog.Status,
			"chapters":  chapters,
			"imageMode": true,
		})
	})
}

func (s *Server) handleComicChapter(w http.ResponseWriter, r *http.Request) {
	var body readRequest
	if !s.prepare(w, r, &body) {
		return
	}
	if strings.TrimSpace(body.ChapterID) == "" {
		writeError(w, http.StatusBadRequest, "chapterId 不能为空")
		return
	}
	s.withAccounts(r.Context(), body.AccountID, body, w, true, func(ctx context.Context, client *uaa.ReadClient, account uaa.ReadAccount, defaults uaa.ReadDefaults) error {
		reserved, err := s.reserveReadChapter(ctx, account)
		if err != nil {
			return err
		}
		chapter, err := client.ComicChapter(ctx, body.ChapterID)
		if uaa.IsCaptchaRequired(err) {
			s.reportCaptcha(ctx, account, err)
			return errors.Join(errRetryNextAccount, err)
		}
		if reserved && (err != nil || chapter.Locked || len(chapter.Images) == 0) {
			s.releaseQuota(ctx, account)
		}
		if err != nil {
			s.fail(ctx, w, account, err, "comic-chapter")
			return nil
		}
		// 锁定态只返回预览图，交给后端写锁定标记、不下载完整内容
		s.report(ctx, account, "SUCCESS", "", "")
		writeJSON(w, http.StatusOK, map[string]any{
			"ok":             true,
			"comicId":        chapter.ComicID,
			"chapterId":      chapter.ChapterID,
			"title":          chapter.Title,
			"chapterNo":      chapter.ChapterNo,
			"images":         chapter.Images,
			"originalImages": chapter.OriginalImages,
			"locked":         chapter.Locked,
			"message":        chapter.Message,
		})
		return nil
	})
}
