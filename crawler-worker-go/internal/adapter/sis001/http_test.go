package sis001

import (
	"context"
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"file-sync-system/crawler-worker-go/internal/httpx"
	"file-sync-system/crawler-worker-go/internal/model"
	"file-sync-system/crawler-worker-go/internal/verification"
)

const httpTestListHTML = `<html><body>
<table summary="forum_322" id="forum_322">
  <tbody id="normalthread_100"><tr>
    <td class="folder"></td>
    <td class="icon"></td>
    <td class="subject"><span id="thread_100"><a href="thread-100-1-1.html">【HTTP测试】第1章</a></span></td>
    <td class="author"><cite><a href="space-uid-1.html">楼主</a></cite><em>2026-10-1 10:00</em></td>
    <td class="lastpost"><em><a href="redirect.php?tid=100">2026-10-2 11:00</a></em></td>
  </tr></tbody>
</table>
</body></html>`

func httpTestThreadHTML() string {
	body := strings.Repeat("侯兆霖走上讲台，掌声雷动，这是江洲港最重要的一天。", 60)
	return `<html><head><title>【HTTP测试】第1章 - 文学作者区 - SiS001! Board</title></head><body>
<h1>[其他作者] 【HTTP测试】第1章</h1>
<table><tr>
  <td class="postauthor"><a href="space-uid-1.html">楼主</a></td>
  <td><div id="postmessage_1">初冬的江洲港，海风冰凉，滨海空地上却是一派热火朝天。<br>` + body + `</div></td>
</tr></table>
</body></html>`
}

func TestDirectHTTPDiscoverAndParse(t *testing.T) {
	var gotCookie, gotUserAgent string
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/forum/forum-322-1.html":
			gotCookie = r.Header.Get("Cookie")
			gotUserAgent = r.Header.Get("User-Agent")
			_, _ = fmt.Fprint(w, httpTestListHTML)
		case "/forum/thread-100-1-1.html":
			_, _ = fmt.Fprint(w, httpTestThreadHTML())
		default:
			t.Fatalf("unexpected path: %s", r.URL.Path)
		}
	}))
	defer server.Close()

	adapter := New()
	request := map[string]any{
		"_http_direct_enabled": true,
		"_http_cookie":         "cf_clearance=test; cdb2_sid=abc",
		"_http_user_agent":     "UA-SIS001-Test",
	}
	refs, err := adapter.DiscoverDetails(context.Background(), nil, server.URL+"/forum/forum-322-1.html", request)
	if err != nil {
		t.Fatalf("discover: %v", err)
	}
	if len(refs) != 1 || refs[0].SourceID != "100" {
		t.Fatalf("unexpected refs: %#v", refs)
	}
	if gotCookie != "cf_clearance=test; cdb2_sid=abc" || gotUserAgent != "UA-SIS001-Test" {
		t.Fatalf("unexpected headers: cookie=%q ua=%q", gotCookie, gotUserAgent)
	}

	ref := refs[0]
	ref.SourceURL = server.URL + "/forum/thread-100-1-1.html"
	articles, err := adapter.ParseDetail(context.Background(), nil, ref, request)
	if err != nil {
		t.Fatalf("parse detail: %v", err)
	}
	if len(articles) != 1 {
		t.Fatalf("unexpected articles: %d", len(articles))
	}
	article := articles[0]
	if article.Title != "HTTP测试" || article.WordCount < 1000 {
		t.Fatalf("unexpected article: title=%q words=%d", article.Title, article.WordCount)
	}
	if strings.Contains(article.ContentText, "不满一行") {
		t.Fatalf("unexpected content")
	}
}

func TestDirectHTTPChallengeReturnsVerificationError(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "text/html")
		w.WriteHeader(http.StatusForbidden)
		_, _ = fmt.Fprint(w, `<html><head><title>Just a moment...</title></head>
<body><script src="/cdn-cgi/challenge-platform/h/b/orchestrate/jsch/v1"></script></body></html>`)
	}))
	defer server.Close()

	adapter := New()
	request := map[string]any{
		"_http_direct_enabled": true,
		"_http_cookie":         "cf_clearance=expired",
	}
	_, err := adapter.DiscoverDetails(context.Background(), nil, server.URL+"/forum/forum-322-1.html", request)
	if err == nil || !verification.IsRequiredError(err) {
		t.Fatalf("expected verification error, got %v", err)
	}
}

