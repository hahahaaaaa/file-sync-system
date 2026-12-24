package model

import (
	"encoding/json"
)

type Chapter struct {
	SourceID        string `json:"sourceId,omitempty"`
	ChapterNo       int    `json:"chapterNo"`
	SourceSeq       int    `json:"sourceSeq,omitempty"`
	Title           string `json:"title,omitempty"`
	ContentText     string `json:"contentText,omitempty"`
	ContentHTML     string `json:"contentHtml,omitempty"`
	ContentMarkdown string `json:"contentMarkdown,omitempty"`
	ContentHash     string `json:"contentHash,omitempty"`
	SourceURL       string `json:"sourceUrl,omitempty"`
	// ContentType 为空视为 novel；comic 时正文是 Images，后端负责上传对象存储并写 object key。
	ContentType string `json:"contentType,omitempty"`
	// Images 按页码（漫画）或正文 [插图] 出现顺序（小说）从 1 编号。
	Images []ChapterImage `json:"images,omitempty"`
	// PornRate 肉量百分比（0-100）。
	PornRate float64 `json:"pornRate,omitempty"`
	// 分卷信息（UAA 目录的 type=2 节点）。没有分卷的站点保持为空。
	// VolumeSourceID 是卷节点在源站的 id，VolumeNo 是按目录顺序的卷序号（从 1 开始）。
	VolumeSourceID string `json:"volumeSourceId,omitempty"`
	VolumeNo       int    `json:"volumeNo,omitempty"`
	VolumeTitle    string `json:"volumeTitle,omitempty"`
}

// ChapterImage 是漫画单张图片：worker 只负责下载，落库（silo + object key）由后端完成。
type ChapterImage struct {
	Order     int    `json:"order"`
	SourceURL string `json:"sourceUrl,omitempty"`
	Mime      string `json:"mime,omitempty"`
	SHA256    string `json:"sha256,omitempty"`
	Base64    string `json:"base64"`
}

type Article struct {
	SiteCode       string `json:"siteCode"`
	SourceID       string `json:"sourceId"`
	SourceURL      string `json:"sourceUrl"`
	Title          string `json:"title"`
	Author         string `json:"author,omitempty"`
	Category       string `json:"category,omitempty"`
	Intro          string `json:"intro,omitempty"`
	CoverURL       string `json:"coverUrl,omitempty"`
	CoverBase64    string `json:"coverBase64,omitempty"`
	CoverMimeType  string `json:"coverMimeType,omitempty"`
	CoverSizeBytes int    `json:"coverSizeBytes,omitempty"`
	CoverHash      string `json:"coverHash,omitempty"`
	Status         string `json:"status,omitempty"`
	WordCount      int    `json:"wordCount,omitempty"`
	// PornRate 肉量百分比（0-100）。
	PornRate        float64        `json:"pornRate,omitempty"`
	ContentText     string         `json:"contentText,omitempty"`
	ContentHTML     string         `json:"contentHtml,omitempty"`
	ContentMarkdown string         `json:"contentMarkdown,omitempty"`
	ContentHash     string         `json:"contentHash,omitempty"`
	// ContentType novel / comic；漫画作品在抓第一话时即落 comic。
	ContentType     string         `json:"contentType,omitempty"`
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
	// GroupedByTitle 表示这个系列是「同书名同作者的多帖」按发帖顺序并起来的，
	// 章号一律按合并后的顺序重排（帖子内部分章也算），不再沿用帖子的章号。
	GroupedByTitle bool `json:"groupedByTitle,omitempty"`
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

// Metadata 是站点适配器的静态信息，放在 model 包避免 adapter 与具体适配器互相 import。
type Metadata struct {
	Code            string
	AllowedDomains  []string
	NormalSelectors []string
}

// CrossSiteDuplicate 表示同书名同作者已存在于另一个站点，worker 用它跳过重复抓取。
type CrossSiteDuplicate struct {
	Exists   bool
	ID       int64
	SiteCode string
	SourceID string
	Title    string
	Author   string
	Matches  []CrossSiteMatch
}

type CrossSiteMatch struct {
	ID       int64
	SiteCode string
	SourceID string
	Title    string
	Author   string
	Chapters []CrossSiteChapter
}

type CrossSiteChapter struct {
	ChapterNo   int
	Title       string
	ContentHash string
}

// SiteAccount 是后端「站点账户」的配置，worker 任务开始时读取，用于登录和会员章节。
type SiteAccount struct {
	Exists         bool
	SiteCode       string
	BaseURL        string
	BackupURL      string
	LoginName      string
	Password       string
	MemberChapters bool
	Enabled        bool
}

// AccountPool 是 worker 内部接口返回的账号池 + 域名池。
// 需求 3.1 起：账号按「是否会员」自动分成两个池，一个任务同时持有两套。
type AccountPool struct {
	SiteCode string
	Adapter  string
	// GuestMode 是站点级游客模式（不登录、随机 viewId），与账户是否为会员无关。
	GuestMode bool
	// Accounts 是全部可用账号（免费 + 会员，按优先级），保留给只关心「有没有号」的场景。
	Accounts []AccountItem
	// FreeAccounts / MemberAccounts 是按会员状态分好的两个池：免费章节用免费账户取，会员章节用会员账户取。
	FreeAccounts   []AccountItem
	MemberAccounts []AccountItem
	Unavailable    []AccountUnavailable
	Domains        map[string][]DomainItem
	Config         SiteTypeConfig
}

type AccountItem struct {
	ID             int64
	Label          string
	LoginName      string
	Password       string
	Priority       int
	Status         string
	MemberChapters bool
	// Member 表示这个账号当前是否会员（后端按 UAA user/info 的 isVip 自动判定）。
	Member bool
	// 每日章节正文额度：<=0 表示不限（不限账户不计数、不发 reserve）
	DailyChapterLimit int
	TodayUsed         int
	TodayRemaining    int // -1 表示不限
	// CaptchaRequired 表示该账户撞过 478 且还没人工提交图形验证码：自动采集先跳过它。
	CaptchaRequired bool
}

type AccountUnavailable struct {
	ID            int64
	Label         string
	Status        string
	CooldownUntil string
	Reason        string
}

type DomainItem struct {
	URL      string
	Kind     string
	Priority int
}

type SiteTypeConfig struct {
	FailureThreshold     int
	CooldownMinutes      int
	QuotaCooldownMinutes int
}
