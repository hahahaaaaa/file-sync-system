package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.dto.NovelBatchDeleteRequest;
import com.synccloud.filesync.dto.NovelArticleDetailDTO;
import com.synccloud.filesync.dto.NovelArticleSummaryDTO;
import com.synccloud.filesync.dto.NovelChapterSummaryDTO;
import com.synccloud.filesync.dto.NovelChapterContentDTO;
import com.synccloud.filesync.dto.NovelChapterAdminDTO;
import com.synccloud.filesync.dto.NovelChapterRenumberRequest;
import com.synccloud.filesync.dto.NovelChapterSplitRequest;
import com.synccloud.filesync.dto.NovelChapterStateDTO;
import com.synccloud.filesync.dto.NovelChapterUpdateRequest;
import com.synccloud.filesync.dto.NovelExportRequest;
import com.synccloud.filesync.dto.NovelImportResultDTO;
import com.synccloud.filesync.dto.NovelRecrawlRequest;
import com.synccloud.filesync.entity.CrawlerTask;
import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.entity.NovelExportJob;
import com.synccloud.filesync.entity.NovelTag;
import com.synccloud.filesync.exception.UaaReadException;
import com.synccloud.filesync.service.NovelArticleFavoriteService;
import com.synccloud.filesync.service.NovelArticleService;
import com.synccloud.filesync.service.NovelBookCacheService;
import com.synccloud.filesync.service.NovelChapterEditService;
import com.synccloud.filesync.service.NovelCoverService;
import com.synccloud.filesync.service.NovelExportService;
import com.synccloud.filesync.service.NovelImportService;
import com.synccloud.filesync.service.NovelRecrawlService;
import com.synccloud.filesync.service.NovelDedupeBatchService;
import com.synccloud.filesync.service.NovelDedupeService;
import com.synccloud.filesync.service.NovelReassembleService;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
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
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/novels")
@RequiredArgsConstructor
public class NovelController {
    private final NovelArticleService articleService;
    private final NovelBookCacheService bookCache;
    private final NovelArticleFavoriteService favoriteService;
    private final NovelExportService exportService;
    private final NovelImportService importService;
    private final NovelRecrawlService recrawlService;
    private final NovelReassembleService reassembleService;
    private final NovelDedupeService dedupeService;
    private final NovelDedupeBatchService dedupeBatchService;
    private final NovelCoverService coverService;
    private final NovelChapterEditService chapterEditService;
    private final com.synccloud.filesync.media.MediaGarbageCollectService mediaGarbageCollectService;

    /**
     * 媒体孤儿回收：silo 里存在、但数据库所有引用列（封面 / 章节图 / 段图）都不指向的对象。
     * 删除作品现在会同步删对象，这个接口用于清理早期「只删库、不删对象」留下的历史孤儿。
     */
    @PostMapping("/media/gc")
    public ApiResponse<Map<String, Object>> mediaGc(
            @RequestParam(required = false) String prefix,
            @RequestParam(defaultValue = "true") boolean dryRun,
            @RequestParam(required = false) Integer maxDelete) {
        return ApiResponse.success(mediaGarbageCollectService.collect(prefix, dryRun,
                maxDelete == null ? 0 : maxDelete));
    }

