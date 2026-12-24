package verification

import (
	"context"
	"log"
	"math"
	"math/rand"
	"strings"
	"time"

	"github.com/playwright-community/playwright-go"
)

// 参考 FlareSolverr PR #1801 的做法：
//  1. DOM.getDocument(pierce=true) 穿透 closed shadow root，拿到真正的 Turnstile iframe；
//  2. DOM.getContentQuads 取 iframe 在视口里的 CSS 矩形，等它稳定后再点；
//  3. 用 CDP Input.dispatchMouseEvent 模拟一段带抖动的鼠标轨迹，点复选框；
//  4. 以 turnstile token 或页面跳转作为成功信号，失败时 window.turnstile.reset() 后重试。
const (
	turnstileIframeMarker   = "challenges.cloudflare.com"
	turnstileAutoPassWait   = 3 * time.Second
	turnstileResultWait     = 12 * time.Second
	turnstileMaxAttempts    = 3
	turnstileRectStableWait = 10 * time.Second
)

type viewportRect struct {
	x0, y0, x1, y1 float64
}

func (r viewportRect) width() float64  { return r.x1 - r.x0 }
func (r viewportRect) height() float64 { return r.y1 - r.y0 }

// tryTurnstileOSClick 先用 CDP 只做“定位”（穿透 shadow DOM 拿 iframe 精确矩形），
// 再交给 X11 helper 做真实 OS 级点击。OS 输入被认为比 CDP 输入更可信。
func tryTurnstileOSClick(ctx context.Context, page playwright.Page, x11 X11ClickOptions, normalContentSelectors []string) bool {
	if page == nil || page.IsClosed() {
		return false
	}
	if strings.TrimSpace(x11.URL) == "" || strings.TrimSpace(x11.ProfileID) == "" {
		return false
	}
	session, err := page.Context().NewCDPSession(page)
	if err != nil {
		log.Printf("verification turnstile-os locate failed: %v", err)
		return false
	}
	defer func() { _ = session.Detach() }()
	_, _ = session.Send("DOM.enable", map[string]any{})
	nodes, err := turnstileIframes(session)
	if err != nil || len(nodes) == 0 {
		return false
	}
	rect, _, ok := waitStableTurnstileRect(ctx, session, nodes)
	if !ok {
		return false
	}
	x, y := turnstileCheckboxPoint(rect)
	initialToken := turnstileToken(page)
	startURL := page.URL()
	if !clickTurnstileViaX11(ctx, page, x11, x, y, "widget-os") {
		return false
	}
	return waitTurnstileSolved(ctx, page, initialToken, startURL, turnstileResultWait, normalContentSelectors)
}

func tryTurnstileCDPClick(ctx context.Context, page playwright.Page, normalContentSelectors []string) (found bool, solved bool, err error) {
	if page == nil || page.IsClosed() {
		return false, false, nil
	}
	if err := page.BringToFront(); err != nil {
		log.Printf("verification turnstile bring-to-front failed: %v", err)
	}
	_ = sleepContext(ctx, 300*time.Millisecond)

	session, err := page.Context().NewCDPSession(page)
	if err != nil {
		return false, false, err
	}
	defer func() { _ = session.Detach() }()
	_, _ = session.Send("DOM.enable", map[string]any{})

	startURL := page.URL()
	initialToken := turnstileToken(page)

	// managed widget 有时不需要点击，先给 3 秒自动通过窗口。
	if waitTurnstileSolved(ctx, page, initialToken, startURL, turnstileAutoPassWait, normalContentSelectors) {
		return true, true, nil
	}

	nodes, err := turnstileIframes(session)
	if err != nil || len(nodes) == 0 {
		return false, false, err
	}
	found = true
	for attempt := 1; attempt <= turnstileMaxAttempts; attempt++ {
		rect, nodeID, ok := waitStableTurnstileRect(ctx, session, nodes)
		if !ok {
			log.Printf("verification turnstile iframe not visible attempt=%d/%d", attempt, turnstileMaxAttempts)
			return found, false, nil
		}
		x, y := turnstileCheckboxPoint(rect)
		log.Printf("verification turnstile iframe rect=(%.0f,%.0f %.0fx%.0f) click=(%.0f,%.0f) attempt=%d/%d",
			rect.x0, rect.y0, rect.width(), rect.height(), x, y, attempt, turnstileMaxAttempts)
		if _, scrollErr := session.Send("DOM.scrollIntoViewIfNeeded", map[string]any{"backendNodeId": nodeID}); scrollErr != nil {
			log.Printf("verification turnstile scroll failed: %v", scrollErr)
		}
		humanMouseClick(session, x, y)
		if waitTurnstileSolved(ctx, page, initialToken, startURL, turnstileResultWait, normalContentSelectors) {
			log.Printf("verification turnstile solved via cdp click attempt=%d", attempt)
			return found, true, nil
		}
		log.Printf("verification turnstile cdp click did not solve attempt=%d/%d", attempt, turnstileMaxAttempts)
		if attempt < turnstileMaxAttempts {
			resetTurnstile(page)
			_ = sleepContext(ctx, 2*time.Second)
		}
	}
	return found, false, nil
}

