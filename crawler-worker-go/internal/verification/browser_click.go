package verification

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"net/http"
	"strings"
	"time"

	"github.com/playwright-community/playwright-go"
)

// viewportInfo 是点击前从页面读到的视口与命中信息，用于日志诊断。
type viewportInfo struct {
	InnerWidth  float64
	InnerHeight float64
	OuterWidth  float64
	OuterHeight float64
	DPR         float64
	ScrollX     float64
	ScrollY     float64
	HitTag      string
	HitID       string
	HitClass    string
	HitSrc      string
}

// x11ClickResponse 对应 crawler-x11-click 的 /click 返回。
type x11ClickResponse struct {
	OK           bool    `json:"ok"`
	Error        string  `json:"error"`
	Display      string  `json:"display"`
	Window       string  `json:"window"`
	WindowX      float64 `json:"window_x"`
	WindowY      float64 `json:"window_y"`
	Width        float64 `json:"width"`
	Height       float64 `json:"height"`
	ChromeHeight float64 `json:"chrome_height"`
	X            float64 `json:"x"`
	Y            float64 `json:"y"`
	PointerX     float64 `json:"pointer_x"`
	PointerY     float64 `json:"pointer_y"`
	Candidates   []any   `json:"candidates"`
}

// clickTurnstileCheckbox 先调用独立 xdotool helper 做 OS 级点击，失败再回退 CDP。
// x11.ForceSet 为 true 时走落点对照实验路径：直接用写死的 CSS 坐标点击。
func clickTurnstileCheckbox(ctx context.Context, page playwright.Page, x11 X11ClickOptions) (bool, error) {
	if page == nil || page.IsClosed() {
		return false, errors.New("页面已关闭，无法点击验证控件")
	}
	// X11 点击是对“当前可见窗口”的，必须先把目标页签到前台，
	// 否则 worker 新建的标签页可能不在前台，点击会落到别的标签页。
	if err := page.BringToFront(); err != nil {
		log.Printf("verification bring page to front failed: %v", err)
	} else if err := sleepContext(ctx, 300*time.Millisecond); err != nil {
		return false, err
	}
	if x11.ForceSet {
		return clickTurnstileForced(ctx, page, x11)
	}
	session, err := page.Context().NewCDPSession(page)
	if err != nil {
		return false, err
	}
	defer func() { _ = session.Detach() }()

	_, _ = session.Send("DOM.enable", map[string]any{})
	_, _ = session.Send("Accessibility.enable", map[string]any{})

	rawTree, err := session.Send("Accessibility.getFullAXTree", map[string]any{})
	if err == nil {
		for _, node := range axNodes(rawTree) {
			if stringMapValue(node, "role", "value") != "checkbox" {
				continue
			}
			name := stringMapValue(node, "name", "value")
			if !isHumanVerificationName(name) {
				continue
			}
			backendID := intMapValue(node, "backendDOMNodeId")
			if backendID <= 0 {
				continue
			}
			box, boxErr := session.Send("DOM.getBoxModel", map[string]any{"backendNodeId": backendID})
			if boxErr != nil {
				continue
			}
			x, y, width, height, ok := boxModelRect(box)
			if !ok || width <= 0 || height <= 0 {
				continue
			}
			clickX, clickY := x+width/2, y+height/2
			if clicked := clickTurnstileViaX11(ctx, page, x11, clickX, clickY, "ax"); clicked {
				return true, nil
			}
			if x11.X11Only {
				return false, nil
			}
			if err := clickAt(ctx, page, clickX, clickY); err != nil {
				return false, err
			}
			return true, nil
		}
	}

	// AX 树偶尔拿不到坐标时，用隐藏的 cf-turnstile-response 输入框向上找组件容器。
	rect, evalErr := page.Evaluate(`() => {
		const input = document.querySelector('input[name="cf-turnstile-response"]');
		if (!input) return null;
		let element = input.parentElement;
		for (let depth = 0; element && depth < 6; depth += 1) {
			const r = element.getBoundingClientRect();
			if (r.width >= 180 && r.height >= 20 && r.height <= 140) {
				return { x: r.left, y: r.top, width: r.width, height: r.height };
			}
			element = element.parentElement;
		}
		return null;
	}`)
	if evalErr != nil {
		return false, evalErr
	}
	if values, ok := rect.(map[string]any); ok {
		x := numberValue(values["x"])
		y := numberValue(values["y"])
		width := numberValue(values["width"])
		height := numberValue(values["height"])
		if width > 0 && height > 0 {
			// Turnstile 复选框在 widget 左上角。实测不同窗口宽度下 widget 容器
			// 尺寸差别很大（282x31 / 896x68），因此按容器比例取点：
			// 横向约 2.5%（上限 24px），纵向约 60% 高度，落在复选框中心。
			offsetX := width * 0.025
			if offsetX < 8 {
				offsetX = 8
			}
			if offsetX > 24 {
				offsetX = 24
			}
			clickX, clickY := x+offsetX, y+height*0.60
			if clickX > x+width-2 {
				clickX = x + width/2
			}
			if clickY > y+height-2 {
				clickY = y + height/2
			}
			log.Printf("verification X11 widget rect=(%.0f,%.0f %.0fx%.0f) click=(%.0f,%.0f)", x, y, width, height, clickX, clickY)
			if clicked := clickTurnstileViaX11(ctx, page, x11, clickX, clickY, "widget"); clicked {
				return true, nil
			}
			if x11.X11Only {
				return false, nil
			}
			if err := clickAt(ctx, page, clickX, clickY); err != nil {
				return false, err
			}
			return true, nil
		}
	}
	return false, nil
}

