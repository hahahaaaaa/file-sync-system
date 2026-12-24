package verification

import (
	"context"
	"errors"
	"log"
	"regexp"
	"strings"
	"time"

	"github.com/playwright-community/playwright-go"
	"golang.org/x/text/unicode/norm"

	"file-sync-system/crawler-worker-go/internal/model"
)

const (
	shortChallengeTextLimit  = 1200
	strongChallengeTextLimit = 3000
)

type RequiredError struct {
	Message string
}

type ControlWaitResult string

const (
	ControlCleared ControlWaitResult = "cleared"
	ControlReady   ControlWaitResult = "control_ready"
	ControlTimeout ControlWaitResult = "timeout"
)

type ChallengeKind string

const (
	ChallengeKindTurnstile    ChallengeKind = "turnstile"
	ChallengeKindCloudflare   ChallengeKind = "cloudflare"
	ChallengeKindJavaScript   ChallengeKind = "javascript"
	ChallengeKindCustomButton ChallengeKind = "custom_button"
	ChallengeKindSlider       ChallengeKind = "slider"
	ChallengeKindUnknown      ChallengeKind = "unknown"
)

type AutoOptions struct {
	MaxAttempts            int
	AutoWait               time.Duration
	ControlWait            time.Duration
	RetryDelay             time.Duration
	PostClickWait          time.Duration
	ManualWait             time.Duration
	ManualBrowserURL       string
	X11ClickURL            string
	X11ProfileID           string
	X11ForceX              float64
	X11ForceY              float64
	X11ForceSet            bool
	X11Only                bool
	NormalContentSelectors []string
}

// X11ClickOptions 是 OS 级点击 helper 的调用参数。
// ForceSet 为 true 时使用写死的 CSS 坐标，跳过 AX 树坐标计算，
// 用于区分“helper 没点中复选框”和“Cloudflare 风控拒绝”。
// X11Only 为 true 时只用 xdotool 做 OS 级点击：CDP 点击命中复选框也会被
// Cloudflare 重新挑战，反而抬高风控分，所以这条路径不允许回退 CDP。
type X11ClickOptions struct {
	URL       string
	ProfileID string
	ForceX    float64
	ForceY    float64
	ForceSet  bool
	X11Only   bool
}

func (e *RequiredError) Error() string {
	return e.Message
}

func IsRequiredError(err error) bool {
	var required *RequiredError
	return errors.As(err, &required)
}

var (
	spaceRe = regexp.MustCompile(`\s+`)

	titleMarkers = []string{
		"just a moment",
		"attention required",
		"checking your browser",
		"checking if the site connection is secure",
		"security check",
		"browser check",
		"安全验证",
		"人机验证",
		"访问验证",
		"验证码",
	}

	contentMarkers = []string{
		"checking your browser",
		"checking if the site connection is secure",
		"needs to review the security of your connection",
		"review the security of your connection",
		"site connection is secure",
		"verify you are human",
		"verifying you are human",
		"please verify you are human",
		"complete the security check",
		"cloudflare ray id",
		"enable javascript and cookies",
		"challenges.cloudflare.com",
		"challenge-platform",
		"turnstile",
		"ddos-guard",
		"ddos protection",
		"请完成安全验证",
		"请先完成验证",
		"人机验证",
		"请输入验证码",
		"拖动滑块",
		"点击按钮开始验证",
	}

	strongContentMarkers = []string{
		"cloudflare ray id",
		"challenges.cloudflare.com",
		"/cdn-cgi/challenge-platform/",
		"challenge-platform",
		"cf-turnstile",
		"cf-chl",
		"cf_chl",
		"captcha-delivery.com",
		"ddos-guard",
		"__ddg",
	}

	challengeArtifactMarkers = []string{
		"/cdn-cgi/challenge-platform/",
		"cf-chl",
		"cf_chl",
		"challenges.cloudflare.com",
		"cf-turnstile",
		"turnstile",
		"ddos-guard",
		"__ddg",
		"captcha-delivery.com",
	}

	challengeArtifactSelectors = []string{
		"script[src*='/cdn-cgi/challenge-platform/']",
		"script[src*='challenges.cloudflare.com']",
		"script[src*='turnstile']",
		"iframe[src*='challenges.cloudflare.com']",
		"iframe[src*='turnstile']",
		"iframe[src*='captcha']",
		".cf-turnstile",
		"#challenge-form",
		"#challenge-running",
		".geetest_holder",
		".tcaptcha",
	}

	verificationClickSelectors = []string{
		".cb-lb",
		".cb-i",
		"#challenge-stage",
		".cf-turnstile",
		"[data-sitekey]",
		"label:has-text('Verify you are human')",
		"label:has-text('验证您是真人')",
	}
)

