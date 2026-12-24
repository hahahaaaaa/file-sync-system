package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.service.NovelBookCacheService;
import com.synccloud.filesync.dto.CrawlerArticleSummaryDTO;
import com.synccloud.filesync.dto.CrawlerBrowserInstanceUpdateRequest;
import com.synccloud.filesync.dto.CrawlerSessionBundleUploadRequest;
import com.synccloud.filesync.dto.CrawlerSessionBundleInternalDTO;
import com.synccloud.filesync.dto.CrawlerTaskCreateRequest;
import com.synccloud.filesync.dto.CrawlerTaskLogEntry;
import com.synccloud.filesync.dto.CrawlerTaskProgressRequest;
import com.synccloud.filesync.dto.CrawlerTaskRuntimeConfigDTO;
import com.synccloud.filesync.dto.NovelArticleChapterSaveRequest;
import com.synccloud.filesync.dto.NovelArticleDetailDTO;
import com.synccloud.filesync.dto.NovelArticleSaveRequest;
import com.synccloud.filesync.dto.NovelChapterVolumeBackfillRequest;
import com.synccloud.filesync.entity.CrawlerBrowserInstance;
import com.synccloud.filesync.entity.FileFilterList;
import com.synccloud.filesync.entity.CrawlerProxy;
import com.synccloud.filesync.entity.CrawlerSessionBundle;
import com.synccloud.filesync.entity.CrawlerTask;
import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.service.CrawlerRuntimeConfigService;
import com.synccloud.filesync.service.CrawlerFilterService;
import com.synccloud.filesync.service.CrawlerSettingsService;
import com.synccloud.filesync.service.CrawlerTaskService;
import com.synccloud.filesync.service.NovelArticleService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/crawler")
@RequiredArgsConstructor
public class CrawlerController {
    private final CrawlerTaskService taskService;
    private final NovelBookCacheService bookCache;
    private final CrawlerSettingsService settingsService;
    private final NovelArticleService novelArticleService;
    private final CrawlerRuntimeConfigService runtimeConfigService;
    private final CrawlerFilterService filterService;
    private final com.synccloud.filesync.service.CrawlerBrowserManagerClient managerClient;

    @PostMapping("/tasks")
    public ApiResponse<CrawlerTask> createTask(@Valid @RequestBody CrawlerTaskCreateRequest request) {
        try {
            return ApiResponse.success(taskService.createTask(request));
        } catch (Exception e) {
            log.error("创建爬虫任务失败", e);
            return ApiResponse.error("创建爬虫任务失败: " + e.getMessage());
        }
    }

    @GetMapping("/tasks")
    public ApiResponse<Page<CrawlerTask>> listTasks(@RequestParam(required = false) String siteCode,
                                                    @RequestParam(required = false) String status,
                                                    @RequestParam(defaultValue = "0") int page,
                                                    @RequestParam(defaultValue = "20") int size) {
        try {
            return ApiResponse.success(taskService.search(siteCode, status, page, size));
        } catch (Exception e) {
            return ApiResponse.error("获取任务列表失败: " + e.getMessage());
        }
    }

    @GetMapping("/tasks/{id}")
    public ApiResponse<CrawlerTask> getTask(@PathVariable Long id) {
        try {
            return ApiResponse.success(taskService.getTask(id));
        } catch (Exception e) {
            return ApiResponse.error("获取任务详情失败: " + e.getMessage());
        }
    }

    @PutMapping("/tasks/{id}")
    public ApiResponse<CrawlerTask> updateTask(@PathVariable Long id,
                                               @Valid @RequestBody CrawlerTaskCreateRequest request) {
        try {
            return ApiResponse.success(taskService.updateTask(id, request));
        } catch (Exception e) {
            log.error("更新爬虫任务失败", e);
            return ApiResponse.error("更新爬虫任务失败: " + e.getMessage());
        }
    }

    @PostMapping("/tasks/{id}/run")
    public ApiResponse<CrawlerTask> runNow(@PathVariable Long id) {
        try {
            return ApiResponse.success(taskService.runNow(id));
        } catch (Exception e) {
            return ApiResponse.error("启动任务失败: " + e.getMessage());
        }
    }

    @PostMapping("/tasks/{id}/retry")
    public ApiResponse<CrawlerTask> retry(@PathVariable Long id) {
        try {
            return ApiResponse.success(taskService.retry(id));
        } catch (Exception e) {
            return ApiResponse.error("重试任务失败: " + e.getMessage());
        }
    }

