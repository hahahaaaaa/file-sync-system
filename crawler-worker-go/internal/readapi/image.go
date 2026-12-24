package readapi

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"net"
	"net/http"
	"net/url"
	"strings"
	"time"

	"file-sync-system/crawler-worker-go/internal/adapter/uaa"
	"file-sync-system/crawler-worker-go/internal/httpx"
)

const (
	// 图片下载与在线阅读分开预算：封面动辄 2~3MB、CDN 单张 7~11s，给足 60s 预算；
	// 仍不占用阅读接口的并发名额。
	imageDownloadTimeout = 60 * time.Second
	imageMaxConcurrent   = 8
)

// imageRequest 由后端 NovelCoverService 发起。proxy / proxySource 由后端按站点
// 「站点代理 > 兼容站点范围 > 直连」解析后随内部请求下发，worker 不读环境变量代理。
type imageRequest struct {
	URL         string `json:"url"`
	SiteCode    string `json:"siteCode"`
	Proxy       string `json:"proxy"`
	ProxySource string `json:"proxySource"`
	Referer     string `json:"referer"`
	Cookie      string `json:"cookie"`
}

// handleImageDownload 全量下载一张图片（封面或正文插图）并以 base64 返回。
// 复用采集侧 uaa.DownloadImage：imageContentType 按文件头兜底、sha256、不设大小上限。
func (s *Server) handleImageDownload(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeError(w, http.StatusMethodNotAllowed, "只支持 POST")
		return
	}
	var body imageRequest
	decoder := json.NewDecoder(http.MaxBytesReader(w, r.Body, maxBodyBytes))
	if err := decoder.Decode(&body); err != nil && !errors.Is(err, io.EOF) {
		writeError(w, http.StatusBadRequest, "请求体不是合法 JSON: "+err.Error())
		return
	}
	target := strings.TrimSpace(body.URL)
	if err := assertPublicImageURL(target); err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}

	ctx, cancel := context.WithTimeout(r.Context(), imageDownloadTimeout)
	defer cancel()

	// 排队而不是直接 503：列表一屏会同时触发多张封面懒回填，立即拒绝会让卡片随机加载失败。
	// 信号量限流仍在，拿不到名额时最多等满预算后返回 504，由前端回落图片代理。
	select {
	case s.imageSem <- struct{}{}:
		defer func() { <-s.imageSem }()
	case <-ctx.Done():
		writeError(w, http.StatusGatewayTimeout, "图片下载排队超时")
		return
	}

	client := s.imageClient(body.Proxy)
	headers := map[string]string{}
	if strings.TrimSpace(body.Referer) != "" {
		headers["Referer"] = strings.TrimSpace(body.Referer)
	}
	if strings.TrimSpace(body.Cookie) != "" {
		headers["Cookie"] = strings.TrimSpace(body.Cookie)
	}
	if len(headers) == 0 {
		headers = nil
	}

	data, err := uaa.DownloadImage(ctx, client, target, headers)
	if err != nil {
		// 只打站点、来源与代理摘要，绝不输出代理密码或图片 URL 里的敏感参数。
		log.Printf("image download failed site=%s source=%s proxy=%s err=%v",
			body.SiteCode, body.ProxySource,
			httpx.ProxyLabel(map[string]any{"_http_proxy": body.Proxy}), err)
		writeError(w, http.StatusBadGateway, "图片下载失败: "+err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"base64":    data.Base64,
		"mimeType":  data.MimeType,
		"sizeBytes": data.SizeBytes,
		"hash":      data.Hash,
	})
}

// imageClient 按有效代理缓存 http.Client。Transport.Proxy 由 httpx.ProxyFuncFor 显式设置，
// 空代理返回 nil（真直连），避免 Go DefaultTransport 偷偷读环境变量代理。
func (s *Server) imageClient(proxy string) *http.Client {
	key := strings.TrimSpace(proxy)
	s.mu.Lock()
	defer s.mu.Unlock()
	if cached, ok := s.imageClients[key]; ok {
		return cached
	}
	client := &http.Client{
		Transport: &http.Transport{Proxy: httpx.ProxyFuncFor(key)},
		Timeout:   imageDownloadTimeout,
	}
	s.imageClients[key] = client
	return client
}

// assertPublicImageURL 基础 SSRF 守卫：委托到 worker 后，后端内核的 ReaderSsrfGuard
// 不再经过，这里至少挡住非 http(s) 与内网/回环目标。DNS rebinding 不在本层处理。
func assertPublicImageURL(raw string) error {
	parsed, err := url.Parse(raw)
	if err != nil || parsed.Host == "" {
		return fmt.Errorf("图片 URL 不合法")
	}
	if parsed.Scheme != "http" && parsed.Scheme != "https" {
		return fmt.Errorf("只支持 http/https 图片 URL")
	}
	host := parsed.Hostname()
	if strings.EqualFold(host, "localhost") {
		return fmt.Errorf("图片 URL 不允许指向本机")
	}
	if ip := net.ParseIP(host); ip != nil &&
		(ip.IsLoopback() || ip.IsPrivate() || ip.IsLinkLocalUnicast() ||
			ip.IsLinkLocalMulticast() || ip.IsUnspecified()) {
		return fmt.Errorf("图片 URL 不允许指向内网地址")
	}
	return nil
}