func TestUseDirectHTTPRequiresCookie(t *testing.T) {
	adapter := New()
	if adapter.UseDirectHTTP(map[string]any{"_http_direct_enabled": true}) {
		t.Fatal("direct http should be disabled without cookie")
	}
	if !adapter.UseDirectHTTP(map[string]any{"_http_direct_enabled": true, "_http_cookie": "cf_clearance=x"}) {
		t.Fatal("direct http should be enabled with cookie")
	}
	if adapter.UseDirectHTTP(map[string]any{"_http_direct_enabled": false, "_http_cookie": "cf_clearance=x"}) {
		t.Fatal("direct http should respect the disabled flag")
	}
	_ = model.DetailRef{}
}

func TestFetchHTTPAcceptsNormalPageWithChallengeScript(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		_, _ = fmt.Fprint(w, `<html><head><title>【狙击妈妈】 - 长篇收藏区</title>
<script src="/cdn-cgi/challenge-platform/scripts/jsd/main.js"></script></head>
<body><div id="postmessage_1">正常正文</div></body></html>`)
	}))
	defer server.Close()

	adapter := New()
	request := map[string]any{
		"_http_direct_enabled": true,
		"_http_cookie":         "cf_clearance=ok",
	}
	pageHTML, err := adapter.FetchHTTP(context.Background(), server.URL+"/forum/thread-1-1-1.html", request)
	if err != nil {
		t.Fatalf("normal page with challenge script should pass: %v", err)
	}
	if !strings.Contains(pageHTML, "postmessage_1") {
		t.Fatalf("unexpected body: %q", pageHTML)
	}
}

func TestLooksLikeChallengePageClassifiesPages(t *testing.T) {
	adapter := New()
	notice := `<html><body>提示信息 未定义操作，请返回。<a href="javascript:history.back()">点击这里返回上一页</a></body></html>`
	if adapter.looksLikeChallengePage(notice) {
		t.Fatal("forum notice page should not be treated as challenge")
	}
	normal := `<html><head><script src="/cdn-cgi/challenge-platform/scripts/jsd/main.js"></script></head>
<body><div id="postmessage_1">正文</div></body></html>`
	if adapter.looksLikeChallengePage(normal) {
		t.Fatal("normal page with challenge script should not be treated as challenge")
	}
	challenge := `<html><head><title>Just a moment...</title></head>
<body><div id="challenge-form"></div><script src="/cdn-cgi/challenge-platform/h/b/orchestrate/jsch/v1"></script></body></html>`
	if !adapter.looksLikeChallengePage(challenge) {
		t.Fatal("real challenge page should be detected")
	}
}

func TestFetchHTTPAcceptsForumNoticePage(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		_, _ = fmt.Fprint(w, `<html><body>提示信息 未定义操作，请返回。</body></html>`)
	}))
	defer server.Close()

	adapter := New()
	request := map[string]any{"_http_direct_enabled": true, "_http_cookie": "cf_clearance=ok"}
	pageHTML, err := adapter.FetchHTTP(context.Background(), server.URL+"/forum/thread-1-11-1.html", request)
	if err != nil {
		t.Fatalf("notice page should not fail: %v", err)
	}
	if !strings.Contains(pageHTML, "未定义操作") {
		t.Fatalf("unexpected body: %q", pageHTML)
	}
}

func TestFetchHTTPRefreshesCookieViaProviderOnChallenge(t *testing.T) {
	cookies := make([]string, 0, 2)
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		cookies = append(cookies, r.Header.Get("Cookie"))
		if len(cookies) == 1 {
			w.WriteHeader(http.StatusForbidden)
			_, _ = fmt.Fprint(w, `<html><head><title>Just a moment...</title></head><body></body></html>`)
			return
		}
		_, _ = fmt.Fprint(w, `<html><body><div id="postmessage_1">正文</div></body></html>`)
	}))
	defer server.Close()

	adapter := New()
	provider := httpx.NewCookieProvider(&sequenceCookieSource{values: []string{"cf_clearance=old", "cf_clearance=new"}}, time.Hour)
	request := map[string]any{
		"_http_direct_enabled":  true,
		"_http_cookie_provider": provider,
	}
	pageHTML, err := adapter.FetchHTTP(context.Background(), server.URL+"/forum/thread-1-1-1.html", request)
	if err != nil {
		t.Fatalf("fetch: %v", err)
	}
	if len(cookies) != 2 || cookies[1] != "cf_clearance=new" {
		t.Fatalf("cookie not refreshed: %#v", cookies)
	}
	if !strings.Contains(pageHTML, "postmessage_1") {
		t.Fatalf("unexpected body: %q", pageHTML)
	}
}

type sequenceCookieSource struct {
	values []string
	index  int
}

func (s *sequenceCookieSource) Load(context.Context) (string, error) {
	if s.index >= len(s.values) {
		return s.values[len(s.values)-1], nil
	}
	value := s.values[s.index]
	s.index++
	return value, nil
}
