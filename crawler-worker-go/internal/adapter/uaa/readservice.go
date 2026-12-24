package uaa

import (
	"context"
	"errors"
	"fmt"
	"log"
	"net/url"
	"strconv"
	"strings"

	"file-sync-system/crawler-worker-go/internal/model"
)

// ReadDefaults 是阅读链路需要的 UAA 配置；账号密码由调用方按 accountId 选定后传入。
// 与采集链路的区别：阅读始终 memberChapters=true（除站点配置为游客模式），不睡眠、不重试长循环。
type ReadDefaults struct {
	Enabled        bool
	Bootstrap      string
	ViewIDNovels   string
	Proxy          string
	MemberChapters bool
}

// ReadAccount 是站点账户池里被选中的那个账号。
type ReadAccount struct {
	ID        int64
	Label     string
	LoginName string
	Password  string
	// Member 表示该账号当前是否会员：会员章只有会员号能取到正文，免费号只会拿到占位内容。
	Member bool
	// DailyChapterLimit <=0 表示不限（不限不计数）
	DailyChapterLimit int
	// TodayRemaining 是今日剩余章节额度；不限的账户为 -1。
	TodayRemaining int
}

// ReadClient 是阅读链路对 App 接口的薄封装：只复用现有 uaaAPIClient，不改抓取主路径。
// 注意每个 account 保持一个常驻实例，viewId 池/usedViewIDs 才能在阅读内部复用（见方案 §6.3）。
type ReadClient struct {
	client *uaaAPIClient
}

// ReadBookItem 是在线书架列表项。
type ReadBookItem struct {
	NovelID       string
	Title         string
	Author        string
	Category      string
	CoverURL      string
	Intro         string
	LatestChapter string
	PornRate      float64
	Finished      bool
}

// ReadSearchPage 是在线书架搜索结果。
type ReadSearchPage struct {
	Items       []ReadBookItem
	CurrentPage int
	PageSize    int
	TotalCount  int
	TotalPage   int
}

// ReadCatalogChapter 是目录里的一章（还没有正文）。
type ReadCatalogChapter struct {
	ChapterID string
	Title     string
	ChapterNo int
}

// ReadCatalog 是书目元数据 + 完整目录。
type ReadCatalog struct {
	NovelID  string
	Title    string
	Author   string
	Intro    string
	CoverURL string
	Category string
	Status   string
	PornRate float64
	// DeclaredWordCount 是 UAA 标注的全本字数，只做展示，不写入 novel_article.word_count。
	DeclaredWordCount int
	Chapters          []ReadCatalogChapter
}

// ReadChapter 是单章正文。
type ReadChapter struct {
	NovelID   string
	ChapterID string
	Title     string
	ChapterNo int
	PornRate  float64
	Lines     []string
}

// ReadIntro 是书目简介。在线书架卡片的封面与肉量只有 intro 有真实值：
// 列表接口的 cover 指向 www.uaa.com（被 Cloudflare 挡），pornRate 恒为 0。
type ReadIntro struct {
	NovelID           string
	Title             string
	Author            string
	CoverURL          string
	Category          string
	Status            string
	PornRate          float64
	DeclaredWordCount int
}

// ReadUserInfo 是账号会员信息（report.md §14.8：会员有效期在 user/info 的 authTime）。
type ReadUserInfo struct {
	UserID         string
	NickName       string
	IsVip          bool
	AuthTime       string // 会员到期时间，UTC ISO8601，如 2026-12-07T00:00:00.000+00:00
	AuthTimeFormat string // UAA 给出的显示值，如 2026-12-07 00:00:00
	RoleNames      string
	VipLevel       int
	NobleLevel     int
	NobleTime      string
	// ExtraCollectCount 是付费会员的收藏上限加成，用于页面展示"会员权益"。
	ExtraCollectCount int
}

