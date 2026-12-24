package pixiv

import (
	"context"
	"encoding/json"
	"errors"
	"log"
	"regexp"
	"strconv"
	"strings"

	"file-sync-system/crawler-worker-go/internal/illustration"
	"file-sync-system/crawler-worker-go/internal/model"
	htmltext "file-sync-system/crawler-worker-go/internal/text"
)

var inlineToken = regexp.MustCompile(`\[uploadedimage:([0-9]+)\]|\[pixivimage:([0-9]+)(?:-([0-9]+))?\]`)

func imageURL(entry any) string {
	obj, _ := entry.(map[string]any)
	urls, _ := obj["urls"].(map[string]any)
	return firstString(urls["original"], urls["regular"], urls["1200x1200"], urls["480mw"])
}

func illustPages(ctx context.Context, session *httpSession, id string) []any {
	body, err := session.get(ctx, requestBaseURL()+"/ajax/illust/"+id+"/pages")
	if err != nil {
		return nil
	}
	env, err := parseEnvelope(body)
	var pages []any
	if err != nil || json.Unmarshal(env.Body, &pages) != nil {
		return nil
	}
	return pages
}

// 先解析全部位置，缺少地址时保留原章，避免半章替换后无法安全重试。
func inlineImages(ctx context.Context, session *httpSession, detail novelDetail) (string, []model.ChapterImage) {
	raw := htmltext.HTMLToText(detail.Content)
	if session == nil || !inlineToken.MatchString(raw) {
		return raw, nil
	}
	pages := make(map[string][]any)
	var sources []string
	for _, m := range inlineToken.FindAllStringSubmatch(raw, -1) {
		src := imageURL(detail.Embedded[m[1]])
		if id := m[2]; id != "" {
			if _, ok := pages[id]; !ok {
				pages[id] = illustPages(ctx, session, id)
			}
			page, err := strconv.Atoi(firstNonEmpty(m[3], "1"))
			if err != nil || page <= 0 || page > len(pages[id]) {
				return raw, nil
			}
			src = imageURL(pages[id][page-1])
		}
		if !strings.HasPrefix(src, "https://") && !strings.HasPrefix(src, "http://") {
			return raw, nil
		}
		sources = append(sources, src)
	}
	content := strings.TrimSpace(inlineToken.ReplaceAllString(raw, "\n[插图]\n"))
	lines := strings.Split(content, "\n")
	count := 0
	for _, line := range lines {
		switch strings.TrimSpace(line) {
		case "[插图]", "【插图】":
			count++
		}
	}
	if count != len(sources) {
		return raw, nil
	}
	return content, illustration.Collect(sources, func(src string) (illustration.CoverData, error) {
		data, err := downloadPixivCover(ctx, session, src)
		if err != nil {
			log.Printf("pixiv inline download failed novelId=%s", detail.ID)
		}
		return data, err
	})
}

// RestoreImages 只按作品 ID 重取一章，返回替换前的正文供后端比对。
func RestoreImages(ctx context.Context, id string, request map[string]any) (string, model.Chapter, error) {
	if !isNumericID(id) {
		return "", model.Chapter{}, errors.New("无效的 Pixiv 作品 ID")
	}
	session, err := newHTTPSession(request)
	if err != nil {
		return "", model.Chapter{}, err
	}
	body, err := session.get(ctx, detailURL(id))
	if err != nil {
		return "", model.Chapter{}, err
	}
	detail, err := parseNovelDetail(id, body)
	if err != nil {
		return "", model.Chapter{}, err
	}
	return htmltext.HTMLToText(detail.Content), buildPixivChapter(ctx, session, detail, 1), nil
}
