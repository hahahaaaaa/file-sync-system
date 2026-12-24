package uaa

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"file-sync-system/crawler-worker-go/internal/model"
)

// 需求 3.1：目录节点的会员属性决定这一章走免费账户池还是会员账户池。
func TestChapterIsFreeFollowsCatalogFlags(t *testing.T) {
	cases := []struct {
		name string
		item uaaAPIMenu
		want bool
	}{
		{"guest limit", uaaAPIMenu{Limit: "游客"}, true},
		{"empty limit", uaaAPIMenu{Limit: ""}, true},
		{"member flag", uaaAPIMenu{Limit: "游客", Member: 1}, false},
		{"vip flag", uaaAPIMenu{Limit: "游客", VIP: 1}, false},
		{"priced", uaaAPIMenu{Limit: "游客", Price: 0.3}, false},
		{"vip limit", uaaAPIMenu{Limit: "VIP"}, false},
	}
	for _, c := range cases {
		if got := chapterIsFree(c.item); got != c.want {
			t.Fatalf("%s: got %t want %t", c.name, got, c.want)
		}
	}
}

// 需求 3.1：selectAccount 只在对应类型的池里挑号，并跳过「待提交图形验证码」的账户。
func TestSelectAccountPicksFromMatchingPool(t *testing.T) {
	free := model.AccountItem{ID: 1, Label: "免费号", Member: false}
	member := model.AccountItem{ID: 2, Label: "会员号", Member: true}
	pending := model.AccountItem{ID: 3, Label: "待验证会员号", Member: true, CaptchaRequired: true}
	request := map[string]any{
		"_uaa_free_accounts":   []model.AccountItem{free},
		"_uaa_member_accounts": []model.AccountItem{pending, member},
	}

	got, ok := selectAccount(request, true, nil)
	if !ok || got.ID != 1 {
		t.Fatalf("free pool should return free account: %+v ok=%t", got, ok)
	}
	got, ok = selectAccount(request, false, nil)
	if !ok || got.ID != 2 {
		t.Fatalf("member pool should skip captcha-pending account: %+v ok=%t", got, ok)
	}
	// 会员号都被排除时不再回退到免费号（免费号读会员章只会拿到占位正文）
	if _, ok := selectAccount(map[string]any{
		"_uaa_member_accounts": []model.AccountItem{pending},
	}, false, nil); ok {
		t.Fatal("captcha-pending member pool should be empty")
	}
	if len(memberAccountsUsable(request)) != 1 {
		t.Fatalf("usable member accounts should be 1: %v", memberAccountsUsable(request))
	}
}

// 需求 3.1：切号必须同步改写已构造好的 client 凭据并清空 token/viewId，
// 否则本次解析仍会用旧账号请求。
func TestSwitchAccountRewritesClientCredentials(t *testing.T) {
	client := &uaaAPIClient{
		loginName:    "old",
		password:     "old-pass",
		token:        "old-token",
		userID:       "111",
		viewID:       "111",
		usedViewIDs:  map[string]bool{"111": true},
		viewIDPool:   []string{"111", "222"},
		poolHarvested: true,
	}
	request := map[string]any{"_uaa_account": model.AccountItem{ID: 1, LoginName: "old"}}
	next := model.AccountItem{ID: 2, Label: "会员号", LoginName: "new", Password: "new-pass", Member: true}

	if err := switchAccount(context.Background(), request, client, next); err != nil {
		t.Fatalf("switchAccount: %v", err)
	}
	if client.loginName != "new" || client.password != "new-pass" {
		t.Fatalf("client credentials not switched: %+v", client)
	}
	if client.token != "" || client.userID != "" || client.viewID != "" {
		t.Fatalf("client session state should be reset: %+v", client)
	}
	if len(client.usedViewIDs) != 0 || len(client.viewIDPool) != 0 || client.poolHarvested {
		t.Fatalf("viewId pool should be reset: %+v", client)
	}
	if request["_uaa_api_login"] != "new" {
		t.Fatalf("request login not switched: %v", request["_uaa_api_login"])
	}
}

// 需求 3.1 注：478 章节响应要打上「需人工提交图形验证码」标记，供上层暂停任务。
func TestMarkCaptchaRequiredWraps478(t *testing.T) {
	err := markCaptchaRequired(errUAACaptchaRequired)
	if !IsCaptchaRequired(err) {
		t.Fatalf("478 should be recognizable as captcha required: %v", err)
	}
	if IsCaptchaRequired(context.Canceled) {
		t.Fatal("unrelated error should not be captcha required")
	}
}