func PayloadLooksLikeVerification(title string, contentValues ...string) bool {
	titleText := NormalizeMarkerText(title)
	contentText := NormalizeMarkerText(contentValues...)
	return markerTextRequiresVerification(titleText, contentText)
}

func DefaultAutoOptions(normalContentSelectors []string) AutoOptions {
	return AutoOptions{
		MaxAttempts:            10,
		AutoWait:               30 * time.Second,
		ControlWait:            12 * time.Second,
		RetryDelay:             2 * time.Second,
		PostClickWait:          10 * time.Second,
		ManualWait:             10 * time.Minute,
		NormalContentSelectors: normalContentSelectors,
	}
}

func VerificationRequired(page playwright.Page, normalContentSelectors []string) (bool, error) {
	title, err := page.Title()
	if err != nil {
		return false, err
	}
	visibleText, _ := page.InnerText("body", playwright.PageInnerTextOptions{Timeout: playwright.Float(2000)})
	normalEvidence := HasNormalPageEvidence(page, normalContentSelectors)
	visibleControl := HasVisibleChallengeControl(page)
	html, _ := page.Content()
	return PageSignalsRequireVerification(title, visibleText, html, normalEvidence, visibleControl), nil
}

func ClassifyChallenge(page playwright.Page) ChallengeKind {
	html, _ := page.Content()
	lowerHTML := strings.ToLower(html)
	title, _ := page.Title()
	visibleText, _ := page.InnerText("body", playwright.PageInnerTextOptions{Timeout: playwright.Float(2000)})
	lowerText := strings.ToLower(title + "\n" + visibleText)

	if strings.Contains(lowerHTML, "geetest") || strings.Contains(lowerHTML, "tcaptcha") ||
		strings.Contains(visibleText, "滑块") || strings.Contains(lowerText, "slider") {
		return ChallengeKindSlider
	}
	if strings.Contains(lowerHTML, "cf-turnstile-response") ||
		strings.Contains(lowerHTML, "challenges.cloudflare.com") ||
		strings.Contains(lowerHTML, "cf-turnstile") {
		return ChallengeKindTurnstile
	}
	if strings.Contains(lowerHTML, "challenge-platform") || strings.Contains(lowerHTML, "cf-chl") {
		return ChallengeKindCloudflare
	}
	if HasVisibleVerificationClickTarget(page) {
		return ChallengeKindCustomButton
	}
	for _, marker := range titleMarkers {
		if strings.Contains(lowerText, marker) {
			return ChallengeKindJavaScript
		}
	}
	return ChallengeKindUnknown
}

func VerificationCleared(ctx context.Context, page playwright.Page, checks int, interval time.Duration, normalContentSelectors []string) (bool, error) {
	if checks <= 0 {
		checks = 1
	}
	for index := 0; index < checks; index++ {
		required, err := VerificationRequired(page, normalContentSelectors)
		if err != nil {
			return false, err
		}
		if required {
			return false, nil
		}
		if index+1 < checks {
			if err := sleepContext(ctx, interval); err != nil {
				return false, err
			}
		}
	}
	return true, nil
}