    /**
     * 封面图片字节端点：列表接口只投影 coverUrl，卡片 <img src> 指向这里。
     * 优先输出已落库的 cover_base64；存量未回填时按 cover_url 全量下载并就地写回。
     * 图片不设大小上限，与采集端 downloadImage 一致。
     */
    @GetMapping("/{id}/cover")
    public ResponseEntity<byte[]> cover(@PathVariable Long id) {
        return coverService.loadCover(id)
                .map(payload -> ResponseEntity.ok()
                        .contentType(MediaType.parseMediaType(payload.contentType()))
                        .cacheControl(CacheControl.maxAge(Duration.ofDays(7)))
                        .body(payload.bytes()))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * 存量封面批量回填（异步执行）：site 指定站点分批（代理按站点解析），
     * limit<=0 表示全部，concurrency 默认 6、上限 16。
     */
    @PostMapping("/covers/backfill")
    public ApiResponse<Map<String, Object>> backfillCovers(@RequestParam(required = false) Integer limit,
                                                            @RequestParam(required = false) Integer concurrency,
                                                            @RequestParam(required = false) String site) {
        return ApiResponse.success(coverService.startBackfill(limit, concurrency, site));
    }

    @GetMapping("/covers/backfill/progress")
    public ApiResponse<Map<String, Object>> coverBackfillProgress() {
        return ApiResponse.success(coverService.progress());
    }

    @PostMapping("/covers/backfill/stop")
    public ApiResponse<Map<String, Object>> stopCoverBackfill() {
        return ApiResponse.success(coverService.stopBackfill());
    }

    /** 结构层重组预览：只读库内切片，不访问原站（§B3.4.1）。 */
    @PostMapping("/{id}/reassemble/preview")
    public ApiResponse<Map<String, Object>> previewReassemble(@PathVariable Long id) {
        try {
            return ApiResponse.success(reassembleService.preview(id));
        } catch (Exception e) {
            return ApiResponse.error("预览重组失败: " + e.getMessage());
        }
    }

    /** 结构层重组执行：写简介、删假章、重排章号（单组事务，不访问原站）。 */
    @PostMapping("/{id}/reassemble")
    public ApiResponse<Map<String, Object>> reassemble(@PathVariable Long id, @RequestParam String previewId) {
        try {
            return ApiResponse.success(reassembleService.reassemble(id, previewId));
        } catch (Exception e) {
            return ApiResponse.error("重组失败: " + e.getMessage());
        }
    }

    @GetMapping("/duplicates/compare")
    public ApiResponse<NovelDedupeService.ComparisonPage> compareDuplicates(
            @RequestParam Long mainId, @RequestParam Long copyId, @RequestParam String version,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "false") boolean onlyUnique) {
        try {
            return ApiResponse.success(dedupeService.compare(mainId, copyId, version, page, onlyUnique));
        } catch (IllegalArgumentException | IllegalStateException | java.util.NoSuchElementException e) {
            return ApiResponse.error("对照已失效，请重新扫描");
        }
    }

    @GetMapping("/duplicates/excerpt")
    public ApiResponse<String> duplicateExcerpt(@RequestParam Long articleId, @RequestParam Long chapterId) {
        return ApiResponse.success(dedupeService.excerpt(articleId, chapterId));
    }

    /** 重复组扫描：只读，返回按 book_key 分组的候选与评分。 */
    @GetMapping("/duplicates")
    public ApiResponse<List<Map<String, Object>>> duplicates(@RequestParam(required = false) String bookKey) {
        try {
            return ApiResponse.success(dedupeService.scanDuplicates(bookKey));
        } catch (Exception e) {
            return ApiResponse.error("扫描重复组失败: " + e.getMessage());
        }
    }

    /** 合并指定 book_key 的重复组；默认 dry-run，confirm=true 才执行。 */
    @PostMapping("/duplicates/{bookKey}/merge")
    public ApiResponse<List<NovelDedupeService.MergeResult>> mergeDuplicates(@PathVariable String bookKey,
                                                                            @RequestParam(defaultValue = "false") boolean confirm) {
        try {
            return ApiResponse.success(dedupeService.mergeBookKey(bookKey, !confirm));
        } catch (Exception e) {
            return ApiResponse.error("合并重复组失败: " + e.getMessage());
        }
    }

    /** 扫描重复组（§B4.4 的 scan 别名，语义等同 GET /novels/duplicates，只读）。 */
    @PostMapping("/duplicates/scan")
    public ApiResponse<List<Map<String, Object>>> scanDuplicates(@RequestParam(required = false) String bookKey) {
        try {
            return ApiResponse.success(dedupeService.scanDuplicates(bookKey));
        } catch (Exception e) {
            return ApiResponse.error("扫描重复组失败: " + e.getMessage());
        }
    }