// 需求 3.2/3.3：改密只认新密码的 6–18 位长度（与 UAA 一致），不校验复杂度。
func TestValidateUaaPassword(t *testing.T) {
	for _, bad := range []string{"", "12345", strings.Repeat("a", 19)} {
		if err := ValidateUaaPassword(bad); err == nil {
			t.Fatalf("password %q should be rejected", bad)
		}
	}
	for _, ok := range []string{"123456", strings.Repeat("a", 18)} {
		if err := ValidateUaaPassword(ok); err != nil {
			t.Fatalf("password %q should be accepted: %v", ok, err)
		}
	}
}

// 2026-12-02 起取消自动取图/提交：478 只做标记，必须由人手动登录 UAA 提交验证码。
// 这里断言 worker 不再请求 /console/app/captcha 与 /console/app/checkLimitCode。
func TestWorkerNeverFetchesOrSubmitsCaptcha(t *testing.T) {
	var visited []string
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		visited = append(visited, r.URL.Path)
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{"result":"success","code":0,"model":null}`))
	}))
	defer server.Close()

	client := &uaaAPIClient{base: server.URL, bootstrap: server.URL, httpClient: server.Client()}
	// 唯一会发请求的账号运维动作是改密
	_ = client.EditPassword(context.Background(), "token", "NewPass!2026")

	raw, _ := json.Marshal(visited)
	body := string(raw)
	for _, forbidden := range []string{"/console/app/captcha", "/console/app/checkLimitCode"} {
		if strings.Contains(body, forbidden) {
			t.Fatalf("captcha endpoint must not be called anymore: %s", body)
		}
	}
}

// 改密：先用登录拿 token，再只提交 password 字段（UAA 不校验旧密码）。
func TestEditPasswordForLogsInThenSendsOnlyNewPassword(t *testing.T) {
	var submitPath string
	var form map[string][]string
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		switch r.URL.Path {
		case uaaAPILoginPath:
			_, _ = w.Write([]byte(`{"result":"success","code":0,"model":{"id":"42","token":"token-7"}}`))
		case uaaAPIPasswordEditPath:
			_ = r.ParseForm()
			submitPath = r.URL.Path
			form = r.PostForm
			if r.Header.Get("token") != "token-7" {
				t.Errorf("password edit must carry token")
			}
			_, _ = w.Write([]byte(`{"result":"success","code":0,"model":null}`))
		default:
			t.Errorf("unexpected path: %s", r.URL.Path)
		}
	}))
	defer server.Close()

	client := &uaaAPIClient{base: server.URL, bootstrap: server.URL, httpClient: server.Client()}
	if err := client.EditPasswordFor(context.Background(), "user", "old-pass", "NewPass!2026"); err != nil {
		t.Fatalf("edit password: %v", err)
	}
	if submitPath != uaaAPIPasswordEditPath {
		t.Fatalf("password path not called: %q", submitPath)
	}
	if len(form["password"]) != 1 || form["password"][0] != "NewPass!2026" {
		t.Fatalf("password field mismatch: %v", form)
	}
	// 只允许这一个字段：旧密码不该出现在请求体里
	if _, exists := form["oldPassword"]; exists {
		t.Fatal("oldPassword must not be sent to UAA")
	}
	if len(form) != 1 {
		t.Fatalf("only password field expected, got %v", form)
	}
	// 长度不合规时应当直接失败、不发请求
	if err := client.EditPasswordFor(context.Background(), "user", "old-pass", "12345"); err == nil {
		t.Fatal("short password should be rejected")
	}
}

// 注册链路已按需求 1/2 取消，这里只保留 JSON 结构断言，避免后续误加回 /console/app/register。
func TestAccountOpsDoNotCallRegister(t *testing.T) {
	var called []string
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		called = append(called, r.URL.Path)
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{"result":"success","code":0,"model":null}`))
	}))
	defer server.Close()

	client := &uaaAPIClient{base: server.URL, bootstrap: server.URL, httpClient: server.Client()}
	_ = client.EditPassword(context.Background(), "token", "NewPass!2026")
	raw, _ := json.Marshal(called)
	if strings.Contains(string(raw), "register") || strings.Contains(string(raw), "appSendCheckCode") {
		t.Fatalf("register endpoints must not be used: %s", raw)
	}
}