    @PostMapping("/tasks/{id}/cancel")
    public ApiResponse<CrawlerTask> cancel(@PathVariable Long id) {
        try {
            return ApiResponse.success(taskService.cancel(id));
        } catch (Exception e) {
            return ApiResponse.error("取消任务失败: " + e.getMessage());
        }
    }

    @PostMapping("/tasks/{id}/skip-verification")
    public ApiResponse<CrawlerTask> skipVerification(@PathVariable Long id) {
        try {
            return ApiResponse.success(taskService.requestVerificationSkip(id));
        } catch (Exception e) {
            return ApiResponse.error("跳过验证失败: " + e.getMessage());
        }
    }

    @DeleteMapping("/tasks/{id}")
    public ApiResponse<Void> deleteTask(@PathVariable Long id) {
        try {
            taskService.deleteTask(id);
            return ApiResponse.success(null);
        } catch (Exception e) {
            return ApiResponse.error("删除任务失败: " + e.getMessage());
        }
    }

    @PostMapping({"/tasks/{id}/pause", "/internal/tasks/{id}/pause"})
    public ApiResponse<CrawlerTask> pause(@PathVariable Long id,
                                          @RequestBody(required = false) com.synccloud.filesync.dto.CrawlerPauseRequest request) {
        try {
            return ApiResponse.success(taskService.pause(id, request));
        } catch (Exception e) {
            return ApiResponse.error("暂停任务失败: " + e.getMessage());
        }
    }

    @PostMapping("/tasks/{id}/resume")
    public ApiResponse<CrawlerTask> resume(@PathVariable Long id) {
        try {
            return ApiResponse.success(taskService.resume(id));
        } catch (Exception e) {
            return ApiResponse.error("恢复任务失败: " + e.getMessage());
        }
    }

    @GetMapping("/tasks/{id}/logs")
    public ApiResponse<List<CrawlerTaskLogEntry>> logs(@PathVariable Long id) {
        return ApiResponse.success(taskService.getLogs(id));
    }

    // ---- 采集全局黑白名单（所有采集任务共用一份，复用 file_filter_list，scope=CRAWL） ----

    @GetMapping("/filters")
    public ApiResponse<List<FileFilterList>> listFilters(@RequestParam(required = false) String listType,
                                                         @RequestParam(required = false) String siteCode,
                                                         @RequestParam(required = false) String keyword) {
        return ApiResponse.success(filterService.list(listType, siteCode, keyword));
    }

    @PostMapping("/filters")
    public ApiResponse<FileFilterList> addFilter(@RequestBody FilterEntryRequest request) {
        try {
            return ApiResponse.success(filterService.add(request.listType(), request.matchType(),
                    request.value(), request.label(), request.siteCode(), request.reason()));
        } catch (IllegalArgumentException e) {
            return ApiResponse.error(e.getMessage());
        }
    }

    @PutMapping("/filters/{id}/enabled")
    public ApiResponse<FileFilterList> setFilterEnabled(@PathVariable Long id,
                                                        @RequestParam boolean enabled) {
        try {
            return ApiResponse.success(filterService.setEnabled(id, enabled));
        } catch (IllegalArgumentException e) {
            return ApiResponse.error(e.getMessage());
        }
    }

    @DeleteMapping("/filters/{id}")
    public ApiResponse<Void> deleteFilter(@PathVariable Long id) {
        try {
            filterService.delete(id);
            return ApiResponse.success(null);
        } catch (IllegalArgumentException e) {
            return ApiResponse.error(e.getMessage());
        }
    }

    /**
     * worker 拉取采集名单。{@code siteCode=*} 或留空表示不按站点过滤；
     * 条目上的 {@code siteCode} 为空表示对所有站点生效。
     */
    @GetMapping("/internal/filters")
    public ApiResponse<Map<String, Object>> internalFilters(@RequestParam(required = false) String siteCode) {
        return ApiResponse.success(filterService.forWorker(siteCode));
    }

    /** 采集名单的新增请求体：value 是作品 ID / 完整链接（ID）或书名（TITLE）。 */
    public record FilterEntryRequest(String listType, String matchType, String value,
                                     String label, String siteCode, String reason) {
    }

    @GetMapping("/proxies")
    public ApiResponse<List<CrawlerProxy>> listProxies() {
        return ApiResponse.success(settingsService.listProxies());
    }

