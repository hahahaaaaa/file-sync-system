package pixiv

import (
	"encoding/json"
	"fmt"
	"strconv"
	"strings"

	"file-sync-system/crawler-worker-go/internal/timeutil"
)

type envelope struct {
	Error   bool            `json:"error"`
	Message string          `json:"message"`
	Body    json.RawMessage `json:"body"`
}

type novelItem struct {
	ID          string
	Title       string
	Author      string
	Tags        []string
	CoverURL    string
	SeriesID    string
	SeriesTitle string
	SeriesOrder int
	XRestrict   int
	Language    string
	CreateDate  string
	WordCount   int
}

type novelDetail struct {
	Embedded    map[string]any
	ID          string
	Title       string
	Author      string
	Content     string
	Description string
	CoverURL    string
	XRestrict   int
	Language    string
	Tags        []string
	Genre       string
	UploadDate  string
	SeriesID    string
	SeriesTitle string
	SeriesOrder int
	WordCount   int
}

func parseEnvelope(data []byte) (envelope, error) {
	var env envelope
	if err := json.Unmarshal(data, &env); err != nil {
		return env, fmt.Errorf("Pixiv 响应解析失败: %w", err)
	}
	if env.Error || strings.Contains(strings.ToLower(env.Message), "login") {
		lowered := strings.ToLower(env.Message)
		if strings.Contains(lowered, "r-18") || strings.Contains(lowered, "r18") {
			return env, ErrR18Disabled
		}
		return env, fmt.Errorf("%w: %s", ErrLoginRequired, env.Message)
	}
	return env, nil
}

// parseNovelList 解析列表响应：items、搜索接口的分页数 lastPage、以及 new 接口的游标 lastId。
func parseNovelList(data []byte) ([]novelItem, int, string, error) {
	env, err := parseEnvelope(data)
	if err != nil {
		return nil, 0, "", err
	}
	var root any
	if len(env.Body) > 0 {
		_ = json.Unmarshal(env.Body, &root)
	}
	items := collectNovels(root)
	lastPage := collectLastPage(root)
	lastID := collectLastID(root)
	return items, lastPage, lastID, nil
}

func collectNovels(node any) []novelItem {
	var result []novelItem
	var walk func(any)
	walk = func(value any) {
		switch typed := value.(type) {
		case map[string]any:
			if item, ok := novelFromMap(typed); ok {
				result = append(result, item)
				return
			}
			for _, child := range typed {
				walk(child)
			}
		case []any:
			for _, child := range typed {
				walk(child)
			}
		}
	}
	walk(node)
	return result
}

func novelFromMap(raw map[string]any) (novelItem, bool) {
	id := stringAny(raw["id"])
	title := stringAny(raw["title"])
	if !isNumericID(id) || title == "" {
		return novelItem{}, false
	}
	xRestrict, hasRestrict := intAny(raw["xRestrict"])
	if !hasRestrict {
		xRestrict, _ = intAny(raw["x_restrict"])
	}
	language := stringAny(raw["language"])
	if !hasRestrict && language == "" {
		return novelItem{}, false
	}
	return novelItem{
		ID:          id,
		Title:       title,
		Author:      firstString(raw["userName"], raw["user_name"]),
		Tags:        tagsAny(firstAny(raw["tags"], raw["tag_a"])),
		CoverURL:    firstString(raw["url"], raw["coverUrl"]),
		SeriesID:    normalizeSeriesID(firstString(raw["seriesId"], raw["series_id"])),
		SeriesTitle: firstString(raw["seriesTitle"], raw["series_title"]),
		SeriesOrder: intAnyDefault(raw["seriesContentOrder"], raw["series_order"], 0),
		XRestrict:   xRestrict,
		Language:    language,
		CreateDate:  firstString(raw["createDate"], raw["create_date"], raw["updateDate"]),
		WordCount:   intAnyDefault(raw["wordCount"], raw["word_count"], 0),
	}, true
}

func collectLastPage(node any) int {
	last := 1
	var walk func(any)
	walk = func(value any) {
		switch typed := value.(type) {
		case map[string]any:
			for key, child := range typed {
				if key == "lastPage" || key == "last_page" {
					if number, ok := intAny(child); ok && number > last {
						last = number
					}
				}
				walk(child)
			}
		case []any:
			for _, child := range typed {
				walk(child)
			}
		}
	}
	walk(node)
	return last
}

