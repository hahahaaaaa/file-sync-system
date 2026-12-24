package uaa

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"net/http"
	"net/url"
	"strings"
	"time"

	"file-sync-system/crawler-worker-go/internal/httpx"
)

// 账号运维类接口（改密），契约见 D:\whh\_uaa_probe\report-register-flow.md §8：
//
//   - 改密：POST /console/app/user/edit/password，只需 password（新密码 6–18 位），
//     **服务端不校验旧密码**；改密不会吊销既有 token。
//
// 与采集链路共用同一套线路池与代理约定（只走页面配置的代理，不读环境变量）。
//
// 478 图形验证码**不在此处理**（2026-12-02 调整）：验证码只能由人手动登录 UAA 提交，
// worker 触发 478 时只上报 VERIFICATION_REQUIRED，由后端停止调度该账户。

const (
	uaaAPIPasswordEditPath = "/console/app/user/edit/password"

	// UAA 侧密码长度硬约束（注册与改密一致）：6–18 位。
	uaaMinPasswordLength = 6
	uaaMaxPasswordLength = 18
)

// ErrCaptchaSubmitRequired 表示 478 闸门：只能由人手动登录 UAA 提交一次图形验证码才可能解除，
// 服务端何时放行不可控（report §13.3 / §16.4 均标注「解除条件未确认」）。
var ErrCaptchaSubmitRequired = errors.New("UAA 需要人工提交图形验证码（478）")

// newAPIClient 构造一个临时 UAA App API 客户端（不登录），带页面配置的代理与线路池。
func newAPIClient(ctx context.Context, request map[string]any) *uaaAPIClient {
	bootstrap := strings.TrimRight(firstNonEmpty(stringValue(request, "_uaa_api_bootstrap"), uaaAPIBootstrap), "/")
	base := strings.TrimRight(firstNonEmpty(stringValue(request, "_uaa_api_base"), bootstrap), "/")
	transport := &http.Transport{
		// 只使用后端下发的有效代理；为空即直连，绝不回退环境变量。
		Proxy:                 httpx.ProxyFunc(request),
		TLSHandshakeTimeout:   15 * time.Second,
		ResponseHeaderTimeout: 20 * time.Second,
		IdleConnTimeout:       60 * time.Second,
	}
	client := &uaaAPIClient{
		bootstrap:  bootstrap,
		base:       base,
		backup:     strings.TrimRight(stringValue(request, "_uaa_api_backup"), "/"),
		httpClient: &http.Client{Transport: transport, Timeout: uaaAPIRequestTimeout},
	}
	client.initFailovers(ctx)
	return client
}

// postForm 提交 application/x-www-form-urlencoded 表单，返回首个 2xx 响应。
// 5xx/网络错误换线路重试；4xx 与业务错误直接返回，便于上层把原因回显到页面。
func (c *uaaAPIClient) postForm(ctx context.Context, path string, form url.Values, token string) (uaaAPIEnvelope, error) {
	bases := []string{c.base}
	bases = append(bases, c.failovers...)
	var lastErr error
	for i, base := range bases {
		if base = strings.TrimRight(base, "/"); base == "" {
			continue
		}
		envelope, err := c.postFormOnce(ctx, base, path, form, token)
		if err == nil {
			if i > 0 && base != c.base {
				log.Printf("uaa api failover base %s -> %s path=%s", c.base, base, path)
				c.base = base
			}
			return envelope, nil
		}
		var statusErr uaaStatusError
		if errors.As(err, &statusErr) && statusErr.StatusCode < 500 {
			return uaaAPIEnvelope{}, err
		}
		lastErr = err
		if ctx.Err() != nil {
			break
		}
	}
	if lastErr == nil {
		lastErr = fmt.Errorf("UAA 没有可用线路: %s", path)
	}
	return uaaAPIEnvelope{}, lastErr
}

