package backend

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strings"
	"time"

	"file-sync-system/crawler-worker-go/internal/adapter/uaa"
	"file-sync-system/crawler-worker-go/internal/browser"
	"file-sync-system/crawler-worker-go/internal/config"
	"file-sync-system/crawler-worker-go/internal/model"
)

type Client struct {
	baseURL    string
	workerID   string
	httpClient *http.Client
}

type APIResponse struct {
	Success bool            `json:"success"`
	Data    json.RawMessage `json:"data"`
	Message string          `json:"message"`
}

type TaskState struct {
	ID              any    `json:"id"`
	Status          string `json:"status"`
	Phase           string `json:"phase"`
	QueueToken      string `json:"queueToken"`
	ProgressPercent int    `json:"progressPercent"`
	TotalCount      int    `json:"totalCount"`
	SuccessCount    int    `json:"successCount"`
	FailedCount     int    `json:"failedCount"`
	CurrentURL      string `json:"currentUrl"`
	RetryCount      int    `json:"retryCount"`
}

type Progress struct {
	Phase           string `json:"phase"`
	ProgressPercent int    `json:"progressPercent"`
	WorkerID        string `json:"workerId"`
	Message         string `json:"message"`
	TotalCount      *int   `json:"totalCount,omitempty"`
	SuccessCount    *int   `json:"successCount,omitempty"`
	FailedCount     *int   `json:"failedCount,omitempty"`
	CurrentURL      string `json:"currentUrl,omitempty"`
}

func New(cfg config.Config) *Client {
	return &Client{
		baseURL:  strings.TrimRight(cfg.BackendBaseURL, "/"),
		workerID: cfg.ConsumerName,
		httpClient: &http.Client{
			Timeout: 60 * time.Second,
		},
	}
}

func (c *Client) GetTask(ctx context.Context, taskID string) (TaskState, bool, error) {
	var state TaskState
	ok, err := c.get(ctx, "/crawler/tasks/"+url.PathEscape(taskID), nil, &state)
	return state, ok, err
}

func (c *Client) Progress(ctx context.Context, taskID string, progress Progress) error {
	progress.ProgressPercent = clamp(progress.ProgressPercent, 0, 100)
	progress.WorkerID = c.workerID
	return c.post(ctx, "/crawler/internal/tasks/"+url.PathEscape(taskID)+"/progress", progress, nil)
}

func (c *Client) Complete(ctx context.Context, taskID string) error {
	return c.post(ctx, "/crawler/internal/tasks/"+url.PathEscape(taskID)+"/complete", nil, nil)
}

func (c *Client) Fail(ctx context.Context, taskID, message string) error {
	return c.post(ctx, "/crawler/internal/tasks/"+url.PathEscape(taskID)+"/fail", map[string]string{"message": message}, nil)
}

func (c *Client) SaveArticle(ctx context.Context, article model.Article) error {
	return c.post(ctx, "/crawler/internal/articles", article, nil)
}

func (c *Client) SaveArticleChapter(ctx context.Context, article model.Article, chapter model.Chapter) error {
	payload := map[string]any{
		"article": articleWithoutChapters(article),
		"chapter": chapter,
	}
	return c.post(ctx, "/crawler/internal/articles/chapters", payload, nil)
}

func (c *Client) ArticleSummary(ctx context.Context, siteCode, sourceID string) (uaa.ArticleSummary, error) {
	query := url.Values{"siteCode": {siteCode}}
	if sourceID != "" {
		query.Set("sourceId", sourceID)
	}
	var raw struct {
		Exists         bool              `json:"exists"`
		SourceID       string            `json:"sourceId"`
		WordCount      int               `json:"wordCount"`
		ContentHash    string            `json:"contentHash"`
		HasCoverBase64 bool              `json:"hasCoverBase64"`
		Chapters       []ExistingChapter `json:"chapters"`
		Metadata       map[string]any    `json:"metadata"`
	}
	if _, err := c.get(ctx, "/crawler/internal/articles/summary", query, &raw); err != nil {
		return uaa.ArticleSummary{}, err
	}
	summary := uaa.ArticleSummary{
		Exists:         raw.Exists,
		SourceID:       raw.SourceID,
		WordCount:      raw.WordCount,
		ContentHash:    raw.ContentHash,
		HasCoverBase64: raw.HasCoverBase64,
		Metadata:       raw.Metadata,
	}
	for _, chapter := range raw.Chapters {
		summary.Chapters = append(summary.Chapters, uaa.ExistingChapter{SourceID: chapter.SourceID, Title: chapter.Title})
	}
	return summary, nil
}

