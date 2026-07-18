package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.dto.NovelBatchDeleteRequest;
import com.synccloud.filesync.dto.NovelBatchReparseRequest;
import com.synccloud.filesync.dto.NovelArticleDetailDTO;
import com.synccloud.filesync.dto.NovelArticleSummaryDTO;
import com.synccloud.filesync.dto.NovelChapterSummaryDTO;
import com.synccloud.filesync.dto.NovelChapterContentDTO;
import com.synccloud.filesync.dto.NovelExportRequest;
import com.synccloud.filesync.dto.NovelImportResultDTO;
import com.synccloud.filesync.dto.NovelRecrawlRequest;
import com.synccloud.filesync.dto.NovelReparseRequest;
import com.synccloud.filesync.dto.NovelReparseResultDTO;
import com.synccloud.filesync.entity.CrawlerTask;
import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.entity.NovelExportJob;
import com.synccloud.filesync.entity.NovelTag;
import com.synccloud.filesync.service.NovelArticleFavoriteService;
import com.synccloud.filesync.service.NovelArticleService;
import com.synccloud.filesync.service.NovelExportService;
import com.synccloud.filesync.service.NovelImportService;
import com.synccloud.filesync.service.NovelRecrawlService;
import com.synccloud.filesync.service.NovelReparseService;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.InputStreamResource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.nio.file.Files;
import java.nio.file.Path;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;

@Slf4j
@RestController
@RequestMapping("/novels")
@RequiredArgsConstructor
public class NovelController {
    private final NovelArticleService articleService;
    private final NovelArticleFavoriteService favoriteService;
    private final NovelExportService exportService;
    private final NovelImportService importService;
    private final NovelRecrawlService recrawlService;
    private final NovelReparseService reparseService;

    @GetMapping
    public ApiResponse<Page<NovelArticleSummaryDTO>> list(@RequestParam(required = false) String keyword,
                                                          @RequestParam(required = false) String siteCode,
                                                          @RequestParam(required = false) String category,
                                                          @RequestParam(required = false) String tag,
                                                          @RequestParam(required = false) String author,
                                                          @RequestParam(required = false) String forumId,
                                                          @RequestParam(required = false) Boolean favorite,
                                                          @RequestParam(defaultValue = "0") int page,
                                                          @RequestParam(defaultValue = "20") int size,
                                                          @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                                          HttpServletRequest request) {
        try {
            return ApiResponse.success(articleService.search(
                    keyword,
                    siteCode,
                    category,
                    tag,
                    author,
                    forumId,
                    favorite,
                    resolveUserId(userId, request),
                    PageRequest.of(Math.max(0, page), Math.max(1, size))
            ));
        } catch (Exception e) {
            return ApiResponse.error("查询小说失败: " + e.getMessage());
        }
    }

    @GetMapping("/{id}")
    public ApiResponse<NovelArticleDetailDTO> detail(@PathVariable Long id,
                                                      @RequestParam(defaultValue = "false") boolean includeContent,
                                                      @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                                      HttpServletRequest request) {
        try {
            return ApiResponse.success(articleService.getDetail(id, includeContent, resolveUserId(userId, request)));
        } catch (Exception e) {
            return ApiResponse.error("获取小说详情失败: " + e.getMessage());
        }
    }

    @PutMapping("/{id}/favorite")
    public ApiResponse<NovelArticleDetailDTO> favorite(@PathVariable Long id,
                                                       @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                                       HttpServletRequest request) {
        try {
            Long resolvedUserId = resolveUserId(userId, request);
            favoriteService.favorite(resolvedUserId, id);
            return ApiResponse.success(articleService.getDetail(id, false, resolvedUserId));
        } catch (Exception e) {
            return ApiResponse.error("收藏小说失败: " + e.getMessage());
        }
    }