// clickTurnstileForced 是落点对照实验路径：使用手工验证过的 CSS 坐标，
// 完全跳过 AX 树/box model，用来区分“helper 没点中”和“Cloudflare 风控”。
func clickTurnstileForced(ctx context.Context, page playwright.Page, x11 X11ClickOptions) (bool, error) {
	if _, err := page.Evaluate("() => window.scrollTo(0, 0)"); err != nil {
		log.Printf("verification X11 forced click scroll-to-top failed: %v", err)
	}
	if !clickTurnstileViaX11(ctx, page, x11, x11.ForceX, x11.ForceY, "forced") {
		return false, nil
	}
	return true, nil
}

// clickTurnstileViaX11 发送真实 X11 点击；返回 true 只代表 helper 执行成功，
// 不代表一定命中了复选框，因此点击前后的视口/窗口信息全部写日志。
func clickTurnstileViaX11(ctx context.Context, page playwright.Page, x11 X11ClickOptions, cssX, cssY float64, label string) bool {
	x11.URL = strings.TrimRight(strings.TrimSpace(x11.URL), "/")
	x11.ProfileID = strings.TrimSpace(x11.ProfileID)
	if x11.URL == "" || x11.ProfileID == "" {
		return false
	}
	logX11ClickDiagnostics(page, cssX, cssY, label)
	chromeHeight := 0.0 // 0 = 使用 helper 的 CHROME_HEIGHT（默认 131）
	payload, err := json.Marshal(map[string]any{
		"profile_id":    x11.ProfileID,
		"x":             cssX,
		"y":             cssY,
		"chrome_height": chromeHeight,
	})
	if err != nil {
		log.Printf("verification X11 click payload failed: %v", err)
		return false
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, x11.URL+"/click", bytes.NewReader(payload))
	if err != nil {
		log.Printf("verification X11 click request failed: %v", err)
		return false
	}
	req.Header.Set("Content-Type", "application/json")
	client := &http.Client{Timeout: 15 * time.Second}
	resp, err := client.Do(req)
	if err != nil {
		log.Printf("verification X11 click failed, fallback to CDP: %v", err)
		return false
	}
	defer resp.Body.Close()
	body, _ := io.ReadAll(io.LimitReader(resp.Body, 8192))
	var result x11ClickResponse
	_ = json.Unmarshal(body, &result)
	if resp.StatusCode < 200 || resp.StatusCode >= 300 || !result.OK {
		log.Printf("verification X11 click helper status=%d body=%s, fallback to CDP", resp.StatusCode, strings.TrimSpace(string(body)))
		return false
	}
	log.Printf(
		"verification X11 click sent profile=%s source=%s window=%s window_geom=(%.0f,%.0f %.0fx%.0f) candidates=%d chrome=%.0f css=(%.1f,%.1f) x11=(%.0f,%.0f) pointer=(%.0f,%.0f)",
		x11.ProfileID, label, result.Window,
		result.WindowX, result.WindowY, result.Width, result.Height, len(result.Candidates),
		result.ChromeHeight, cssX, cssY, result.X, result.Y, result.PointerX, result.PointerY,
	)
	if result.PointerX != result.X || result.PointerY != result.Y {
		log.Printf(
			"verification X11 warning pointer drifted away from click point profile=%s target=(%.0f,%.0f) actual=(%.0f,%.0f)",
			x11.ProfileID, result.X, result.Y, result.PointerX, result.PointerY,
		)
	}
	return true
}