    @PostMapping("/proxies")
    public ApiResponse<CrawlerProxy> saveProxy(@RequestBody CrawlerProxy proxy) {
        try {
            return ApiResponse.success(settingsService.saveProxy(proxy));
        } catch (Exception e) {
            return ApiResponse.error("保存代理失败: " + e.getMessage());
        }
    }

    @PostMapping("/proxies/{id}/test")
    public ApiResponse<CrawlerProxy> testProxy(@PathVariable Long id) {
        try {
            return ApiResponse.success("已提交代理测试，等待worker执行", settingsService.testProxy(id));
        } catch (Exception e) {
            return ApiResponse.error("测试代理失败: " + e.getMessage());
        }
    }

    @DeleteMapping("/proxies/{id}")
    public ApiResponse<Void> deleteProxy(@PathVariable Long id) {
        try {
            settingsService.deleteProxy(id);
            return ApiResponse.success(null);
        } catch (Exception e) {
            return ApiResponse.error("删除代理失败: " + e.getMessage());
        }
    }

    @GetMapping("/browser-sessions")
    public ApiResponse<List<CrawlerSessionBundle>> listBrowserSessions(@RequestParam(required = false) String siteCode) {
        return ApiResponse.success(settingsService.listSessionBundles(siteCode));
    }

    @GetMapping("/browser-profiles")
    public ApiResponse<List<Map<String, Object>>> listBrowserProfiles() {
        try {
            return ApiResponse.success(managerClient.listProfiles());
        } catch (Exception e) {
            return ApiResponse.error("读取浏览器会话失败: " + e.getMessage());
        }
    }
    @GetMapping("/session-bundles")
    public ApiResponse<List<CrawlerSessionBundle>> listSessionBundles(@RequestParam(required = false) String siteCode) {
        return ApiResponse.success(settingsService.listSessionBundles(siteCode));
    }

    @PostMapping("/session-bundles")
    public ApiResponse<CrawlerSessionBundle> uploadSessionBundle(@Valid @RequestBody CrawlerSessionBundleUploadRequest request,
                                                                 HttpServletRequest servletRequest) {
        try {
            return ApiResponse.success(settingsService.uploadSessionBundle(request, servletRequest.getRemoteAddr()));
        } catch (Exception e) {
            return ApiResponse.error("上传会话包失败: " + e.getMessage());
        }
    }

    @PostMapping("/session-bundles/{id}/revoke")
    public ApiResponse<CrawlerSessionBundle> revokeSessionBundle(@PathVariable Long id) {
        try {
            return ApiResponse.success(settingsService.revokeSessionBundle(id));
        } catch (Exception e) {
            return ApiResponse.error("撤销会话包失败: " + e.getMessage());
        }
    }

    @PostMapping("/session-bundles/{id}/test")
    public ApiResponse<CrawlerSessionBundle> testSessionBundle(@PathVariable Long id) {
        try {
            return ApiResponse.success("已提交会话测试，等待worker执行", settingsService.markSessionBundleTest(id));
        } catch (Exception e) {
            return ApiResponse.error("测试会话包失败: " + e.getMessage());
        }
    }

    @PostMapping("/internal/tasks/{id}/reader-cache")
    public ApiResponse<NovelBookCacheService.Plan> readerCachePlan(
            @PathVariable Long id, @RequestBody NovelBookCacheService.Batch batch) {
        return ApiResponse.success(bookCache.plan(id, batch));
    }

    @PostMapping("/internal/tasks/{id}/reader-cache/{chapterId}")
    public ApiResponse<Boolean> readerCacheChapter(@PathVariable Long id, @PathVariable Long chapterId,
                                                  @RequestBody NovelBookCacheService.Batch batch) {
        bookCache.cacheChapter(id, batch, chapterId);
        return ApiResponse.success(true);
    }

    @PostMapping("/internal/tasks/{id}/heartbeat")
    public ApiResponse<CrawlerTask> heartbeat(@PathVariable Long id,
                                              @RequestBody(required = false) CrawlerTaskProgressRequest request) {
        try {
            return ApiResponse.success(taskService.heartbeat(id, request));
        } catch (Exception e) {
            return ApiResponse.error("心跳更新失败: " + e.getMessage());
        }
    }