    /** 批量整改：默认 dry-run；`confirm=true` 才写库。每组独立事务，单组失败不影响其它组。 */
    @PostMapping("/duplicates/batch")
    public ApiResponse<Map<String, Object>> batchDuplicates(@RequestBody(required = false) Map<String, Object> body,
                                                            @RequestParam(defaultValue = "false") boolean confirm) {
        try {
            List<String> keys = new ArrayList<>();
            int limit = 50;
            boolean dryRun = !confirm;
            if (body != null) {
                Object rawKeys = body.get("bookKeys");
                if (rawKeys instanceof List<?> list) {
                    for (Object item : list) {
                        if (item != null && !String.valueOf(item).isBlank()) {
                            keys.add(String.valueOf(item));
                        }
                    }
                }
                if (body.get("limit") instanceof Number number) {
                    limit = number.intValue();
                }
                if (body.get("dryRun") instanceof Boolean value) {
                    dryRun = !confirm || value;
                }
            }
            if (body != null && body.containsKey("previewIds")) {
                if (!(body.get("previewIds") instanceof Map<?, ?> versions) || keys.isEmpty()) {
                    return ApiResponse.error("缺少重复组或预览信息");
                }
                return ApiResponse.success(dedupeBatchService.batch(keys, limit, dryRun, versions));
            }
            return ApiResponse.success(dedupeBatchService.batch(keys, limit, dryRun));
        } catch (Exception e) {
            return ApiResponse.error("批量整改失败: " + e.getMessage());
        }
    }

    /** 书名可含斜杠，页面通过 JSON 传递完整 bookKey，保留原路径接口。 */
    @PostMapping("/duplicates/ignore")
    public ApiResponse<Void> setDuplicateIgnored(@RequestBody Map<String, Object> body) {
        if (!(body.get("bookKey") instanceof String key) || key.isBlank()
                || !(body.get("ignored") instanceof Boolean ignored)) {
            return ApiResponse.error("需要作品标识和忽略状态");
        }
        if (ignored) dedupeService.ignore(key, "同名不同书");
        else dedupeService.unignore(key);
        return ApiResponse.success(null);
    }

    /** L4 白名单：标记为「同名不同书」，不再参与自动合并。 */
    @PostMapping("/duplicates/{bookKey}/ignore")
    public ApiResponse<Map<String, Object>> ignoreDuplicate(@PathVariable String bookKey,
                                                            @RequestBody(required = false) Map<String, Object> body) {
        try {
            String reason = body == null || body.get("reason") == null ? null : String.valueOf(body.get("reason"));
            return ApiResponse.success(dedupeService.ignore(bookKey, reason));
        } catch (Exception e) {
            return ApiResponse.error("标记白名单失败: " + e.getMessage());
        }
    }

    @DeleteMapping("/duplicates/{bookKey}/ignore")
    public ApiResponse<Void> unignoreDuplicate(@PathVariable String bookKey) {
        try {
            dedupeService.unignore(bookKey);
            return ApiResponse.success(null);
        } catch (Exception e) {
            return ApiResponse.error("移除白名单失败: " + e.getMessage());
        }
    }

    @GetMapping("/duplicates/ignored")
    public ApiResponse<List<Map<String, Object>>> listIgnoredDuplicates() {
        return ApiResponse.success(dedupeService.listIgnored());
    }

    @GetMapping("/duplicates/issues")
    public ApiResponse<List<NovelDedupeService.Issue>> duplicateIssues(
            @RequestParam String type, @RequestParam(defaultValue = "1") int page) {
        try {
            return ApiResponse.success(dedupeService.issues(type, page));
        } catch (IllegalArgumentException e) {
            return ApiResponse.error(e.getMessage());
        }
    }

    /** §B4.3 阶段 7 验收检查（只读）。 */
    @GetMapping("/duplicates/verify")
    public ApiResponse<Map<String, Object>> verifyDuplicates() {
        try {
            return ApiResponse.success(dedupeService.verify());
        } catch (Exception e) {
            return ApiResponse.error("验收检查失败: " + e.getMessage());
        }
    }