func AssertNotVerificationPage(page playwright.Page, url string, normalContentSelectors []string) error {
	required, err := VerificationRequired(page, normalContentSelectors)
	if err != nil {
		return err
	}
	if !required {
		return nil
	}
	suffix := ""
	if url != "" {
		suffix = ": " + url
	}
	return &RequiredError{Message: "检测到机器人/安全验证页，未解析正文" + suffix}
}

func AttemptAutoVerification(ctx context.Context, page playwright.Page, options AutoOptions) (bool, error) {
	kind := ClassifyChallenge(page)
	log.Printf("verification auto attempt start kind=%s", kind)
	if kind == ChallengeKindSlider {
		log.Printf("verification slider/captcha detected; skip automatic click")
		return false, nil
	}

	autoWait := options.AutoWait
	if autoWait <= 0 {
		autoWait = 30 * time.Second
	}
	cleared, err := waitForClearanceTolerant(ctx, page, autoWait, 3*time.Second, options.NormalContentSelectors)
	if err != nil {
		if IsTargetClosedError(err) || ctx.Err() != nil {
			return false, err
		}
	}
	if cleared {
		log.Printf("verification cleared without click kind=%s", kind)
		return true, nil
	}
	log.Printf("verification still required after %s; trying click fallback kind=%s", autoWait, kind)

	attempts := max(1, options.MaxAttempts)
	x11 := X11ClickOptions{
		URL:       options.X11ClickURL,
		ProfileID: options.X11ProfileID,
		ForceX:    options.X11ForceX,
		ForceY:    options.X11ForceY,
		ForceSet:  options.X11ForceSet,
		X11Only:   options.X11Only,
	}
	for attempt := 1; attempt <= attempts; attempt++ {
		clicked, err := AttemptAutoVerificationOnce(ctx, page, options.PostClickWait, options.NormalContentSelectors, x11)
		if err != nil {
			if IsTargetClosedError(err) || ctx.Err() != nil {
				return false, err
			}
		}
		if clicked {
			log.Printf("verification cleared after click attempt=%d kind=%s", attempt, kind)
			return true, nil
		}
		log.Printf("verification click attempt %d/%d did not clear challenge kind=%s", attempt, attempts, kind)
		if attempt >= attempts {
			break
		}

		// 保持同一页面重试；Cloudflare 首次点击后可能短暂进入验证，刷新会重置状态。
		if err := sleepContext(ctx, options.RetryDelay); err != nil {
			return false, err
		}
		cleared, err = waitForClearanceTolerant(ctx, page, 2*time.Second, time.Second, options.NormalContentSelectors)
		if err != nil {
			if IsTargetClosedError(err) || ctx.Err() != nil {
				return false, err
			}
		}
		if cleared {
			log.Printf("verification cleared after retry attempt=%d kind=%s", attempt, kind)
			return true, nil
		}
	}
	return false, nil
}

func waitForClearanceTolerant(ctx context.Context, page playwright.Page, timeout, interval time.Duration, normalContentSelectors []string) (bool, error) {
	deadline := time.Now().Add(maxDuration(0, timeout))
	for !time.Now().After(deadline) {
		cleared, err := VerificationCleared(ctx, page, 2, 750*time.Millisecond, normalContentSelectors)
		if err == nil && cleared {
			return true, nil
		}
		if err != nil {
			if IsTargetClosedError(err) || ctx.Err() != nil {
				return false, err
			}
			// 页面跳转/刷新期间 Title/Content 可能短暂报错，继续等待下一次检测。
		}
		if err := sleepContext(ctx, interval); err != nil {
			return false, err
		}
	}
	return false, nil
}