func turnstileToken(page playwright.Page) string {
	raw, err := page.Evaluate(`() => {
		try {
			if (window.turnstile && typeof window.turnstile.getResponse === 'function') {
				const token = window.turnstile.getResponse();
				if (token) return token;
			}
		} catch (error) {}
		for (const element of document.querySelectorAll("input[name='cf-turnstile-response']")) {
			if (element.value) return element.value;
		}
		return "";
	}`)
	if err != nil {
		return ""
	}
	text, _ := raw.(string)
	return strings.TrimSpace(text)
}

func resetTurnstile(page playwright.Page) {
	if _, err := page.Evaluate(`() => {
		try {
			if (window.turnstile && typeof window.turnstile.reset === 'function') {
				window.turnstile.reset();
				return true;
			}
		} catch (error) {}
		return false;
	}`); err != nil {
		log.Printf("verification turnstile reset failed: %v", err)
	}
}

func waitTurnstileSolved(ctx context.Context, page playwright.Page, initialToken, startURL string, timeout time.Duration, normalContentSelectors []string) bool {
	deadline := time.Now().Add(timeout)
	check := 0
	for time.Now().Before(deadline) {
		if page.IsClosed() {
			return false
		}
		if page.URL() != startURL {
			_ = sleepContext(ctx, time.Second)
			if token := turnstileToken(page); token != "" && token != initialToken {
				return true
			}
			return true
		}
		token := turnstileToken(page)
		if token != "" && token != initialToken {
			log.Printf("verification turnstile token received")
			return true
		}
		check++
		if check%2 == 0 {
			required, err := VerificationRequired(page, normalContentSelectors)
			if err == nil && !required {
				return true
			}
		}
		if err := sleepContext(ctx, 500*time.Millisecond); err != nil {
			return false
		}
	}
	return false
}

func turnstileIframes(session playwright.CDPSession) ([]int, error) {
	raw, err := session.Send("DOM.getDocument", map[string]any{"depth": -1, "pierce": true})
	if err != nil {
		return nil, err
	}
	result, ok := raw.(map[string]any)
	if !ok {
		return nil, nil
	}
	root, ok := result["root"].(map[string]any)
	if !ok {
		return nil, nil
	}
	var ids []int
	collectTurnstileIframes(root, &ids)
	return ids, nil
}

func collectTurnstileIframes(node map[string]any, ids *[]int) {
	if node == nil {
		return
	}
	if name, _ := node["nodeName"].(string); name == "IFRAME" {
		if strings.Contains(attributeValue(node, "src"), turnstileIframeMarker) {
			if id := int(numberValue(node["backendNodeId"])); id > 0 {
				*ids = append(*ids, id)
			}
		}
	}
	for _, key := range []string{"children", "shadowRoots"} {
		if list, ok := node[key].([]any); ok {
			for _, item := range list {
				if child, ok := item.(map[string]any); ok {
					collectTurnstileIframes(child, ids)
				}
			}
		}
	}
	if document, ok := node["contentDocument"].(map[string]any); ok {
		collectTurnstileIframes(document, ids)
	}
}

func attributeValue(node map[string]any, name string) string {
	values, ok := node["attributes"].([]any)
	if !ok {
		return ""
	}
	for index := 0; index+1 < len(values); index += 2 {
		key, _ := values[index].(string)
		if key != name {
			continue
		}
		value, _ := values[index+1].(string)
		return value
	}
	return ""
}

