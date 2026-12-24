package uaa

import (
	"context"
	"crypto/sha256"
	"encoding/base64"
	"encoding/hex"
	"fmt"
	"html"
	"io"
	"log"
	"net/http"
	"regexp"
	"strings"

	"file-sync-system/crawler-worker-go/internal/illustration"
	"file-sync-system/crawler-worker-go/internal/model"
)

var (
	// UAA 正文里的图片行形如 <img src='https://cdn.uameta.ai/.../xxx.png'/>，
	// 双引号、无引号、UBB、Markdown 与裸 URL 一并兼容。
	imgSrcRe      = regexp.MustCompile(`(?i)<img[^>]*\ssrc\s*=\s*['"]?([^'"\s>]+)['"]?[^>]*>`)
	ubbImgRe      = regexp.MustCompile(`(?i)\[img\]([^\s\[\]]+)\[/img\]`)
	markdownImgRe = regexp.MustCompile(`!\[[^\]]*\]\(([^)\s]+)\)`)
	bareURLRe     = regexp.MustCompile(`(?i)^https?://[^\s<>"']+$`)
	imagePathRe   = regexp.MustCompile(`(?i)\.(jpe?g|png|gif|webp|bmp|avif)(\?|$)|\/(image|images|pic|pics|picture|resource|upload|cover)s?\/`)
)

// DownloadImage 用给定 HTTP 客户端全量下载图片并转成 base64，不设大小上限。
// 封面与正文图片共用；非图片响应或网络错误返回 error，由调用方决定降级方式。
// headers 为可选附加请求头（如图片 CDN 需要的 Referer / Cookie），传 nil 即可。
// 采集链路与 worker 的 /internal/image/download 共用本实现，保证代理与图片识别行为一致。
func DownloadImage(ctx context.Context, client *http.Client, rawURL string, headers map[string]string) (CoverData, error) {
	rawURL = strings.TrimSpace(rawURL)
	if rawURL == "" || client == nil {
		return CoverData{}, fmt.Errorf("empty image url or nil http client")
	}
	if !isLikelyImageURL(rawURL) {
		return CoverData{}, fmt.Errorf("not an image url: %s", rawURL)
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, rawURL, nil)
	if err != nil {
		return CoverData{}, err
	}
	req.Header.Set("Accept", imageAccept)
	req.Header.Set("User-Agent", defaultUA)
	for key, value := range headers {
		if strings.TrimSpace(key) != "" && strings.TrimSpace(value) != "" {
			req.Header.Set(key, value)
		}
	}
	resp, err := client.Do(req)
	if err != nil {
		return CoverData{}, err
	}
	defer resp.Body.Close()
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return CoverData{}, fmt.Errorf("image HTTP %d: %s", resp.StatusCode, rawURL)
	}
	body, err := io.ReadAll(resp.Body)
	if err != nil {
		return CoverData{}, err
	}
	contentType := imageContentType(resp.Header.Get("Content-Type"), body)
	if contentType == "" {
		return CoverData{}, fmt.Errorf("non-image response %s: %s", resp.Header.Get("Content-Type"), rawURL)
	}
	hash := sha256.Sum256(body)
	return CoverData{
		Base64:    base64.StdEncoding.EncodeToString(body),
		MimeType:  contentType,
		SizeBytes: len(body),
		Hash:      hex.EncodeToString(hash[:]),
	}, nil
}

func isLikelyImageURL(raw string) bool {
	if !bareURLRe.MatchString(raw) {
		return false
	}
	return imagePathRe.MatchString(raw)
}

// findInlineImageURL 从一行正文里提取图片地址；非图片行返回空串。
func findInlineImageURL(line string) string {
	for _, re := range []*regexp.Regexp{imgSrcRe, ubbImgRe, markdownImgRe} {
		if match := re.FindStringSubmatch(line); len(match) > 1 {
			return strings.TrimSpace(match[1])
		}
	}
	if bareURLRe.MatchString(line) && isLikelyImageURL(line) {
		return line
	}
	return ""
}

// Keep one ordered image entry per marker, even for repeated URLs and failed downloads.
func inlineChapterImages(lines []string, fetch func(string) (CoverData, error)) ([]string, []string, []model.ChapterImage) {
	textLines := make([]string, 0, len(lines))
	htmlParts := make([]string, 0, len(lines))
	var sources []string
	for _, raw := range lines {
		line := strings.TrimSpace(raw)
		if line == "" {
			continue
		}
		src := html.UnescapeString(findInlineImageURL(line))
		if src == "" {
			textLines = append(textLines, line)
			htmlParts = append(htmlParts, "<p>"+html.EscapeString(line)+"</p>")
			continue
		}
		sources = append(sources, src)
		textLines = append(textLines, "[插图]")
		htmlParts = append(htmlParts, `<p><img src="`+html.EscapeString(src)+`" alt="插图" loading="lazy" /></p>`)
	}
	return textLines, htmlParts, illustration.Collect(sources, fetch)
}

// inlineHTMLImages 把 HTML 分支解析出的 content_html 里的外链 img 全量下载并内嵌为 data URL。
// 同一 URL 只下载一次；下载失败保留原标签，由前端图片代理兜底。
func inlineHTMLImages(rawHTML string, fetch func(string) (CoverData, error)) string {
	if rawHTML == "" || fetch == nil {
		return rawHTML
	}
	cache := map[string]string{}
	return imgSrcRe.ReplaceAllStringFunc(rawHTML, func(tag string) string {
		match := imgSrcRe.FindStringSubmatch(tag)
		if len(match) < 2 {
			return tag
		}
		src := match[1]
		if strings.HasPrefix(src, "data:") {
			return tag
		}
		replacement, cached := cache[src]
		if !cached {
			data, err := fetch(src)
			if err != nil {
				log.Printf("uaa html image download failed url=%s err=%v", src, err)
				cache[src] = src
				return tag
			}
			replacement = "data:" + data.MimeType + ";base64," + data.Base64
			cache[src] = replacement
		}
		if replacement == src {
			return tag
		}
		return strings.Replace(tag, src, replacement, 1)
	})
}
