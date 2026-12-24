package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.dto.NovelArticleDetailDTO;
import com.synccloud.filesync.dto.NovelChapterSummaryDTO;
import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.media.ImageObjectKey;
import com.synccloud.filesync.media.MediaObjectResolver;
import com.synccloud.filesync.service.NovelArticleService;
import com.synccloud.filesync.service.NovelCoverService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Reader 书源公开端点。
 * 所有 URL 返回绝对地址，与《Reader 书源方式推送验证总结》验证成功的格式一致。
 */
@Slf4j
@RestController
@RequestMapping("/public/reader")
@RequiredArgsConstructor
public class ReaderPublicController {

    private final NovelArticleService articleService;
    private final NovelCoverService coverService;
    private final MediaObjectResolver mediaObjectResolver;

    private String chapterHtml(NovelChapter chapter, HttpServletRequest req) {
        String html = chapter.getContentHtml();
        if (html != null && !html.isBlank()) {
            return html;
        }
        List<ImageObjectKey> keys = mediaObjectResolver.parseKeys(chapter.getImageObjectKeys());
        String text = chapter.getContentText() == null ? "" : chapter.getContentText();
        if (text.isBlank() && keys.isEmpty()) {
            return "";
        }
        StringBuilder builder = new StringBuilder();
        for (String paragraph : text.split("\\R{2,}")) {
            String value = paragraph.trim();
            if (!value.isEmpty()) {
                builder.append("<p>").append(value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"))
                        .append("</p>");
            }
        }
        String prefix = baseUrl(req).replace("/public/reader", "/media/object?key=");
        for (ImageObjectKey key : keys) {
            if (key.objectKey() == null || key.objectKey().isBlank()) continue;
            builder.append("<p><img src=\"").append(prefix)
                    .append(java.net.URLEncoder.encode(key.objectKey(), java.nio.charset.StandardCharsets.UTF_8))
                    .append("\"/></p>");
        }
        return builder.toString();
    }

    private String baseUrl(HttpServletRequest req) {
        String scheme = req.getScheme();
        String host = req.getHeader("Host");
        if (host == null || host.isBlank()) {
            host = req.getServerName();
            int port = req.getServerPort();
            if (port != 80 && port != 443) host += ":" + port;
        }
        return scheme + "://" + host + "/api/public/reader";
    }

    /**
     * 书源根路径，Reader 应用会请求此 URL 来验证/浏览书源。
     */
    @GetMapping({"/", ""})
    public ApiResponse<Map<String, String>> index() {
        return ApiResponse.success(Map.of(
                "name", "SyncCloud 书源",
                "version", "1.0.0",
                "searchUrl", "/api/public/reader/search?keyword={keyword}"
        ));
    }

    @GetMapping("/search")
    public ApiResponse<List<Map<String, Object>>> search(@RequestParam String keyword,
                                                          HttpServletRequest req) {
        String base = baseUrl(req);
        var page = articleService.search(keyword, null, null, null, null, null,
                PageRequest.of(0, 50));
        List<Map<String, Object>> books = page.getContent().stream()
                .map(article -> {
                    NovelArticleDetailDTO detail = articleService.getDetail(article.getId());
                    String id = String.valueOf(detail.getId());
                    return Map.<String, Object>of(
                            "name", detail.getTitle() != null ? detail.getTitle() : "",
                            "author", detail.getAuthor() != null ? detail.getAuthor() : "",
                            "kind", detail.getCategory() != null ? detail.getCategory() : "",
                            "intro", detail.getIntro() != null ? detail.getIntro() : "",
                            "latestChapterTitle", detail.getLatestChapter() != null
                                    ? detail.getLatestChapter().getTitle() : "",
                            "bookUrl", base + "/novels/" + id + "/info",
                            // 只要有可能拿到封面就走字节端点：端点会对未回填的存量按 cover_url 懒下载写回，
                            // 避免把可能被防盗链拦的外链直接交给 Reader。
                            "coverUrl", (detail.getCoverBase64() != null || detail.getCoverUrl() != null)
                                    ? base + "/novels/" + id + "/cover" : "",
                            "wordCount", detail.getWordCount() != null ? detail.getWordCount().toString() : ""
                    );
                })
                .toList();
        return ApiResponse.success(books);
    }

    @GetMapping("/novels/{articleId}/info")
    public Map<String, Object> novelInfo(@PathVariable Long articleId,
                                          HttpServletRequest req) {
        String base = baseUrl(req);
        NovelArticleDetailDTO detail = articleService.getDetail(articleId);
        String id = String.valueOf(articleId);
        return Map.<String, Object>of(
                "name", detail.getTitle() != null ? detail.getTitle() : "",
                "author", detail.getAuthor() != null ? detail.getAuthor() : "",
                "kind", detail.getCategory() != null ? detail.getCategory() : "",
                "intro", detail.getIntro() != null ? detail.getIntro() : "",
                "latestChapterTitle", detail.getLatestChapter() != null
                        ? detail.getLatestChapter().getTitle() : "",
                "wordCount", detail.getWordCount() != null ? detail.getWordCount().toString() : "",
                "tocUrl", base + "/novels/" + id + "/toc",
                "coverUrl", (detail.getCoverBase64() != null || detail.getCoverUrl() != null)
                        ? base + "/novels/" + id + "/cover" : ""
        );
    }

    @GetMapping("/novels/{articleId}/toc")
    public Map<String, Object> toc(@PathVariable Long articleId,
                                    HttpServletRequest req) {
        String base = baseUrl(req);
        String id = String.valueOf(articleId);
        List<NovelChapterSummaryDTO> chapters = articleService.listChapters(articleId);
        List<Map<String, Object>> tocList = chapters.stream()
                .map(ch -> Map.<String, Object>of(
                        "title", ch.getTitle() != null ? ch.getTitle() : "第 " + ch.getChapterNo() + " 章",
                        "url", base + "/novels/" + id + "/chapters/" + ch.getId()
                ))
                .toList();
        log.info("TOC 返回 {} 章: articleId={}", tocList.size(), articleId);
        return Map.of("chapters", tocList);
    }

    @GetMapping("/novels/{articleId}/chapters/{chapterId}")
    public Map<String, String> chapter(@PathVariable Long articleId,
                                        @PathVariable Long chapterId,
                                        HttpServletRequest req) {
        NovelChapter chapter = articleService.getChapter(articleId, chapterId);
        return Map.of(
                "title", chapter.getTitle() != null ? chapter.getTitle() : "",
                "content", chapter.getContentText() != null ? chapter.getContentText() : "",
                // content_html 可能已整体迁移到对象存储：缺失时按文本 + object key 重建一份，
                // 保证外部书源把正文规则指向 contentHtml 时不会拿到空串。
                "contentHtml", chapterHtml(chapter, req)
        );
    }

    /**
     * 书源封面：直接输出图片字节，与 /api/novels/{id}/cover 同一份数据。
     * 旧实现返回 {type,src} JSON，Reader 把 coverUrl 当图片加载会失败，这里改为真实图片响应。
     */
    @GetMapping("/novels/{articleId}/cover")
    public ResponseEntity<byte[]> cover(@PathVariable Long articleId) {
        return coverService.loadCover(articleId)
                .map(payload -> ResponseEntity.ok()
                        .contentType(MediaType.parseMediaType(payload.contentType()))
                        .cacheControl(CacheControl.maxAge(Duration.ofDays(7)))
                        .body(payload.bytes()))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