func WaitForVerificationControl(ctx context.Context, page playwright.Page, timeout time.Duration, normalContentSelectors []string) (ControlWaitResult, error) {
	deadline := time.Now().Add(maxDuration(0, timeout))
	for !time.Now().After(deadline) {
		if HasVisibleVerificationClickTarget(page) {
			cleared, err := WaitForVerificationClearance(ctx, page, 1500*time.Millisecond, 500*time.Millisecond, normalContentSelectors)
			if err != nil {
				return ControlTimeout, err
			}
			if cleared {
				return ControlCleared, nil
			}
			if HasVisibleVerificationClickTarget(page) {
				return ControlReady, nil
			}
		}
		cleared, err := VerificationCleared(ctx, page, 2, 750*time.Millisecond, normalContentSelectors)
		if err != nil {
			return ControlTimeout, err
		}
		if cleared {
			return ControlCleared, nil
		}
		if err := sleepContext(ctx, 500*time.Millisecond); err != nil {
			return ControlTimeout, err
		}
	}
	cleared, err := VerificationCleared(ctx, page, 2, 750*time.Millisecond, normalContentSelectors)
	if err != nil {
		return ControlTimeout, err
	}
	if cleared {
		return ControlCleared, nil
	}
	if HasVisibleVerificationClickTarget(page) {
		return ControlReady, nil
	}
	return ControlTimeout, nil
}

func WaitForVerificationClearance(ctx context.Context, page playwright.Page, timeout, interval time.Duration, normalContentSelectors []string) (bool, error) {
	deadline := time.Now().Add(maxDuration(0, timeout))
	for !time.Now().After(deadline) {
		cleared, err := VerificationCleared(ctx, page, 2, 750*time.Millisecond, normalContentSelectors)
		if err != nil || cleared {
			return cleared, err
		}
		if err := sleepContext(ctx, interval); err != nil {
			return false, err
		}
	}
	return VerificationCleared(ctx, page, 2, 750*time.Millisecond, normalContentSelectors)
}

func AttemptAutoVerificationOnce(ctx context.Context, page playwright.Page, postClickWait time.Duration, normalContentSelectors []string, x11 X11ClickOptions) (bool, error) {
	// 先把目标页签到前台：X11 点击作用于“当前可见窗口”，后台标签会点不到。
	if err := page.BringToFront(); err != nil {
		log.Printf("verification bring page to front failed: %v", err)
	} else if err := sleepContext(ctx, 300*time.Millisecond); err != nil {
		return false, err
	}

	// 顺序：先 OS/X11 真实点击（更可信），再 CDP 点击。
	// OS 点击的坐标仍然由 CDP 穿透 shadow DOM 定位，保证点在复选框上。
	// X11Only 模式下只走 OS 点击：CDP 点击即使命中复选框也会被重新挑战。
	if solved := tryTurnstileOSClick(ctx, page, x11, normalContentSelectors); solved {
		log.Printf("verification turnstile solved via os click")
		return true, nil
	} else if strings.TrimSpace(x11.URL) != "" {
		if x11.X11Only {
			log.Printf("verification turnstile os click did not solve; x11-only mode, skip cdp click")
			return false, nil
		}
		log.Printf("verification turnstile os click did not solve; fallback to cdp click")
	} else if x11.X11Only {
		log.Printf("verification x11-only mode but CRAWLER_X11_CLICK_URL is empty; skip cdp click")
		return false, nil
	}

	if found, solved, err := tryTurnstileCDPClick(ctx, page, normalContentSelectors); err != nil {
		log.Printf("verification turnstile cdp click failed: %v", err)
	} else if solved {
		log.Printf("verification turnstile solved via cdp click")
		return true, nil
	} else if found {
		log.Printf("verification turnstile cdp click did not solve; skip selector clicks")
		return false, nil
	}

	clicked, err := clickTurnstileCheckbox(ctx, page, x11)
	if err != nil {
		log.Printf("verification turnstile coordinate click failed: %v", err)
	}
	if clicked {
		log.Printf("verification turnstile checkbox clicked via accessibility tree")
		return waitForClearanceTolerant(ctx, page, postClickWait, time.Second, normalContentSelectors)
	}

	for _, selector := range verificationClickSelectors {
		locator := page.Locator(selector).First()
		if !locatorVisible(locator, 2000) {
			continue
		}
		_ = locator.Hover()
		if err := locator.Click(); err != nil {
			continue
		}
		cleared, err := waitForClearanceTolerant(ctx, page, postClickWait, time.Second, normalContentSelectors)
		if err != nil || cleared {
			return cleared, err
		}
	}
	return false, nil
}

