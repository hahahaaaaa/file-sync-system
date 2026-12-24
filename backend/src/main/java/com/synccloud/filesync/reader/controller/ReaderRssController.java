package com.synccloud.filesync.reader.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.reader.dto.PageResult;
import com.synccloud.filesync.reader.dto.RssArticleDTO;
import com.synccloud.filesync.reader.dto.RssSourceDTO;
import com.synccloud.filesync.reader.service.RssService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** G33 RSS 订阅源与文章接口（A8：不做鉴权、仅内网使用）。 */
@RestController
@RequestMapping("/reader/rss")
@RequiredArgsConstructor
public class ReaderRssController {

    private final RssService rssService;

    @GetMapping("/sources")
    public ApiResponse<List<RssSourceDTO>> sources() {
        return ApiResponse.success(rssService.listSources());
    }

    @PostMapping("/sources")
    public ApiResponse<RssSourceDTO> saveSource(@RequestBody RssSourceDTO body) {
        return ApiResponse.success("已保存", rssService.saveSource(body));
    }

    @DeleteMapping("/sources/{id}")
    public ApiResponse<Void> deleteSource(@PathVariable Long id) {
        rssService.deleteSource(id);
        return ApiResponse.success(null);
    }

    @PostMapping("/sources/{id}/refresh")
    public ApiResponse<RssService.RefreshReport> refresh(@PathVariable Long id) {
        return ApiResponse.success("刷新完成", rssService.refresh(id));
    }

    @GetMapping("/articles")
    public ApiResponse<PageResult<RssArticleDTO>> articles(
            @RequestParam(required = false) Long sourceId,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(rssService.listArticles(sourceId, keyword, page, size));
    }

    @GetMapping("/articles/{id}")
    public ApiResponse<RssArticleDTO> article(@PathVariable Long id) {
        return ApiResponse.success(rssService.getArticle(id));
    }

    /** 按文章链接抓取正文并回写，前端阅读区直接渲染返回的 HTML。 */
    @PostMapping("/articles/{id}/content")
    public ApiResponse<String> fetchContent(@PathVariable Long id) {
        return ApiResponse.success(rssService.fetchArticleContent(id));
    }
}