// NewReadClient 复用 newUAAClient 构造一个常驻阅读客户端。
func NewReadClient(ctx context.Context, defaults ReadDefaults, account ReadAccount) (*ReadClient, error) {
	if !defaults.Enabled {
		return nil, errors.New("UAA App 接口未启用（CRAWLER_UAA_API_ENABLED=false）")
	}
	request := map[string]any{
		"_uaa_api_enabled":       true,
		"_uaa_api_login":         account.LoginName,
		"_uaa_api_password":      account.Password,
		"_uaa_member_chapters":   defaults.MemberChapters,
		"_uaa_api_bootstrap":     defaults.Bootstrap,
		"_uaa_api_viewid_novels": defaults.ViewIDNovels,
		"_uaa_proxy":             defaults.Proxy,
	}
	client, err := newUAAClient(ctx, request)
	if err != nil {
		return nil, err
	}
	if client == nil {
		return nil, errors.New("UAA App 接口未启用")
	}
	return &ReadClient{client: client}, nil
}

// Search 搜索/浏览在线书架。
func (c *ReadClient) Search(ctx context.Context, keyword string, page, size int) (ReadSearchPage, error) {
	query := url.Values{}
	query.Set("keyword", strings.TrimSpace(keyword))
	query.Set("page", strconv.Itoa(readPageNumber(page)))
	query.Set("size", strconv.Itoa(readPageSize(size)))
	query.Set("orderType", strconv.Itoa(uaaAPIListOrderLatestUpdate))

	result, err := c.client.searchNovels(ctx, query)
	if err != nil {
		return ReadSearchPage{}, err
	}
	items := make([]ReadBookItem, 0, len(result.Data))
	for _, raw := range result.Data {
		item := ReadBookItem{
			NovelID:       anyString(raw["id"]),
			Title:         anyString(raw["title"]),
			Author:        anyString(raw["authors"]),
			Category:      anyString(raw["categories"]),
			CoverURL:      readCoverURL(anyFirstString(raw["cover"])),
			Intro:         firstNonEmpty(anyString(raw["brief"]), anyString(raw["description"])),
			LatestChapter: anyString(raw["latestUpdate"]),
			PornRate:      pornRatePercent(readFloat(raw["pornRate"])),
		}
		finished := strings.ToLower(anyString(raw["finished"]))
		item.Finished = finished == "1" || finished == "true"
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

// Catalog 拉取书目元数据 + 完整目录。
func (c *ReadClient) Catalog(ctx context.Context, novelID string) (ReadCatalog, error) {
	intro, err := c.client.intro(ctx, novelID)
	if err != nil {
		return ReadCatalog{}, err
	}
	refs, err := c.client.chapters(ctx, novelID)
	if err != nil {
		return ReadCatalog{}, err
	}
	chapters := make([]ReadCatalogChapter, 0, len(refs))
	for index, ref := range refs {
		if strings.TrimSpace(ref.ID) == "" {
			continue
		}
		chapterNo := ref.Sort
		if chapterNo <= 0 {
			chapterNo = index + 1
		}
		chapters = append(chapters, ReadCatalogChapter{
			ChapterID: ref.ID,
			Title:     firstNonEmpty(ref.Title, fmt.Sprintf("第 %d 章", chapterNo)),
			ChapterNo: chapterNo,
		})
	}
	return ReadCatalog{
		NovelID:           firstNonEmpty(intro.ID, novelID),
		Title:             intro.Title,
		Author:            intro.Authors,
		Intro:             firstNonEmpty(intro.Brief, intro.Description),
		CoverURL:          uaaAPICoverURL(intro, ""),
		Category:          anyFirstString(intro.Categories),
		Status:            anyString(intro.Status),
		PornRate:          pornRatePercent(intro.PornRate),
		DeclaredWordCount: intro.WordCount,
		Chapters:          chapters,
	}, nil
}

// Intro 取书目简介：在线书架卡片的封面（cdn.uameta.ai）与肉量都只在这里有真实值。
func (c *ReadClient) Intro(ctx context.Context, novelID string) (ReadIntro, error) {
	intro, err := c.client.intro(ctx, novelID)
	if err != nil {
		return ReadIntro{}, err
	}
	return ReadIntro{
		NovelID:           firstNonEmpty(intro.ID, novelID),
		Title:             intro.Title,
		Author:            intro.Authors,
		CoverURL:          uaaAPICoverURL(intro, ""),
		Category:          anyFirstString(intro.Categories),
		Status:            anyString(intro.Status),
		PornRate:          pornRatePercent(intro.PornRate),
		DeclaredWordCount: intro.WordCount,
	}, nil
}

// UserInfo 读取当前账号的会员信息（会员到期时间 = authTime）。
// 只做一次即刻查询：token 失效由 getModel 内部重登，其余错误直接上抛给页面。
func (c *ReadClient) UserInfo(ctx context.Context) (ReadUserInfo, error) {
	info, err := c.client.userInfo(ctx)
	if err != nil {
		return ReadUserInfo{}, err
	}
	return ReadUserInfo{
		UserID:            anyString(info.ID),
		NickName:          strings.TrimSpace(info.NickName),
		IsVip:             anyBool(info.IsVip),
		AuthTime:          strings.TrimSpace(info.AuthTime),
		AuthTimeFormat:    firstNonEmpty(strings.TrimSpace(info.AuthTimeFormat), strings.TrimSpace(info.AuthTime)),
		RoleNames:         strings.TrimSpace(info.RoleNames),
		VipLevel:          anyInt(info.VipLevel),
		NobleLevel:        anyInt(info.NobleLevel),
		NobleTime:         strings.TrimSpace(anyString(info.NobleTime)),
		ExtraCollectCount: anyInt(info.ExtraCollectCount),
	}, nil
}

// ChapterImages runs only after the original lines pass the quota placeholder check.
func (c *ReadClient) ChapterImages(ctx context.Context, lines []string) ([]string, []model.ChapterImage) {
	text, _, images := inlineChapterImages(lines, func(src string) (CoverData, error) {
		return DownloadImage(ctx, c.client.httpClient, src, nil)
	})
	return text, images
}

// Chapter 取单章正文；轮换/token 重登都由现有 chapter() 与 getModel() 内建。
func (c *ReadClient) Chapter(ctx context.Context, chapterID string) (ReadChapter, error) {
	data, err := c.client.chapter(ctx, chapterID)
	if err != nil {
		return ReadChapter{}, err
	}
	lines := make([]string, 0, len(data.Lines))
	for _, line := range data.Lines {
		if trimmed := strings.TrimSpace(line); trimmed != "" {
			lines = append(lines, trimmed)
		}
	}
	return ReadChapter{
		NovelID:   data.NovelID,
		ChapterID: firstNonEmpty(data.ID, chapterID),
		Title:     data.Title,
		ChapterNo: data.Sort,
		PornRate:  pornRatePercent(data.PornRate),
		Lines:     lines,
	}, nil
}

// EditPasswordFor 修改本账户登录密码（UAA 不校验旧密码，旧密码只用于登录拿 token）。
func (c *ReadClient) EditPasswordFor(ctx context.Context, loginName, oldPassword, newPassword string) error {
	return c.client.EditPasswordFor(ctx, loginName, oldPassword, newPassword)
}

// LooksLikePlaceholder 判断是否为会员章占位正文：段数少 且 总字数极低。
// 只按段数判断会误杀真正的短章（见方案 §4.5）。
func LooksLikePlaceholder(lines []string) bool {
	if len(lines) == 0 {
		return true
	}
	if len(lines) > 15 {
		return false
	}
	total := 0
	for _, line := range lines {
		total += len([]rune(strings.TrimSpace(line)))
	}
	return total < 200
}

// IsLoginRequiredError 供阅读接口区分「请先登录」（token 失效），用于上报 LOGIN_FAILED。
func IsLoginRequiredError(err error) bool {
	return isLoginRequiredError(err)
}

// IsVerificationError 判断是否撞上人机验证/验证码；478 由 IsQuotaError 单独处理。
func IsVerificationError(err error) bool {
	if err == nil || errors.Is(err, errUAACaptchaRequired) {
		return false
	}
	message := strings.ToLower(err.Error())
	return strings.Contains(message, "验证") ||
		strings.Contains(message, "captcha") ||
		strings.Contains(message, "verify")
}

func readCoverURL(raw string) string {
	value := strings.TrimSpace(raw)
	if value == "" {
		return ""
	}
	if strings.HasPrefix(value, "//") {
		return "https:" + value
	}
	if strings.HasPrefix(value, "/") {
		return strings.TrimRight(BaseURL, "/") + value
	}
	return value
}

func readFloat(value any) float64 {
	switch typed := value.(type) {
	case float64:
		return typed
	case float32:
		return float64(typed)
	case int:
		return float64(typed)
	case int64:
		return float64(typed)
	case string:
		parsed, err := strconv.ParseFloat(strings.TrimSpace(typed), 64)
		if err == nil {
			return parsed
		}
	}
	return 0
}

func readPageSize(size int) int {
	if size < 1 {
		return 20
	}
	if size > 50 {
		return 50
	}
	return size
}

func readPageNumber(page int) int {
	if page < 1 {
		return 1
	}
	return page
}

// ReadAccounts 从账号池里按 id 选账号；accountID=0 时取默认账号（会员且还有额度优先）。
//
// 保留这个单值入口给「只关心一个账号」的调用方（账号运维、单测）；
// 在线阅读正文要按顺序兜底换号，用 ReadAccountCandidates。
func ReadAccounts(pool model.AccountPool, accountID int64) (ReadAccount, error) {
	candidates, err := ReadAccountCandidates(pool, accountID)
	if err != nil {
		return ReadAccount{}, err
	}
	return candidates[0], nil
}

// ReadAccountCandidates 返回本次在线阅读可**依次尝试**的账户：
//
//	1. 会员 + 今日还有额度（默认首选：会员章只有会员号能读，额度决定能不能读）；
//	2. 其它会员（额度交给 reserve 校验，用于给出「所选账户额度用尽」的准确提示）；
//	3. 免费 + 今日还有额度（列表接口与免费章可用，正文不消耗会员额度）；
//	4. 其它免费号。
//
// 撞过 478、还没人工提交图形验证码的号一律排除（自动流程救不回来）。
//
// 默认账号不再取「池里第一个」：账户池是按优先级排的，第一个很可能是免费号或今天
// 已经用完的号，直接拿它读会员章只会拿到占位正文（或 429）。
func ReadAccountCandidates(pool model.AccountPool, accountID int64) ([]ReadAccount, error) {
	if accountID > 0 {
		for _, item := range pool.Accounts {
			if item.ID == accountID {
				if item.CaptchaRequired {
					return nil, fmt.Errorf("所选账户「%s」待人工提交图形验证码，请先处理后恢复调度", item.Label)
				}
				return []ReadAccount{readAccountOf(item)}, nil
			}
		}
		for _, item := range pool.Unavailable {
			if item.ID == accountID {
				if item.Reason == "DAILY_QUOTA_EXHAUSTED" {
					return nil, fmt.Errorf(
						"%w: 所选账户「%s」今日额度已用尽，请明天再试或换账户",
						ErrDailyQuotaAccountUnavailable, item.Label)
				}
				return nil, unavailableReadAccount(item)
			}
		}
		return nil, fmt.Errorf("所选账户不存在或已停用，请重新选择")
	}
	if len(pool.Accounts) == 0 {
		return nil, errors.New("UAA 没有可用账户，请先在站点设置中配置或重置账号")
	}
	candidates := orderedReadAccounts(pool.Accounts)
	if len(candidates) == 0 {
		return nil, fmt.Errorf("%w: 所有 UAA 账户都在等人工提交图形验证码", ErrDailyQuotaAccountUnavailable)
	}
	return candidates, nil
}

func unavailableReadAccount(item model.AccountUnavailable) error {
	if item.Reason == "GUEST_MODE" {
		return fmt.Errorf("所选账户「%s」已设置为游客模式，请在站点账户中关闭游客模式或改选其他账户", item.Label)
	}
	return fmt.Errorf("所选账户「%s」当前状态为 %s，请重新选择", item.Label, item.Status)
}

// ReadChapterAccountCandidates 用于「取正文」：页面显式选的账户排最前，其余账户按默认顺序兜底。
//
// 需求（2026-12-09 问题 1）：在线阅读默认按「会员且有额度」的顺序用号，上一个额度用完
// 自动换下一个。显式选择也遵循同样的兜底——长阅读会话里选中的号中途用尽时，换下一个
// 还有额度的号把这一章读出来，而不是把「额度已用尽」丢给页面。
func ReadChapterAccountCandidates(pool model.AccountPool, accountID int64) ([]ReadAccount, error) {
	ordered := orderedReadAccounts(pool.Accounts)
	if accountID <= 0 {
		if len(ordered) == 0 {
			return nil, fmt.Errorf("%w: 所有 UAA 账户都在等人工提交图形验证码", ErrDailyQuotaAccountUnavailable)
		}
		return ordered, nil
	}
	chosen := ReadAccount{}
	found := false
	for _, item := range pool.Accounts {
		if item.ID != accountID {
			continue
		}
		if item.CaptchaRequired {
			return nil, fmt.Errorf("所选账户「%s」待人工提交图形验证码，请先处理后恢复调度", item.Label)
		}
		chosen = readAccountOf(item)
		found = true
		break
	}
	if !found {
		for _, item := range pool.Unavailable {
			if item.ID != accountID {
				continue
			}
			if item.Reason == "DAILY_QUOTA_EXHAUSTED" {
				// 选中的号今天用完了：不报错，直接按默认顺序换下一个有额度的号。
				log.Printf("uaa read: selected account %q daily quota exhausted, fallback to next", item.Label)
				break
			}
			return nil, unavailableReadAccount(item)
		}
	}
	candidates := make([]ReadAccount, 0, len(ordered)+1)
	if found {
		candidates = append(candidates, chosen)
	}
	for _, account := range ordered {
		if found && account.ID == chosen.ID {
			continue
		}
		candidates = append(candidates, account)
	}
	if len(candidates) == 0 {
		return nil, fmt.Errorf("%w: 没有符合条件且今日仍有额度的 UAA 账户", ErrDailyQuotaAccountUnavailable)
	}
	return candidates, nil
}

// orderedReadAccounts 按「会员且有额度 → 会员 → 免费且有额度 → 免费」分桶排序。
func orderedReadAccounts(accounts []model.AccountItem) []ReadAccount {
	var buckets [4][]ReadAccount
	for _, item := range accounts {
		if item.ID <= 0 || item.CaptchaRequired {
			continue
		}
		hasQuota := AccountHasQuota(item)
		index := 3
		switch {
		case item.Member && hasQuota:
			index = 0
		case item.Member:
			index = 1
		case hasQuota:
			index = 2
		}
		buckets[index] = append(buckets[index], readAccountOf(item))
	}
	ordered := make([]ReadAccount, 0, len(accounts))
	for _, bucket := range buckets {
		ordered = append(ordered, bucket...)
	}
	return ordered
}

func readAccountOf(item model.AccountItem) ReadAccount {
	remaining := -1
	if item.DailyChapterLimit > 0 {
		remaining = item.TodayRemaining
	}
	return ReadAccount{
		ID:                item.ID,
		Label:             item.Label,
		LoginName:         item.LoginName,
		Password:          item.Password,
		Member:            item.Member,
		DailyChapterLimit: item.DailyChapterLimit,
		TodayRemaining:    remaining,
	}
}