func waitStableTurnstileRect(ctx context.Context, session playwright.CDPSession, nodes []int) (viewportRect, int, bool) {
	deadline := time.Now().Add(turnstileRectStableWait)
	var previous viewportRect
	hasPrevious := false
	stable := 0
	for time.Now().Before(deadline) {
		for _, nodeID := range nodes {
			_, _ = session.Send("DOM.scrollIntoViewIfNeeded", map[string]any{"backendNodeId": nodeID})
			rect, ok := contentQuadRect(session, nodeID)
			if !ok || rect.width() < 100 || rect.height() < 40 {
				continue
			}
			if hasPrevious && rectClose(rect, previous) {
				stable++
				if stable >= 1 {
					// widget 可能还在转圈，等它显示复选框
					_ = sleepContext(ctx, time.Duration(1000+rand.Intn(1000))*time.Millisecond)
					if refreshed, stillOK := contentQuadRect(session, nodeID); stillOK {
						return refreshed, nodeID, true
					}
					return rect, nodeID, true
				}
			} else {
				stable = 0
			}
			previous = rect
			hasPrevious = true
		}
		if err := sleepContext(ctx, 400*time.Millisecond); err != nil {
			return viewportRect{}, 0, false
		}
	}
	return viewportRect{}, 0, false
}

func contentQuadRect(session playwright.CDPSession, backendNodeID int) (viewportRect, bool) {
	raw, err := session.Send("DOM.getContentQuads", map[string]any{"backendNodeId": backendNodeID})
	if err != nil {
		return viewportRect{}, false
	}
	result, ok := raw.(map[string]any)
	if !ok {
		return viewportRect{}, false
	}
	quads, ok := result["quads"].([]any)
	if !ok || len(quads) == 0 {
		return viewportRect{}, false
	}
	quad, ok := quads[0].([]any)
	if !ok || len(quad) < 8 {
		return viewportRect{}, false
	}
	xs := make([]float64, 0, 4)
	ys := make([]float64, 0, 4)
	for index := 0; index < 8; index += 2 {
		xs = append(xs, numberValue(quad[index]))
		ys = append(ys, numberValue(quad[index+1]))
	}
	rect := viewportRect{x0: xs[0], y0: ys[0], x1: xs[0], y1: ys[0]}
	for index := 1; index < len(xs); index++ {
		rect.x0 = math.Min(rect.x0, xs[index])
		rect.y0 = math.Min(rect.y0, ys[index])
		rect.x1 = math.Max(rect.x1, xs[index])
		rect.y1 = math.Max(rect.y1, ys[index])
	}
	return rect, true
}

func rectClose(a, b viewportRect) bool {
	return math.Abs(a.x0-b.x0) < 1 && math.Abs(a.y0-b.y0) < 1 && math.Abs(a.x1-b.x1) < 1 && math.Abs(a.y1-b.y1) < 1
}

func turnstileCheckboxPoint(rect viewportRect) (float64, float64) {
	var x, y float64
	if rect.width() < 200 {
		// 紧凑 widget：复选框在上半部
		x, y = rect.x0+30, rect.y0+35
	} else {
		// 普通 widget：复选框在左侧、垂直居中
		x, y = rect.x0+30, (rect.y0+rect.y1)/2
	}
	return x + rand.Float64()*6 - 3, y + rand.Float64()*6 - 3
}

func humanMouseClick(session playwright.CDPSession, x, y float64) {
	startX := x - (60 + rand.Float64()*60)
	startY := y + rand.Float64()*60 - 30
	steps := 6 + rand.Intn(5)
	for index := 1; index <= steps; index++ {
		t := float64(index) / float64(steps)
		_, _ = session.Send("Input.dispatchMouseEvent", map[string]any{
			"type":       "mouseMoved",
			"x":          startX + (x-startX)*t + rand.Float64()*3 - 1.5,
			"y":          startY + (y-startY)*t + rand.Float64()*3 - 1.5,
			"button":     "left",
			"clickCount": 1,
		})
		time.Sleep(time.Duration(10+rand.Intn(30)) * time.Millisecond)
	}
	time.Sleep(time.Duration(80+rand.Intn(120)) * time.Millisecond)
	_, _ = session.Send("Input.dispatchMouseEvent", map[string]any{
		"type":       "mousePressed",
		"x":          x,
		"y":          y,
		"button":     "left",
		"clickCount": 1,
	})
	time.Sleep(time.Duration(50+rand.Intn(70)) * time.Millisecond)
	_, _ = session.Send("Input.dispatchMouseEvent", map[string]any{
		"type":       "mouseReleased",
		"x":          x,
		"y":          y,
		"button":     "left",
		"clickCount": 1,
	})
}