    @GetMapping
    public ApiResponse<Page<NovelArticleSummaryDTO>> list(@RequestParam(required = false) String keyword,
                                                          @RequestParam(required = false) String siteCode,
                                                          @RequestParam(required = false) String category,
                                                          @RequestParam(required = false) String tag,
                                                          @RequestParam(required = false) String author,
                                                          @RequestParam(required = false) String forumId,
                                                          @RequestParam(required = false) Boolean favorite,
                                                          @RequestParam(required = false) String contentType,
                                                          @RequestParam(defaultValue = "lastCrawledAt") String sort,
                                                          @RequestParam(defaultValue = "desc") String direction,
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
                    contentType,
                    PageRequest.of(Math.max(0, page), Math.max(1, size), resolveNovelSort(sort, direction))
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
                                                       @RequestParam(defaultValue = "false") boolean applyContentRules,
                                                       @RequestParam(required = false) Long accountId) {
        try {
            return ApiResponse.success(articleService.getChapterContent(id, chapterId, applyContentRules, accountId));
        } catch (UaaReadException e) {
            return ApiResponse.error(e.getMessage(), e.getErrorCode());
        } catch (Exception e) {
            return ApiResponse.error("获取章节失败: " + e.getMessage());
        }
    }

    @GetMapping("/{id}/chapters/missing-illustrations")
    public ApiResponse<List<Long>> missingIllustrations(@PathVariable Long id) {
        return ApiResponse.success(articleService.missingIllustrations(id));
    }

    @PostMapping("/{id}/chapters/{chapterId}/illustrations")
    public ApiResponse<NovelChapterContentDTO> restoreIllustrations(@PathVariable Long id,
            @PathVariable Long chapterId, @RequestParam(required = false) Long accountId,
            @RequestParam(defaultValue = "false") boolean applyContentRules) {
        try {
            articleService.restoreIllustrations(id, chapterId, accountId);
            return ApiResponse.success(articleService.getChapterContent(id, chapterId, applyContentRules, accountId));
        } catch (UaaReadException e) {
            return ApiResponse.error(e.getMessage(), e.getErrorCode());
        }
    }

    @PostMapping("/{id}/chapters/cache")
    public ApiResponse<NovelBookCacheService.Status> cacheBook(@PathVariable Long id) {
        return ApiResponse.success(bookCache.start(id));
    }

    @DeleteMapping("/{id}/chapters/cache")
    public ApiResponse<NovelBookCacheService.Status> stopBookCache(@PathVariable Long id) {
        return ApiResponse.success(bookCache.stop(id));
    }

    @GetMapping("/{id}/chapters/states")
    public ApiResponse<Map<String, Object>> chapterStates(@PathVariable Long id) {
        try {
            List<NovelChapterStateDTO> items = chapterEditService.listStates(id);
            long pending = items.stream().filter(item -> "PENDING".equalsIgnoreCase(item.getContentState())).count();
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("total", items.size());
            payload.put("pending", pending);
            payload.put("bookCache", bookCache.status(id));
            payload.put("items", items);
            return ApiResponse.success(payload);
        } catch (Exception e) {
            return ApiResponse.error("获取章节缓存状态失败: " + e.getMessage());
        }
    }

    /** 章节编辑页的行数据（不含正文，只带正文长度）。 */
    @GetMapping("/{id}/chapters/manage")
    public ApiResponse<List<NovelChapterAdminDTO>> manageChapters(@PathVariable Long id) {
        try {
            return ApiResponse.success(chapterEditService.listForManage(id));
        } catch (Exception e) {
            return ApiResponse.error("获取章节列表失败: " + e.getMessage());
        }
    }

    /** 手改单章章号/标题。 */
    @PutMapping("/{id}/chapters/{chapterId}")
    public ApiResponse<NovelChapterAdminDTO> updateChapter(@PathVariable Long id,
                                                           @PathVariable Long chapterId,
                                                           @RequestBody(required = false) NovelChapterUpdateRequest request) {
        try {
            return ApiResponse.success(chapterEditService.updateChapter(id, chapterId, request));
        } catch (Exception e) {
            return ApiResponse.error("保存章节失败: " + e.getMessage());
        }
    }

