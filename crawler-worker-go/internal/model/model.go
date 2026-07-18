package model

import (
	"encoding/json"
)

type Chapter struct {
	SourceID        string `json:"sourceId,omitempty"`
	ChapterNo       int    `json:"chapterNo"`
	Title           string `json:"title,omitempty"`
	ContentText     string `json:"contentText,omitempty"`
	ContentHTML     string `json:"contentHtml,omitempty"`
	ContentMarkdown string `json:"contentMarkdown,omitempty"`
	ContentHash     string `json:"contentHash,omitempty"`
	SourceURL       string `json:"sourceUrl,omitempty"`
}

type Article struct {
	SiteCode        string         `json:"siteCode"`
	SourceID        string         `json:"sourceId"`
	SourceURL       string         `json:"sourceUrl"`
	Title           string         `json:"title"`
	Author          string         `json:"author,omitempty"`
	Category        string         `json:"category,omitempty"`
	Intro           string         `json:"intro,omitempty"`
	CoverURL        string         `json:"coverUrl,omitempty"`
	CoverBase64     string         `json:"coverBase64,omitempty"`
	CoverMimeType   string         `json:"coverMimeType,omitempty"`
	CoverSizeBytes  int            `json:"coverSizeBytes,omitempty"`
	CoverHash       string         `json:"coverHash,omitempty"`
	Status          string         `json:"status,omitempty"`
	WordCount       int            `json:"wordCount,omitempty"`
	ContentText     string         `json:"contentText,omitempty"`
	ContentHTML     string         `json:"contentHtml,omitempty"`
	ContentMarkdown string         `json:"contentMarkdown,omitempty"`
	ContentHash     string         `json:"contentHash,omitempty"`
	SourceUpdatedAt string         `json:"sourceUpdatedAt,omitempty"`
	ForumID         string         `json:"forumId,omitempty"`
	ForumName       string         `json:"forumName,omitempty"`
	Metadata        map[string]any `json:"metadata,omitempty"`
	Tags            []string       `json:"tags,omitempty"`
	Chapters        []Chapter      `json:"chapters,omitempty"`
}

type DetailRef struct {
	SiteCode                 string      `json:"siteCode"`
	SourceID                 string      `json:"sourceId"`
	SourceURL                string      `json:"sourceUrl"`
	Title                    string      `json:"title,omitempty"`
	Author                   string      `json:"author,omitempty"`
	Category                 string      `json:"category,omitempty"`
	Status                   string      `json:"status,omitempty"`
	ForumID                  string      `json:"forumId,omitempty"`
	ForumName                string      `json:"forumName,omitempty"`
	Tags                     []string    `json:"tags,omitempty"`
	Intro                    string      `json:"intro,omitempty"`
	SourceUpdatedAt          string      `json:"sourceUpdatedAt,omitempty"`
	SourceUpdatedText        string      `json:"sourceUpdatedText,omitempty"`
	SourceUpdatedKind        string      `json:"sourceUpdatedKind,omitempty"`
	SourceLatestChapterTitle string      `json:"sourceLatestChapterTitle,omitempty"`
	ChapterRefs              []DetailRef `json:"chapterRefs,omitempty"`
	ChapterNo                int         `json:"chapterNo,omitempty"`
	ChapterTitle             string      `json:"chapterTitle,omitempty"`
	SeriesTitle              string      `json:"seriesTitle,omitempty"`
	SeriesKey                string      `json:"seriesKey,omitempty"`
}

func (d *DetailRef) UnmarshalJSON(data []byte) error {
	type alias DetailRef
	var value alias
	if err := json.Unmarshal(data, &value); err != nil {
		return err
	}
	var raw map[string]json.RawMessage
	if err := json.Unmarshal(data, &raw); err != nil {
		return err
	}
	assignString(raw, &value.SiteCode, "site_code")
	assignString(raw, &value.SourceID, "source_id")
	assignString(raw, &value.SourceURL, "source_url")
	assignString(raw, &value.ForumID, "forum_id")
	assignString(raw, &value.ForumName, "forum_name")
	assignString(raw, &value.SourceUpdatedAt, "source_updated_at")
	assignString(raw, &value.SourceUpdatedText, "source_updated_text")
	assignString(raw, &value.SourceUpdatedKind, "source_updated_kind")
	assignString(raw, &value.SourceLatestChapterTitle, "source_latest_chapter_title")
	assignString(raw, &value.ChapterTitle, "chapter_title")
	assignString(raw, &value.SeriesTitle, "series_title")
	assignString(raw, &value.SeriesKey, "series_key")
	assignInt(raw, &value.ChapterNo, "chapter_no")
	if len(value.ChapterRefs) == 0 {
		var refs []DetailRef
		if err := assign(raw, &refs, "chapter_refs"); err == nil && len(refs) > 0 {
			value.ChapterRefs = refs
		}
	}
	*d = DetailRef(value)
	return nil
}

func assignString(raw map[string]json.RawMessage, target *string, keys ...string) {
	if *target != "" {
		return
	}
	_ = assign(raw, target, keys...)
}

func assignInt(raw map[string]json.RawMessage, target *int, keys ...string) {
	if *target != 0 {
		return
	}
	_ = assign(raw, target, keys...)
}

func assign(raw map[string]json.RawMessage, target any, keys ...string) error {
	for _, key := range keys {
		value, ok := raw[key]
		if !ok {
			continue
		}
		return json.Unmarshal(value, target)
	}
	return nil
}
