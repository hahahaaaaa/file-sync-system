package main

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strconv"
	"time"
)

// 本文件封装 backend 已有的只读/内部写接口，清理工具不直连数据库。
//
//	GET  /api/novels?siteCode=&page=&size=
//	GET  /api/novels/{id}?includeContent=true
//	GET  /api/novels/{id}/chapters
//	POST /api/crawler/internal/articles
type apiClient struct {
	baseURL string
	http    *http.Client
}

func newAPIClient(baseURL string, timeout time.Duration) *apiClient {
	return &apiClient{
		baseURL: baseURL,
		http: &http.Client{
			Timeout: timeout,
		},
	}
}

type envelope struct {
	Success bool            `json:"success"`
	Message string          `json:"message"`
	Data    json.RawMessage `json:"data"`
}

type articleSummary struct {
	ID        int64  `json:"id"`
	SiteCode  string `json:"siteCode"`
	SourceID  string `json:"sourceId"`
	SourceURL string `json:"sourceUrl"`
	ForumID   string `json:"forumId"`
	ForumName string `json:"forumName"`
	Title     string `json:"title"`
	Author    string `json:"author"`
	WordCount int    `json:"wordCount"`
}

type articleDetail struct {
	ID              int64    `json:"id"`
	SiteCode        string   `json:"siteCode"`
	SourceID        string   `json:"sourceId"`
	SourceURL       string   `json:"sourceUrl"`
	ForumID         string   `json:"forumId"`
	ForumName       string   `json:"forumName"`
	Title           string   `json:"title"`
	Author          string   `json:"author"`
	Category        string   `json:"category"`
	Intro           string   `json:"intro"`
	CoverURL        string   `json:"coverUrl"`
	Status          string   `json:"status"`
	WordCount       int      `json:"wordCount"`
	PornRate        *float64 `json:"pornRate"`
	ChapterCount    int      `json:"chapterCount"`
	ContentText     string   `json:"contentText"`
	MetadataJSON    string   `json:"metadataJson"`
	Tags            []string `json:"tags"`
	SourceUpdatedAt string   `json:"sourceUpdatedAt"`
}

type chapterSummary struct {
	ID          int64  `json:"id"`
	ArticleID   int64  `json:"articleId"`
	SourceID    string `json:"sourceId"`
	ChapterNo   int    `json:"chapterNo"`
	Title       string `json:"title"`
	ContentHash string `json:"contentHash"`
	SourceURL   string `json:"sourceUrl"`
}

func (c *apiClient) getJSON(ctx context.Context, path string, query url.Values, out any) error {
	target := c.baseURL + path
	if len(query) > 0 {
		target += "?" + query.Encode()
	}
	request, err := http.NewRequestWithContext(ctx, http.MethodGet, target, nil)
	if err != nil {
		return err
	}
	response, err := c.http.Do(request)
	if err != nil {
		return err
	}
	defer response.Body.Close()
	body, err := io.ReadAll(response.Body)
	if err != nil {
		return err
	}
	if response.StatusCode >= 400 {
		return fmt.Errorf("GET %s -> %d: %s", path, response.StatusCode, truncateText(string(body), 200))
	}
	var wrapper envelope
	if err := json.Unmarshal(body, &wrapper); err != nil {
		return fmt.Errorf("GET %s 解析失败: %w", path, err)
	}
	if !wrapper.Success {
		return fmt.Errorf("GET %s 失败: %s", path, wrapper.Message)
	}
	if out == nil {
		return nil
	}
	return json.Unmarshal(wrapper.Data, out)
}

func (c *apiClient) deleteJSON(ctx context.Context, path string) error {
	request, err := http.NewRequestWithContext(ctx, http.MethodDelete, c.baseURL+path, nil)
	if err != nil {
		return err
	}
	response, err := c.http.Do(request)
	if err != nil {
		return err
	}
	defer response.Body.Close()
	responseBody, err := io.ReadAll(response.Body)
	if err != nil {
		return err
	}
	if response.StatusCode >= 400 {
		return fmt.Errorf("DELETE %s -> %d: %s", path, response.StatusCode, truncateText(string(responseBody), 300))
	}
	var wrapper envelope
	if err := json.Unmarshal(responseBody, &wrapper); err != nil {
		return fmt.Errorf("DELETE %s 解析失败: %w", path, err)
	}
	if !wrapper.Success {
		return fmt.Errorf("DELETE %s 失败: %s", path, wrapper.Message)
	}
	return nil
}

func (c *apiClient) postJSON(ctx context.Context, path string, payload any) error {
	body, err := json.Marshal(payload)
	if err != nil {
		return err
	}
	request, err := http.NewRequestWithContext(ctx, http.MethodPost, c.baseURL+path, bytes.NewReader(body))
	if err != nil {
		return err
	}
	request.Header.Set("Content-Type", "application/json; charset=utf-8")
	response, err := c.http.Do(request)
	if err != nil {
		return err
	}
	defer response.Body.Close()
	responseBody, err := io.ReadAll(response.Body)
	if err != nil {
		return err
	}
	if response.StatusCode >= 400 {
		return fmt.Errorf("POST %s -> %d: %s", path, response.StatusCode, truncateText(string(responseBody), 300))
	}
	var wrapper envelope
	if err := json.Unmarshal(responseBody, &wrapper); err != nil {
		return fmt.Errorf("POST %s 解析失败: %w", path, err)
	}
	if !wrapper.Success {
		return fmt.Errorf("POST %s 失败: %s", path, wrapper.Message)
	}
	return nil
}

func (c *apiClient) listArticles(ctx context.Context, siteCode string, page, size int) ([]articleSummary, int64, error) {
	var data struct {
		Content []articleSummary `json:"content"`
		Total   int64            `json:"totalElements"`
	}
	query := url.Values{}
	query.Set("siteCode", siteCode)
	query.Set("page", strconv.Itoa(page))
	query.Set("size", strconv.Itoa(size))
	if err := c.getJSON(ctx, "/novels", query, &data); err != nil {
		return nil, 0, err
	}
	return data.Content, data.Total, nil
}

func (c *apiClient) getArticle(ctx context.Context, id int64) (articleDetail, error) {
	var detail articleDetail
	query := url.Values{}
	query.Set("includeContent", "true")
	if err := c.getJSON(ctx, fmt.Sprintf("/novels/%d", id), query, &detail); err != nil {
		return articleDetail{}, err
	}
	return detail, nil
}

func (c *apiClient) getChapters(ctx context.Context, id int64) ([]chapterSummary, error) {
	var chapters []chapterSummary
	if err := c.getJSON(ctx, fmt.Sprintf("/novels/%d/chapters", id), nil, &chapters); err != nil {
		return nil, err
	}
	return chapters, nil
}

// getChapterContent 取单章正文，仅用于「写回前备份」，保证可回滚。
func (c *apiClient) getChapterContent(ctx context.Context, articleID, chapterID int64) (string, error) {
	var detail struct {
		ContentText string `json:"contentText"`
	}
	path := fmt.Sprintf("/novels/%d/chapters/%d", articleID, chapterID)
	if err := c.getJSON(ctx, path, nil, &detail); err != nil {
		return "", err
	}
	return detail.ContentText, nil
}

func truncateText(value string, limit int) string {
	runes := []rune(value)
	if len(runes) <= limit {
		return value
	}
	return string(runes[:limit]) + "…"
}