func (c *uaaAPIClient) postFormOnce(ctx context.Context, base, path string, form url.Values, token string) (uaaAPIEnvelope, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, base+path, strings.NewReader(form.Encode()))
	if err != nil {
		return uaaAPIEnvelope{}, err
	}
	req.Header.Set("Content-Type", "application/x-www-form-urlencoded")
	req.Header.Set("User-Agent", uaaAPIUserAgent)
	req.Header.Set("Accept", "application/json")
	if strings.TrimSpace(token) != "" {
		req.Header.Set("token", token)
	}
	resp, err := c.httpClient.Do(req)
	if err != nil {
		return uaaAPIEnvelope{}, err
	}
	defer resp.Body.Close()
	body, _ := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return uaaAPIEnvelope{}, uaaStatusError{StatusCode: resp.StatusCode, Body: strings.TrimSpace(string(body))}
	}
	var envelope uaaAPIEnvelope
	if err := json.Unmarshal(body, &envelope); err != nil {
		return uaaAPIEnvelope{}, fmt.Errorf("UAA 响应解析失败: %w", err)
	}
	return envelope, nil
}

// EditPassword 修改登录密码：只需要新密码，服务端不校验旧密码（report §8.3）。
func (c *uaaAPIClient) EditPassword(ctx context.Context, token, newPassword string) error {
	form := url.Values{}
	form.Set("password", newPassword)
	envelope, err := c.postForm(ctx, uaaAPIPasswordEditPath, form, token)
	if err != nil {
		return fmt.Errorf("修改密码失败: %w", err)
	}
	if envelope.Code != 0 || !strings.EqualFold(envelope.Result, "success") {
		return fmt.Errorf("修改密码失败: %s", firstNonEmpty(envelope.message(), fmt.Sprintf("code=%d", envelope.Code)))
	}
	return nil
}

// LoginWithPassword 登录换取新 token（改密前先用它拿到带 token 的会话）。
func (c *uaaAPIClient) LoginWithPassword(ctx context.Context, loginName, password string) (string, string, error) {
	c.loginName = strings.TrimSpace(loginName)
	c.password = password
	if err := c.login(ctx); err != nil {
		return "", "", err
	}
	return c.token, c.userID, nil
}

// EditPasswordFor 先用账号密码登录（拿 token），再调用改密接口。
// 失败原因原样上抛：账号密码错误、token 失效、新密码长度不合法都要能在页面上看到。
func (c *uaaAPIClient) EditPasswordFor(ctx context.Context, loginName, oldPassword, newPassword string) error {
	if err := ValidateUaaPassword(newPassword); err != nil {
		return err
	}
	token, _, err := c.LoginWithPassword(ctx, loginName, oldPassword)
	if err != nil {
		return fmt.Errorf("登录失败（请先核对当前密码）: %w", err)
	}
	return c.EditPassword(ctx, token, newPassword)
}

// ValidateUaaPassword 校验 UAA 侧密码长度约束（6–18 位），不做复杂度要求。
func ValidateUaaPassword(password string) error {
	length := len([]rune(password))
	if length < uaaMinPasswordLength || length > uaaMaxPasswordLength {
		return fmt.Errorf("密码长度须在 %d-%d 位之间", uaaMinPasswordLength, uaaMaxPasswordLength)
	}
	return nil
}

// IsCaptchaRequired 判断错误是否是 478 图形码闸门。
func IsCaptchaRequired(err error) bool {
	return errors.Is(err, errUAACaptchaRequired) || errors.Is(err, ErrCaptchaSubmitRequired)
}

// markCaptchaRequired 在章节请求撞上 478 时打上「需人工提交验证码」标记，供上层暂停账户。
func markCaptchaRequired(err error) error {
	if err == nil {
		return nil
	}
	var codeErr *uaaCodeError
	if errors.Is(err, errUAACaptchaRequired) || (errors.As(err, &codeErr) && codeErr.Code == 478) {
		return fmt.Errorf("%w: %v", ErrCaptchaSubmitRequired, err)
	}
	return err
}