    @DeleteMapping("/{id}/favorite")
    public ApiResponse<NovelArticleDetailDTO> unfavorite(@PathVariable Long id,
                                                         @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                                         HttpServletRequest request) {
        try {
            Long resolvedUserId = resolveUserId(userId, request);
            favoriteService.unfavorite(resolvedUserId, id);
            return ApiResponse.success(articleService.getDetail(id, false, resolvedUserId));
        } catch (Exception e) {
            return ApiResponse.error("取消收藏失败: " + e.getMessage());
        }
    }

    @GetMapping("/{id}/chapters")
    public ApiResponse<?> chapters(@PathVariable Long id,
                                   @RequestParam(defaultValue = "0") int page,
                                   @RequestParam(defaultValue = "0") int size) {
        try {
            if (size > 0) {
                return ApiResponse.success(articleService.listChapters(id,
                        PageRequest.of(Math.max(0, page), Math.min(size, 500))));
            }
            return ApiResponse.success(articleService.listChapters(id));
        } catch (Exception e) {
            return ApiResponse.error("获取章节列表失败: " + e.getMessage());
        }
    }

    @GetMapping("/{id}/chapters/{chapterId}")
    public ApiResponse<NovelChapterContentDTO> chapter(@PathVariable Long id,
                                                       @PathVariable Long chapterId,
                                                       @RequestParam(defaultValue = "false") boolean applyContentRules) {
        try {
            return ApiResponse.success(articleService.getChapterContent(id, chapterId, applyContentRules));
        } catch (Exception e) {
            return ApiResponse.error("获取章节失败: " + e.getMessage());
        }
    }

    @PostMapping("/{id}/reparse")
    public ApiResponse<NovelReparseResultDTO> reparseNovel(@PathVariable Long id,
                                                           @RequestBody(required = false) NovelReparseRequest request) {
        try {
            return ApiResponse.success(reparseService.reparseArticle(id, request));
        } catch (Exception e) {
            return ApiResponse.error("重解析小说失败: " + e.getMessage());
        }
    }

    @PostMapping("/{id}/reparse/preview")
    public ApiResponse<NovelReparseResultDTO> previewReparseNovel(@PathVariable Long id,
                                                                  @RequestBody(required = false) NovelReparseRequest request) {
        try {
            return ApiResponse.success(reparseService.previewArticle(id, request));
        } catch (Exception e) {
            return ApiResponse.error("预览重解析小说失败: " + e.getMessage());
        }
    }

    @PostMapping("/{id}/chapters/{chapterId}/reparse")
    public ApiResponse<NovelReparseResultDTO> reparseChapter(@PathVariable Long id,
                                                             @PathVariable Long chapterId,
                                                             @RequestBody(required = false) NovelReparseRequest request) {
        try {
            return ApiResponse.success(reparseService.reparseChapter(id, chapterId, request));
        } catch (Exception e) {
            return ApiResponse.error("重解析章节失败: " + e.getMessage());
        }
    }

    @PostMapping("/{id}/chapters/{chapterId}/reparse/preview")
    public ApiResponse<NovelReparseResultDTO> previewReparseChapter(@PathVariable Long id,
                                                                    @PathVariable Long chapterId,
                                                                    @RequestBody(required = false) NovelReparseRequest request) {
        try {
            return ApiResponse.success(reparseService.previewChapter(id, chapterId, request));
        } catch (Exception e) {
            return ApiResponse.error("预览重解析章节失败: " + e.getMessage());
        }
    }

    @PostMapping("/reparse/batch")
    public ApiResponse<List<NovelReparseResultDTO>> batchReparse(@Valid @RequestBody NovelBatchReparseRequest request) {
        try {
            return ApiResponse.success(reparseService.batchReparse(request));
        } catch (Exception e) {
            return ApiResponse.error("批量重解析失败: " + e.getMessage());
        }
    }

    @GetMapping("/tags")
    public ApiResponse<List<NovelTag>> tags() {
        return ApiResponse.success(articleService.listTags());
    }

    @GetMapping("/categories")
    public ApiResponse<List<String>> categories() {
        return ApiResponse.success(articleService.listCategories());
    }