func WaitForManualVerification(ctx context.Context, page playwright.Page, fallbackURL string, timeout time.Duration, skipCheck func(context.Context) (bool, error), normalContentSelectors []string) (playwright.Page, bool, error) {
	deadline := time.Now().Add(maxDuration(time.Minute, timeout))
	currentURL := fallbackURL
	for !time.Now().After(deadline) {
		if skipCheck != nil {
			skipped, err := skipCheck(ctx)
			if err != nil {
				return page, false, err
			}
			if skipped {
				return page, true, nil
			}
		}
		if page.IsClosed() {
			recovered, err := RecoverPage(page, currentURL)
			if err != nil {
				return page, false, err
			}
			page = recovered
		}
		if page.URL() != "" {
			currentURL = page.URL()
		}
		cleared, err := VerificationCleared(ctx, page, 2, 750*time.Millisecond, normalContentSelectors)
		if IsTargetClosedError(err) {
			recovered, recoverErr := RecoverPage(page, currentURL)
			if recoverErr != nil {
				return page, false, recoverErr
			}
			page = recovered
			continue
		}
		if err != nil || cleared {
			return page, false, err
		}
		if err := sleepContext(ctx, time.Second); err != nil {
			return page, false, err
		}
	}
	return page, false, &RequiredError{Message: "等待人工验证超时，页面仍停留在验证页"}
}

func RecoverPage(page playwright.Page, fallbackURL string) (playwright.Page, error) {
	context := page.Context()
	pages := context.Pages()
	for index := len(pages) - 1; index >= 0; index-- {
		if !pages[index].IsClosed() {
			return pages[index], nil
		}
	}
	recovered, err := context.NewPage()
	if err != nil {
		return nil, err
	}
	if fallbackURL != "" {
		if _, err := recovered.Goto(fallbackURL, playwright.PageGotoOptions{WaitUntil: playwright.WaitUntilStateDomcontentloaded}); err != nil {
			return recovered, err
		}
	}
	return recovered, nil
}

func ManualVerificationMessage(manualBrowserURL string) string {
	if manualBrowserURL != "" {
		return "检测到验证页，请打开可视化浏览器处理: " + manualBrowserURL
	}
	return "检测到验证页，等待人工处理"
}

func PageSignalsRequireVerification(title, visibleText, html string, normalEvidence, visibleControl bool) bool {
	titleText := NormalizeMarkerText(title)
	visibleContent := NormalizeMarkerText(title, visibleText)
	if normalEvidence {
		return visibleControl && markerTextRequiresVerification(titleText, visibleContent)
	}
	if visibleControl {
		return true
	}
	if HTMLHasChallengeArtifact(html) {
		return true
	}
	return markerTextRequiresVerification(titleText, visibleContent)
}

func HTMLHasChallengeArtifact(html string) bool {
	normalized := strings.ToLower(html)
	return containsAny(normalized, challengeArtifactMarkers)
}

func HasNormalPageEvidence(page playwright.Page, normalContentSelectors []string) bool {
	for _, selector := range normalContentSelectors {
		count, err := page.Locator(selector).Count()
		if err == nil && count > 0 {
			return true
		}
	}
	return false
}

