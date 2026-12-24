# 爬虫 Cookie 公共组件

`crawler-worker-go` 里需要携带站点 Cookie 的抓取（SIS001 的 HTTP 直连、后续新增站点）统一走这套组件，不再各自读环境变量、各自处理 403。

## 组件构成

| 位置 | 作用 |
|------|------|
| `internal/httpx/cookie.go` | `CookieSource`（Cookie 来源）、`CookieProvider`（TTL 缓存 + 强制刷新 + 来源失败时回退旧缓存）、`StaticCookieSource`（环境变量兜底） |
| `internal/httpx/fetch.go` | `Fetcher`：带 Cookie / UA / 代理发请求；命中验证页时刷新 Cookie 重试一次 |
| `internal/browser/cookies.go` | `ReadSiteCookies(ctx, cfg, siteCode, domain)`：通过 CloakBrowser Manager 的 CDP 读取现有 profile 的 Cookie（connectOverCDP，读完断开，不启动新浏览器）；`CDPCookieSource` 把其适配成 `httpx.CookieSource`；`ReadProfileSession` 用同一连接读取 UA / `Accept-Language` / Client Hints |
| `internal/adapter/adapter.go` | `HTTPCookieSite` 接口（`HTTPCookieDomain() string`）、`CookieFunc` |
| `internal/config/config.go` | `Config.SiteCookie(siteCode)`：按站点返回环境变量兜底 Cookie |
| `internal/pipeline/pipeline.go` | HTTP 直连模式统一注入 `_http_cookie_provider`（`*httpx.CookieProvider`）、`_http_cookie`（兜底）、`_http_user_agent` 与 `_http_headers`（CDP 实时读取） |

和 UAA 的关系：UAA 走浏览器模式，`httpSession` 从 `page.Context().Cookies()` 实时读取并在 403 时 `refreshCookies`；本组件把同样的「读 profile Cookie + 过期刷新」能力抽出来，供不启浏览器的 HTTP 直连适配器复用。

## 请求头也必须来自 CDP（2026-10-25 修正）

Cookie 和**请求头**必须同源，都取浏览器实时值：

- `pipeline` 在会话包没有 UA 时调用 `browser.ReadProfileSession`，通过 CDP 读取 `navigator.userAgent`、`navigator.languages`、`navigator.userAgentData`，生成 `User-Agent` / `Accept-Language` / `sec-ch-ua` / `sec-ch-ua-mobile` / `sec-ch-ua-platform` 注入 `_http_headers`；
- `httpx.Fetcher.Headers` 在默认头之后覆盖，保证发出的头与签发 `cf_clearance` 的浏览器完全一致；
- **禁止在代码里写死 UA**。实测同一批 Cookie、同一代理、同一个 URL：

  | UA | 结果 |
  |----|------|
  | profile 真实 UA `Chrome/155.0.0.0` | `200`，正文正常 |
  | 写死常量 `Chrome/146.0.0.0` | `403`，`Just a moment...` |
  | 不发 UA（Go 默认） | `403`，`Just a moment...` |

  说明 TLS 指纹不是瓶颈，UA 不一致就会让人机验证失效；原先写死的 `DefaultHTTPUserAgent` 常量已删除。


## 已有站点

| 站点 | 域名 | 兜底配置 |
|------|------|----------|
| sis001 | `sis001` | `CRAWLER_SIS001_COOKIE`（**可留空**，仅 CDP 读不到时才用） |

## 关键约定（2026-10-23 修正）

Cookie **以运行时实时读取为准**，环境变量只是兜底，不允许成为启动/走直连的前置条件：

- 站点参数 `useBrowser` 为 `false`（默认）时走 HTTP 直连；此时不要求 `CRAWLER_SIS001_COOKIE` 环境变量；
- `pipeline` 先创建 `httpx.CookieProvider`（`browser.CDPCookieSource`）再决定是否走直连，所以「有实时来源」即可直连；
- 适配器的 `UseDirectHTTP` 判定：站点参数 `useBrowser=false` 且（有 `_http_cookie_provider` 或兜底 Cookie 非空）；
- 命中验证页时 `httpx.Fetcher` 会强制刷新一次（重新从 profile 读 Cookie）再重试；
- 刷新后仍是验证页时调用 `Fetcher.Recover`：用所选 profile 打开页面过验证（**只用 xdotool OS 点击**，不回退 CDP）→ 回读 Cookie → `CookieProvider.Store` 覆盖缓存后重试；自动点击不行则转人工等待（10 分钟），失败后 3 分钟冷却；
- 真的读不到 Cookie 时的报错会指向 **任务所选 CloakBrowser 会话**（例如 `213962e7-…`），不再写死某个 `crawler-<site>-*` 名字，也不再提示去改环境变量。

## 接入新站点（5 步）

1. 适配器实现 `HTTPCookieDomain()`，返回 Cookie 域名片段（如 `"sis001"`）：

```go
func (a *Adapter) HTTPCookieDomain() string { return "newsite" }
```

2. 在 `Config.SiteCookie` 里登记该站点的环境变量兜底 Cookie：

```go
case "newsite":
    return c.NewsiteCookie
```

3. 适配器的 `FetchHTTP` 直接用 `httpx.Fetcher`，验证页判定交给站点自己的方法：

```go
fetcher := &httpx.Fetcher{
    UserAgent:   request["_http_user_agent"].(string),
    Proxy:       request["_http_proxy"].(string),
    Cookies:     request["_http_cookie_provider"].(*httpx.CookieProvider),
    IsChallenge: a.looksLikeChallengePage,
    Referer:     BaseURL + "/",
}
body, status, err := fetcher.Get(ctx, rawURL)
```

4. pipeline 无需改动：只要适配器同时实现 `adapter.DirectHTTPAdapter` 和 `adapter.HTTPCookieSite`，就会自动注入 Cookie 组件。
5. 站点需要在 CloakBrowser 里有一个可用的 profile（同名/同站点 profile 会被复用），组件通过 Manager 的 `/api/profiles/{id}/cdp` 读取 Cookie。

## 行为说明

- Cookie 默认缓存 10 分钟；正常请求直接命中缓存，不产生 CDP 开销。
- 收到验证页（由 `IsChallenge` 判断）时强制刷新一次并重试；刷新失败则沿用旧缓存，不直接让任务失败。
- 浏览器 profile 本身被 Cloudflare 挑战时，刷新出来的 Cookie 仍会 403，此时需要人工在 CloakBrowser 页面过一次验证；组件会在日志里体现刷新失败，业务层收到 `verification.RequiredError`。
- 线上实测（2026-10-23）：把 `.env` 里的 `CRAWLER_SIS001_COOKIE` 清空、只保留 `HTTP_ENABLED=true` 与 UA，重启 worker 后重爬任务依然 `SUCCESS`，日志出现 `direct HTTP mode`，说明 Cookie 完全来自 profile 的实时读取。

## 相关日志

```text
crawler-worker-go direct HTTP mode taskId=… site=…
crawler-worker-go sis001 cookie refreshed from manager length=…
```

## 测试

```bash
cd crawler-worker-go
go test ./internal/httpx ./internal/adapter/sis001 ./internal/pipeline
```

覆盖：缓存命中、强制刷新、来源异常回退旧 Cookie、验证页刷新后重试、静态兜底 Cookie 注入。