// collectLastID 取 /ajax/novel/new 的游标（body.lastId）。只在浅层找，
// 避免把作品对象里的同名字段误当成游标。
func collectLastID(node any) string {
	var find func(any, int) string
	find = func(value any, depth int) string {
		if depth > 3 {
			return ""
		}
		switch typed := value.(type) {
		case map[string]any:
			for _, key := range []string{"lastId", "last_id"} {
				if raw, ok := typed[key]; ok {
					if text := stringAny(raw); text != "" {
						return text
					}
				}
			}
			for _, child := range typed {
				if found := find(child, depth+1); found != "" {
					return found
				}
			}
		case []any:
			for _, child := range typed {
				if found := find(child, depth+1); found != "" {
					return found
				}
			}
		}
		return ""
	}
	return find(node, 0)
}

func parseNovelDetail(id string, data []byte) (novelDetail, error) {
	env, err := parseEnvelope(data)
	if err != nil {
		return novelDetail{}, err
	}
	var root map[string]any
	if err := json.Unmarshal(env.Body, &root); err != nil {
		return novelDetail{}, fmt.Errorf("Pixiv 详情解析失败: %w", err)
	}
	detail := novelDetail{
		ID:          id,
		Title:       stringAny(root["title"]),
		Author:      stringAny(root["userName"]),
		Content:     stringAny(root["content"]),
		Description: stringAny(root["description"]),
		CoverURL:    stringAny(root["coverUrl"]),
		Language:    stringAny(root["language"]),
		Genre:       stringAny(root["genre"]),
		UploadDate:  firstString(root["uploadDate"], root["createDate"]),
		WordCount:   intAnyDefault(root["characterCount"], root["wordCount"], 0),
		Tags:        tagsAny(root["tags"]),
	}
	detail.Embedded, _ = root["textEmbeddedImages"].(map[string]any)
	detail.XRestrict, _ = intAny(root["xRestrict"])
	if nav, ok := root["seriesNavData"].(map[string]any); ok {
		detail.SeriesID = stringAny(nav["seriesId"])
		detail.SeriesTitle = stringAny(nav["title"])
		detail.SeriesOrder = intAnyDefault(nav["order"], 0)
	}
	return detail, nil
}

func tagsAny(value any) []string {
	switch typed := value.(type) {
	case []any:
		result := make([]string, 0, len(typed))
		for _, item := range typed {
			switch tag := item.(type) {
			case string:
				result = append(result, tag)
			case map[string]any:
				if text := stringAny(tag["tag"]); text != "" {
					result = append(result, text)
				}
			}
		}
		return result
	case map[string]any:
		return tagsAny(typed["tags"])
	}
	return nil
}

func stringAny(value any) string {
	switch typed := value.(type) {
	case string:
		return strings.TrimSpace(typed)
	case json.Number:
		return typed.String()
	case float64:
		return strconv.FormatInt(int64(typed), 10)
	case int:
		return strconv.Itoa(typed)
	case int64:
		return strconv.FormatInt(typed, 10)
	default:
		return ""
	}
}

func firstString(values ...any) string {
	for _, value := range values {
		if text := stringAny(value); text != "" {
			return text
		}
	}
	return ""
}

func firstNonEmptySlice(values ...[]string) []string {
	for _, value := range values {
		if len(value) > 0 {
			return value
		}
	}
	return nil
}

func normalizeSeriesID(value string) string {
	text := strings.TrimSpace(value)
	if text == "" || text == "0" || text == "series-0" {
		return ""
	}
	return text
}

func firstAny(values ...any) any {
	for _, value := range values {
		if value == nil {
			continue
		}
		if text := stringAny(value); text != "" {
			return value
		}
		switch value.(type) {
		case []any, map[string]any:
			return value
		}
	}
	return nil
}

func intAny(value any) (int, bool) {
	switch typed := value.(type) {
	case int:
		return typed, true
	case int64:
		return int(typed), true
	case float64:
		return int(typed), true
	case json.Number:
		number, err := typed.Int64()
		return int(number), err == nil
	case string:
		number, err := strconv.Atoi(strings.TrimSpace(typed))
		return number, err == nil
	default:
		return 0, false
	}
}

func intAnyDefault(values ...any) int {
	type pair struct {
		value any
		def   int
	}
	// 最后一个参数是默认值
	def := 0
	if len(values) > 0 {
		if number, ok := values[len(values)-1].(int); ok {
			def = number
			values = values[:len(values)-1]
		}
	}
	for _, value := range values {
		if number, ok := intAny(value); ok {
			return number
		}
	}
	return def
}

func parsePixivTime(value string) string {
	return timeutil.ParsePixivTime(value)
}