func (c *Client) SessionBundle(ctx context.Context, siteCode, profileID string) (browser.SessionBundle, error) {
	query := url.Values{"siteCode": {siteCode}}
	if profileID != "" {
		query.Set("profileId", profileID)
	}
	var raw struct {
		SiteCode       string `json:"siteCode"`
		ProfileID      string `json:"profileId"`
		UserAgent      string `json:"userAgent"`
		AcceptLanguage string `json:"acceptLanguage"`
		Timezone       string `json:"timezone"`
		Payload        struct {
			Cookies []browser.SessionCookie `json:"cookies"`
			Headers map[string]string       `json:"headers"`
		} `json:"payload"`
	}
	ok, err := c.get(ctx, "/crawler/internal/session-bundles/active", query, &raw)
	if err != nil || !ok {
		return browser.SessionBundle{}, err
	}
	return browser.SessionBundle{
		SiteCode:       raw.SiteCode,
		ProfileID:      raw.ProfileID,
		UserAgent:      raw.UserAgent,
		AcceptLanguage: raw.AcceptLanguage,
		Timezone:       raw.Timezone,
		Payload: browser.SessionPayload{
			Cookies: raw.Payload.Cookies,
			Headers: raw.Payload.Headers,
		},
	}, nil
}

func (c *Client) UpdateBrowserInstance(ctx context.Context, taskID, managerProfileID, status, lastCDPURL, lastError string) error {
	payload := map[string]any{
		"managerProfileId": managerProfileID,
		"status":           status,
		"lastCdpUrl":       lastCDPURL,
		"lastError":        lastError,
	}
	return c.post(ctx, "/crawler/internal/tasks/"+url.PathEscape(taskID)+"/browser-instance", payload, nil)
}

func (c *Client) Rules(ctx context.Context, ruleType string) ([]map[string]any, error) {
	var rules []map[string]any
	ok, err := c.get(ctx, "/crawler/internal/rules/"+url.PathEscape(ruleType), nil, &rules)
	if err != nil || !ok {
		return nil, err
	}
	return rules, nil
}

func (c *Client) get(ctx context.Context, path string, query url.Values, out any) (bool, error) {
	target := c.baseURL + path
	if len(query) > 0 {
		target += "?" + query.Encode()
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, target, nil)
	if err != nil {
		return false, err
	}
	return c.do(req, out)
}

func (c *Client) post(ctx context.Context, path string, payload any, out any) error {
	var body io.Reader
	if payload != nil {
		encoded, err := json.Marshal(payload)
		if err != nil {
			return err
		}
		body = bytes.NewReader(encoded)
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, c.baseURL+path, body)
	if err != nil {
		return err
	}
	req.Header.Set("Content-Type", "application/json")
	_, err = c.do(req, out)
	return err
}

func (c *Client) do(req *http.Request, out any) (bool, error) {
	resp, err := c.httpClient.Do(req)
	if err != nil {
		return false, err
	}
	defer resp.Body.Close()
	if resp.StatusCode >= 400 {
		body, _ := io.ReadAll(io.LimitReader(resp.Body, 2048))
		return false, fmt.Errorf("%s %s returned %d: %s", req.Method, req.URL.Path, resp.StatusCode, strings.TrimSpace(string(body)))
	}
	var api APIResponse
	if err := json.NewDecoder(resp.Body).Decode(&api); err != nil {
		return false, err
	}
	if !api.Success {
		if api.Message == "" {
			api.Message = "backend request failed"
		}
		return false, fmt.Errorf("%s", api.Message)
	}
	if out != nil && len(api.Data) > 0 && string(api.Data) != "null" {
		if err := json.Unmarshal(api.Data, out); err != nil {
			return true, err
		}
	}
	return true, nil
}

type ExistingChapter struct {
	SourceID string `json:"sourceId"`
	Title    string `json:"title"`
}

func articleWithoutChapters(article model.Article) model.Article {
	article.Chapters = nil
	return article
}

func clamp(value, minValue, maxValue int) int {
	if value < minValue {
		return minValue
	}
	if value > maxValue {
		return maxValue
	}
	return value
}