// logX11ClickDiagnostics 打印点击点诊断。
// 注意：页面 outerHeight-innerHeight 并不等于 X11 窗口到视口的偏移
// （实测页面报 85，按 pointer 事件反推真实偏移约 121），因此这里只记录、
// 不据此覆盖 helper 的 CHROME_HEIGHT；y 偏移始终由 helper 决定。
func logX11ClickDiagnostics(page playwright.Page, cssX, cssY float64, label string) {
	info, err := inspectViewport(page, cssX, cssY)
	if err != nil {
		log.Printf("verification X11 %s viewport probe failed: %v", label, err)
		return
	}
	log.Printf(
		"verification X11 %s css=(%.1f,%.1f) viewport=%.0fx%.0f outer=%.0fx%.0f dpr=%.3f scroll=(%.0f,%.0f) hit=%s page_chrome_offset=%.0f",
		label, cssX, cssY, info.InnerWidth, info.InnerHeight, info.OuterWidth, info.OuterHeight,
		info.DPR, info.ScrollX, info.ScrollY, info.hitDescription(), info.OuterHeight-info.InnerHeight,
	)
}

func inspectViewport(page playwright.Page, cssX, cssY float64) (viewportInfo, error) {
	raw, err := page.Evaluate(`(point) => {
		const hit = document.elementFromPoint(point.x, point.y);
		const describe = (element) => {
			if (!element) return { tag: '', id: '', className: '', src: '' };
			return {
				tag: element.tagName ? element.tagName.toLowerCase() : '',
				id: element.id || '',
				className: typeof element.className === 'string' ? element.className : '',
				src: element.getAttribute ? (element.getAttribute('src') || '') : '',
			};
		};
		const target = describe(hit);
		return {
			innerWidth: window.innerWidth,
			innerHeight: window.innerHeight,
			outerWidth: window.outerWidth,
			outerHeight: window.outerHeight,
			dpr: window.devicePixelRatio || 1,
			scrollX: window.scrollX,
			scrollY: window.scrollY,
			hit: target,
		};
	}`, map[string]any{"x": cssX, "y": cssY})
	if err != nil {
		return viewportInfo{}, err
	}
	values, ok := raw.(map[string]any)
	if !ok {
		return viewportInfo{}, errors.New("无法读取页面视口信息")
	}
	hit, _ := values["hit"].(map[string]any)
	return viewportInfo{
		InnerWidth:  numberValue(values["innerWidth"]),
		InnerHeight: numberValue(values["innerHeight"]),
		OuterWidth:  numberValue(values["outerWidth"]),
		OuterHeight: numberValue(values["outerHeight"]),
		DPR:         numberValue(values["dpr"]),
		ScrollX:     numberValue(values["scrollX"]),
		ScrollY:     numberValue(values["scrollY"]),
		HitTag:      stringValue(hit["tag"]),
		HitID:       stringValue(hit["id"]),
		HitClass:    stringValue(hit["className"]),
		HitSrc:      stringValue(hit["src"]),
	}, nil
}