    @GetMapping("/authors")
    public ApiResponse<List<String>> authors() {
        return ApiResponse.success(articleService.listAuthors());
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> deleteNovel(@PathVariable Long id) {
        try {
            articleService.deleteArticle(id);
            return ApiResponse.success(null);
        } catch (Exception e) {
            return ApiResponse.error("删除小说失败: " + e.getMessage());
        }
    }

    @PostMapping("/batch-delete")
    public ApiResponse<Void> batchDelete(@Valid @RequestBody NovelBatchDeleteRequest request) {
        try {
            articleService.deleteArticles(request.getIds());
            return ApiResponse.success(null);
        } catch (Exception e) {
            return ApiResponse.error("批量删除小说失败: " + e.getMessage());
        }
    }

    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<NovelImportResultDTO> importNovels(@RequestParam("files") List<MultipartFile> files) {
        try {
            NovelImportResultDTO result = importService.importFiles(files);
            return ApiResponse.success("导入完成，成功 " + result.getSuccessCount() + " 本，失败 " + result.getFailedCount() + " 本", result);
        } catch (Exception e) {
            return ApiResponse.error("导入小说失败: " + e.getMessage());
        }
    }

    @PostMapping("/{id}/recrawl")
    public ApiResponse<CrawlerTask> recrawlNovel(@PathVariable Long id,
                                                 @RequestBody(required = false) NovelRecrawlRequest request) {
        try {
            return ApiResponse.success(recrawlService.recrawlArticle(id, request));
        } catch (Exception e) {
            return ApiResponse.error("创建小说重爬任务失败: " + e.getMessage());
        }
    }

    @PostMapping("/{id}/chapters/{chapterId}/recrawl")
    public ApiResponse<CrawlerTask> recrawlChapter(@PathVariable Long id,
                                                   @PathVariable Long chapterId,
                                                   @RequestBody(required = false) NovelRecrawlRequest request) {
        try {
            return ApiResponse.success(recrawlService.recrawlChapter(id, chapterId, request));
        } catch (Exception e) {
            return ApiResponse.error("创建章节重爬任务失败: " + e.getMessage());
        }
    }

    @GetMapping("/forums")
    public ApiResponse<List<String>> forums() {
        return ApiResponse.success(articleService.listForumNames());
    }

    @PostMapping("/export")
    public ApiResponse<NovelExportJob> export(@Valid @RequestBody NovelExportRequest request) {
        try {
            return ApiResponse.success(exportService.createExport(request));
        } catch (Exception e) {
            return ApiResponse.error("创建导出任务失败: " + e.getMessage());
        }
    }

    @GetMapping("/export/{jobId}")
    public ApiResponse<NovelExportJob> exportStatus(@PathVariable Long jobId) {
        try {
            return ApiResponse.success(exportService.getJob(jobId));
        } catch (Exception e) {
            return ApiResponse.error("获取导出任务失败: " + e.getMessage());
        }
    }

    @GetMapping("/export/{jobId}/download")
    public ResponseEntity<InputStreamResource> download(@PathVariable Long jobId, HttpServletResponse response) throws Exception {
        Path path = exportService.getDownloadPath(jobId);
        String filename = path.getFileName().toString();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, contentDisposition(filename))
                .contentLength(Files.size(path))
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(new InputStreamResource(Files.newInputStream(path)));
    }

    private String contentDisposition(String filename) {
        String encoded = URLEncoder.encode(filename, StandardCharsets.UTF_8).replace("+", "%20");
        String asciiFallback = filename.replaceAll("[^\\x20-\\x7E]", "_").replace("\"", "_");
        return "attachment; filename=\"" + asciiFallback + "\"; filename*=UTF-8''" + encoded;
    }

    private Long resolveUserId(Long headerUserId, HttpServletRequest request) {
        if (headerUserId != null) {
            return headerUserId;
        }
        String paramUserId = request.getParameter("userId");
        if (paramUserId != null && !paramUserId.isBlank()) {
            try {
                return Long.parseLong(paramUserId.trim());
            } catch (NumberFormatException ignored) {
                return favoriteService.resolveUserId(null);
            }
        }
        return favoriteService.resolveUserId(null);
    }
}