    @GetMapping("/internal/session-bundles/active")
    public ApiResponse<CrawlerSessionBundleInternalDTO> getActiveSessionBundle(@RequestParam String siteCode,
                                                                               @RequestParam(required = false) String profileId) {
        try {
            return ApiResponse.success(settingsService.getActiveSessionBundleForWorker(siteCode, profileId));
        } catch (Exception e) {
            return ApiResponse.error("获取会话包失败: " + e.getMessage());
        }
    }

    @GetMapping("/internal/tasks/{id}/runtime-config")
    public ApiResponse<CrawlerTaskRuntimeConfigDTO> runtimeConfig(@PathVariable Long id) {
        try {
            return ApiResponse.success(runtimeConfigService.getRuntimeConfig(id));
        } catch (Exception e) {
            return ApiResponse.error("获取任务运行配置失败: " + e.getMessage());
        }
    }

    @PostMapping("/internal/tasks/{id}/browser-instance")
    public ApiResponse<CrawlerBrowserInstance> updateBrowserInstance(@PathVariable Long id,
                                                                     @RequestBody CrawlerBrowserInstanceUpdateRequest request) {
        try {
            return ApiResponse.success(runtimeConfigService.updateBrowserInstance(id, request));
        } catch (Exception e) {
            return ApiResponse.error("更新浏览器实例失败: " + e.getMessage());
        }
    }

    /** worker 上报实际生效的代理，任务详情据此核对「页面显示 = 实际执行」。 */
    @PostMapping("/internal/tasks/{id}/effective-proxy")
    public ApiResponse<Void> reportEffectiveProxy(@PathVariable Long id,
                                                  @RequestBody(required = false) Map<String, Object> body) {
        try {
            String source = body == null ? null : (body.get("source") == null ? null : String.valueOf(body.get("source")));
            String summary = body == null ? null : (body.get("summary") == null ? null : String.valueOf(body.get("summary")));
            runtimeConfigService.reportEffectiveProxy(id, source, summary);
            return ApiResponse.success(null);
        } catch (Exception e) {
            return ApiResponse.error("上报生效代理失败: " + e.getMessage());
        }
    }

    @PostMapping("/internal/tasks/{id}/progress")
    public ApiResponse<CrawlerTask> progress(@PathVariable Long id, @RequestBody CrawlerTaskProgressRequest request) {
        try {
            return ApiResponse.success(taskService.progress(id, request));
        } catch (Exception e) {
            return ApiResponse.error("进度更新失败: " + e.getMessage());
        }
    }

    @GetMapping("/internal/articles/exists")
    public ApiResponse<Map<String, Boolean>> articleExists(@RequestParam String siteCode,
                                                           @RequestParam String sourceId) {
        return ApiResponse.success(Map.of("exists", novelArticleService.articleExists(siteCode, sourceId)));
    }

    @GetMapping("/internal/articles/cross-site-duplicate")
    public ApiResponse<Map<String, Object>> crossSiteDuplicate(@RequestParam String siteCode,
                                                               @RequestParam(required = false) String title,
                                                               @RequestParam(required = false) String author) {
        return ApiResponse.success(novelArticleService.findCrossSiteDuplicate(siteCode, title, author));
    }
    @PostMapping("/internal/articles/existing-source-ids")
    public ApiResponse<Map<String, List<String>>> existingSourceIds(@RequestParam String siteCode,
                                                                    @RequestBody List<String> sourceIds) {
        return ApiResponse.success(Map.of("sourceIds", novelArticleService.findExistingSourceIds(siteCode, sourceIds)));
    }

    /** 增量采集：该作品已入库章节的 sourceId（worker 据此跳过已抓过的章节/话）。 */
    @GetMapping("/internal/articles/chapter-source-ids")
    public ApiResponse<Map<String, List<String>>> chapterSourceIds(@RequestParam String siteCode,
                                                                 @RequestParam String sourceId,
                                                                 @RequestParam(required = false) String title,
                                                                 @RequestParam(required = false) String author) {
        return ApiResponse.success(Map.of("sourceIds",
                novelArticleService.findChapterSourceIds(siteCode, sourceId, title, author)));
    }

    @GetMapping("/internal/articles/summary")
    public ApiResponse<CrawlerArticleSummaryDTO> articleSummary(@RequestParam String siteCode,
                                                                @RequestParam(required = false) String sourceId,
                                                                @RequestParam(required = false) String novelSourceId) {
        return ApiResponse.success(novelArticleService.getCrawlerArticleSummary(siteCode, sourceId, novelSourceId));
    }