func (v viewportInfo) hitDescription() string {
	if v.HitTag == "" {
		return "<none>"
	}
	if v.HitSrc != "" {
		return fmt.Sprintf("%s#%s.%s src=%s", v.HitTag, v.HitID, truncateText(v.HitClass, 40), truncateText(v.HitSrc, 80))
	}
	return fmt.Sprintf("%s#%s.%s", v.HitTag, v.HitID, truncateText(v.HitClass, 40))
}

func truncateText(value string, limit int) string {
	if limit <= 0 || len(value) <= limit {
		return value
	}
	return value[:limit] + "..."
}

func stringValue(value any) string {
	text, _ := value.(string)
	return text
}

func clickAt(ctx context.Context, page playwright.Page, x, y float64) error {
	if x < 0 {
		x = 0
	}
	if y < 0 {
		y = 0
	}
	mouse := page.Mouse()
	if err := mouse.Move(maxFloat(0, x-90), maxFloat(0, y-35), playwright.MouseMoveOptions{Steps: playwright.Int(8)}); err != nil {
		return err
	}
	if err := sleepContext(ctx, 180*time.Millisecond); err != nil {
		return err
	}
	if err := mouse.Move(x, y, playwright.MouseMoveOptions{Steps: playwright.Int(10)}); err != nil {
		return err
	}
	if err := sleepContext(ctx, 120*time.Millisecond); err != nil {
		return err
	}
	return mouse.Click(x, y, playwright.MouseClickOptions{Delay: playwright.Float(90)})
}

func axNodes(raw any) []map[string]any {
	result, ok := raw.(map[string]any)
	if !ok {
		return nil
	}
	nodes, ok := result["nodes"].([]any)
	if !ok {
		return nil
	}
	values := make([]map[string]any, 0, len(nodes))
	for _, item := range nodes {
		if node, ok := item.(map[string]any); ok {
			values = append(values, node)
		}
	}
	return values
}

func stringMapValue(values map[string]any, key, nestedKey string) string {
	nested, ok := values[key].(map[string]any)
	if !ok {
		return ""
	}
	value, _ := nested[nestedKey].(string)
	return value
}

func intMapValue(values map[string]any, key string) int {
	return int(numberValue(values[key]))
}

func numberValue(value any) float64 {
	switch typed := value.(type) {
	case float64:
		return typed
	case float32:
		return float64(typed)
	case int:
		return float64(typed)
	case int64:
		return float64(typed)
	case json.Number:
		parsed, _ := typed.Float64()
		return parsed
	default:
		return 0
	}
}

func boxModelRect(raw any) (x, y, width, height float64, ok bool) {
	result, ok := raw.(map[string]any)
	if !ok {
		return 0, 0, 0, 0, false
	}
	model, ok := result["model"].(map[string]any)
	if !ok {
		return 0, 0, 0, 0, false
	}
	content, ok := model["content"].([]any)
	if !ok || len(content) < 8 {
		return 0, 0, 0, 0, false
	}
	xs := make([]float64, 0, 4)
	ys := make([]float64, 0, 4)
	for index := 0; index < 8; index += 2 {
		xs = append(xs, numberValue(content[index]))
		ys = append(ys, numberValue(content[index+1]))
	}
	minX, maxX := xs[0], xs[0]
	minY, maxY := ys[0], ys[0]
	for index := 1; index < len(xs); index++ {
		if xs[index] < minX {
			minX = xs[index]
		}
		if xs[index] > maxX {
			maxX = xs[index]
		}
		if ys[index] < minY {
			minY = ys[index]
		}
		if ys[index] > maxY {
			maxY = ys[index]
		}
	}
	return minX, minY, maxX - minX, maxY - minY, true
}

func isHumanVerificationName(name string) bool {
	normalized := strings.ToLower(strings.TrimSpace(name))
	if normalized == "" {
		return false
	}
	for _, marker := range []string{"真人", "human", "verify", "验证"} {
		if strings.Contains(normalized, marker) {
			return true
		}
	}
	return false
}

func maxFloat(a, b float64) float64 {
	if a > b {
		return a
	}
	return b
}