func HasVisibleChallengeControl(page playwright.Page) bool {
	for _, selector := range challengeArtifactSelectors {
		locator := page.Locator(selector)
		count, err := locator.Count()
		if err != nil {
			continue
		}
		for index := 0; index < min(count, 3); index++ {
			if locatorVisible(locator.Nth(index), 500) {
				return true
			}
		}
	}
	return false
}

func HasVisibleVerificationClickTarget(page playwright.Page) bool {
	for _, selector := range verificationClickSelectors {
		if locatorVisible(page.Locator(selector).First(), 500) {
			return true
		}
	}
	return false
}

func ArticleLooksLikeVerification(article model.Article) bool {
	if PayloadLooksLikeVerification(article.Title, article.ContentText, article.ContentHTML, article.ContentMarkdown) {
		return true
	}
	for _, chapter := range article.Chapters {
		if ChapterLooksLikeVerification(chapter) {
			return true
		}
	}
	return false
}

func ChapterLooksLikeVerification(chapter model.Chapter) bool {
	return PayloadLooksLikeVerification(chapter.Title, chapter.ContentText, chapter.ContentHTML, chapter.ContentMarkdown)
}

func RejectVerificationArticle(article model.Article) error {
	if !ArticleLooksLikeVerification(article) {
		return nil
	}
	suffix := ""
	if article.SourceURL != "" {
		suffix = ": " + article.SourceURL
	}
	return &RequiredError{Message: "解析结果是机器人/安全验证页，拒绝保存为小说正文" + suffix}
}

func RejectVerificationChapter(article model.Article, chapter model.Chapter) error {
	if !ArticleLooksLikeVerification(article) && !ChapterLooksLikeVerification(chapter) {
		return nil
	}
	sourceURL := chapter.SourceURL
	if sourceURL == "" {
		sourceURL = article.SourceURL
	}
	suffix := ""
	if sourceURL != "" {
		suffix = ": " + sourceURL
	}
	return &RequiredError{Message: "解析结果是机器人/安全验证页，拒绝保存为小说章节" + suffix}
}

func IsTargetClosedError(err error) bool {
	return err != nil && strings.Contains(err.Error(), "Target page, context or browser has been closed")
}

func NormalizeMarkerText(values ...string) string {
	parts := make([]string, 0, len(values))
	for _, value := range values {
		if value != "" {
			parts = append(parts, value)
		}
	}
	if len(parts) == 0 {
		return ""
	}
	text := norm.NFKC.String(strings.Join(parts, "\n"))
	text = strings.ToLower(text)
	return strings.TrimSpace(spaceRe.ReplaceAllString(text, " "))
}

func markerTextRequiresVerification(titleText, contentText string) bool {
	contentLength := len([]rune(contentText))
	if containsAny(titleText, titleMarkers) && contentLength <= shortChallengeTextLimit {
		return true
	}
	if containsAny(contentText, strongContentMarkers) {
		return contentLength <= strongChallengeTextLimit
	}
	if containsAny(contentText, contentMarkers) {
		return contentLength <= shortChallengeTextLimit
	}
	return strings.Contains(contentText, "just a moment") && contentLength < 1000
}

func containsAny(value string, markers []string) bool {
	for _, marker := range markers {
		if strings.Contains(value, marker) {
			return true
		}
	}
	return false
}

func locatorVisible(locator playwright.Locator, timeoutMs float64) bool {
	count, err := locator.Count()
	if err != nil || count == 0 {
		return false
	}
	visible, err := locator.IsVisible(playwright.LocatorIsVisibleOptions{Timeout: playwright.Float(timeoutMs)})
	return err == nil && visible
}

func sleepContext(ctx context.Context, duration time.Duration) error {
	if duration <= 0 {
		return nil
	}
	timer := time.NewTimer(duration)
	defer timer.Stop()
	select {
	case <-ctx.Done():
		return ctx.Err()
	case <-timer.C:
		return nil
	}
}

func maxDuration(fallback, value time.Duration) time.Duration {
	if value > 0 {
		return value
	}
	return fallback
}