    @PostMapping("/internal/articles")
    public ApiResponse<NovelArticleDetailDTO> saveArticle(@RequestBody NovelArticleSaveRequest request) {
        try {
            return ApiResponse.success(novelArticleService.saveFromWorker(request));
        } catch (Exception e) {
            log.error("保存小说失败", e);
            return ApiResponse.error("保存小说失败: " + e.getMessage());
        }
    }

    @PostMapping("/internal/articles/chapters")
    public ApiResponse<Map<String, Object>> saveArticleChapter(@RequestBody NovelArticleChapterSaveRequest request) {
        try {
            NovelArticleService.SavedChapter saved = novelArticleService.saveChapterFromWorker(request);
            Map<String, Object> body = new java.util.LinkedHashMap<>();
            body.put("chapter", saved.chapter());
            // 需求 #5：worker 据此区分「新增」与「更新」，累计 insertedChapterCount
            body.put("created", saved.created());
            return ApiResponse.success(body);
        } catch (Exception e) {
            log.error("保存小说章节失败", e);
            return ApiResponse.error("保存小说章节失败: " + e.getMessage());
        }
    }

    /**
     * 逐章落库收尾：跑一次保存后排重合并 + 推阅读器事件。
     * worker 对非 UAA 适配器按章调用 {@link #saveArticleChapter}，整本写完后调本接口。
     */
    @PostMapping("/internal/articles/finalize")
    public ApiResponse<Map<String, Object>> finalizeArticle(@RequestBody(required = false) Map<String, String> body) {
        try {
            Map<String, String> payload = body == null ? Map.of() : body;
            return ApiResponse.success(
                    novelArticleService.finalizeIncrementalSave(payload.get("siteCode"), payload.get("sourceId"),
                            !"false".equalsIgnoreCase(payload.get("skipCrossSiteDuplicate"))));
        } catch (Exception e) {
            log.error("逐章落库收尾失败", e);
            return ApiResponse.error("逐章落库收尾失败: " + e.getMessage());
        }
    }

    /**
     * 分卷元数据回填：worker 拿到目录后把「章节 sourceId → 卷信息」批量写回已有章节。
     *
     * <p>为什么单独一个接口：增量采集对「已有正文」的章节是直接跳过的（不重抓正文），
     * 所以存量书永远拿不到 V43 的卷字段。这里只更新元数据、不碰正文，成本是一次 UPDATE。</p>
     */
    @PostMapping("/internal/articles/chapter-volumes")
    public ApiResponse<Map<String, Object>> backfillChapterVolumes(
            @RequestBody NovelChapterVolumeBackfillRequest request) {
        try {
            int updated = novelArticleService.backfillChapterVolumes(request);
            return ApiResponse.success(Map.of("updated", updated));
        } catch (Exception e) {
            log.error("回填分卷信息失败", e);
            return ApiResponse.error("回填分卷信息失败: " + e.getMessage());
        }
    }

    /**
     * worker 批量写任务日志（抓一章 / 存一章逐条展示）。
     * 与 progress 分开：这里只写 crawler_task_log，不动任务行的进度字段。
     */
    @PostMapping("/internal/tasks/{id}/logs")
    public ApiResponse<Void> logs(@PathVariable Long id, @RequestBody(required = false) List<Map<String, String>> entries) {
        try {
            taskService.appendLogs(id, entries);
            return ApiResponse.success(null);
        } catch (Exception e) {
            return ApiResponse.error("写入任务日志失败: " + e.getMessage());
        }
    }

    @PostMapping("/internal/tasks/{id}/complete")
    public ApiResponse<CrawlerTask> complete(@PathVariable Long id) {
        try {
            return ApiResponse.success(taskService.complete(id));
        } catch (Exception e) {
            return ApiResponse.error("完成任务失败: " + e.getMessage());
        }
    }
    @PostMapping("/internal/tasks/{id}/fail")
    public ApiResponse<CrawlerTask> fail(@PathVariable Long id, @RequestBody(required = false) Map<String, String> request) {
        try {
            String message = request == null ? null : request.get("message");
            return ApiResponse.success(taskService.fail(id, message));
        } catch (Exception e) {
            return ApiResponse.error("标记任务失败失败: " + e.getMessage());
        }
    }
}
