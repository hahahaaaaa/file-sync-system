package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.dto.NovelArticleDetailDTO;
import com.synccloud.filesync.dto.NovelChapterSummaryDTO;
import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.service.NovelArticleService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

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
                            "coverUrl", detail.getCoverBase64() != null
                                    ? base + "/novels/" + id + "/cover"
                                    : (detail.getCoverUrl() != null ? detail.getCoverUrl() : ""),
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
                "coverUrl", detail.getCoverBase64() != null
                        ? base + "/novels/" + id + "/cover"
                        : (detail.getCoverUrl() != null ? detail.getCoverUrl() : "")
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
                                        @PathVariable Long chapterId) {
        NovelChapter chapter = articleService.getChapter(articleId, chapterId);
        return Map.of(
                "title", chapter.getTitle() != null ? chapter.getTitle() : "",
                "content", chapter.getContentText() != null ? chapter.getContentText() : ""
        );
    }

    @GetMapping("/novels/{articleId}/cover")
    public Map<String, String> cover(@PathVariable Long articleId) {
        NovelArticleDetailDTO detail = articleService.getDetail(articleId);
        if (detail.getCoverBase64() != null) {
            String mime = detail.getCoverMimeType() != null ? detail.getCoverMimeType() : "image/jpeg";
            String src = detail.getCoverBase64().startsWith("data:")
                    ? detail.getCoverBase64()
                    : "data:" + mime + ";base64," + detail.getCoverBase64();
            return Map.of("type", "dataUrl", "src", src);
        }
        return Map.of("type", "url", "src",
                detail.getCoverUrl() != null ? detail.getCoverUrl() : "");
    }
}