    /** 批量重编号：dryRun=true 只预览。 */
    @PostMapping("/{id}/chapters/renumber")
    public ApiResponse<Map<String, Object>> renumberChapters(@PathVariable Long id,
                                                             @RequestParam(defaultValue = "true") boolean dryRun,
                                                             @RequestBody(required = false) NovelChapterRenumberRequest request) {
        try {
            return ApiResponse.success(chapterEditService.renumber(id, request, dryRun));
        } catch (Exception e) {
            return ApiResponse.error("批量重编号失败: " + e.getMessage());
        }
    }

    /** 拆分预览：只读已入库正文，识别「一章含多章」的合并章节。 */
    @GetMapping("/{id}/chapters/{chapterId}/split/preview")
    public ApiResponse<Map<String, Object>> previewChapterSplit(@PathVariable Long id, @PathVariable Long chapterId) {
        try {
            return ApiResponse.success(chapterEditService.previewSplit(id, chapterId));
        } catch (Exception e) {
            return ApiResponse.error("拆分预览失败: " + e.getMessage());
        }
    }

    /** 拆分执行：原章保留第一段，其余各建一章，默认重排全书章号。 */
    @PostMapping("/{id}/chapters/{chapterId}/split")
    public ApiResponse<Map<String, Object>> splitChapter(@PathVariable Long id,
                                                         @PathVariable Long chapterId,
                                                         @RequestBody(required = false) NovelChapterSplitRequest request) {
        try {
            return ApiResponse.success(chapterEditService.split(id, chapterId, request));
        } catch (Exception e) {
            return ApiResponse.error("拆分章节失败: " + e.getMessage());
        }
    }

    /** 全书扫描可拆分章节。 */
    @GetMapping("/{id}/chapters/split/scan")
    public ApiResponse<Map<String, Object>> scanSplittableChapters(@PathVariable Long id) {
        try {
            return ApiResponse.success(chapterEditService.scanSplittable(id));
        } catch (Exception e) {
            return ApiResponse.error("扫描可拆分章节失败: " + e.getMessage());
        }
    }

    /** 标签下拉：默认只返回前 300 条，可用 limit 调整（上限 2000）。 */
    @GetMapping("/tags")
    public ApiResponse<List<NovelTag>> tags(@RequestParam(required = false) Integer limit) {
        return ApiResponse.success(articleService.listTags(
                limit == null ? NovelArticleService.FILTER_OPTION_LIMIT : limit));
    }

    @GetMapping("/categories")
    public ApiResponse<List<String>> categories() {
        return ApiResponse.success(articleService.listCategories());
    }

    /** 作者下拉：默认只返回前 300 条，可用 limit 调整（上限 2000）。 */
    @GetMapping("/authors")
    public ApiResponse<List<String>> authors(@RequestParam(required = false) Integer limit) {
        return ApiResponse.success(articleService.listAuthors(
                limit == null ? NovelArticleService.FILTER_OPTION_LIMIT : limit));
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

    private Sort resolveNovelSort(String sort, String direction) {
        boolean asc = "asc".equalsIgnoreCase(direction);
        if ("pornRate".equalsIgnoreCase(sort)) {
            // 空值排在最后，避免未采到肉量的小说占据前几页。
            return Sort.by(new Sort.Order(asc ? Sort.Direction.ASC : Sort.Direction.DESC, "pornRate").nullsLast(),
                    Sort.Order.desc("id"));
        }
        if ("wordCount".equalsIgnoreCase(sort)) {
            return Sort.by(new Sort.Order(asc ? Sort.Direction.ASC : Sort.Direction.DESC, "wordCount").nullsLast(),
                    Sort.Order.desc("id"));
        }
        return Sort.by(Sort.Order.desc("lastCrawledAt"), Sort.Order.desc("id"));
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
