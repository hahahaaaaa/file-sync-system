package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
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
import com.synccloud.filesync.entity.CrawlerBrowserInstance;
import com.synccloud.filesync.entity.CrawlerProxy;
import com.synccloud.filesync.entity.CrawlerSessionBundle;
import com.synccloud.filesync.entity.CrawlerSite;
import com.synccloud.filesync.entity.CrawlerTask;
import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.repository.CrawlerSiteRepository;
import com.synccloud.filesync.service.CrawlerRuntimeConfigService;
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
    private final CrawlerSiteRepository siteRepository;
    private final CrawlerSettingsService settingsService;
    private final NovelArticleService novelArticleService;
    private final CrawlerRuntimeConfigService runtimeConfigService;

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

    @GetMapping("/tasks/{id}/logs")
    public ApiResponse<List<CrawlerTaskLogEntry>> logs(@PathVariable Long id) {
        return ApiResponse.success(taskService.getLogs(id));
    }

    @GetMapping("/sites")
    public ApiResponse<List<CrawlerSite>> listSites() {
        return ApiResponse.success(siteRepository.findAll());
    }

    @PutMapping("/sites/{code}")
    public ApiResponse<CrawlerSite> updateSite(@PathVariable String code, @RequestBody CrawlerSite request) {
        try {
            CrawlerSite existing = siteRepository.findById(code)
                    .orElseThrow(() -> new IllegalArgumentException("站点不存在: " + code));
            if (request.getName() != null) existing.setName(request.getName());
            if (request.getBaseUrl() != null) existing.setBaseUrl(request.getBaseUrl());
            if (request.getAdapter() != null) existing.setAdapter(request.getAdapter());
            if (request.getEnabled() != null) existing.setEnabled(request.getEnabled());
            if (request.getSelectorConfigJson() != null) existing.setSelectorConfigJson(request.getSelectorConfigJson());
            return ApiResponse.success(siteRepository.save(existing));
        } catch (Exception e) {
            return ApiResponse.error("更新站点失败: " + e.getMessage());
        }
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

    @GetMapping("/browser-sessions")
    public ApiResponse<List<CrawlerSessionBundle>> listBrowserSessions(@RequestParam(required = false) String siteCode) {
        return ApiResponse.success(settingsService.listSessionBundles(siteCode));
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

    @PostMapping("/internal/articles/existing-source-ids")
    public ApiResponse<Map<String, List<String>>> existingSourceIds(@RequestParam String siteCode,
                                                                    @RequestBody List<String> sourceIds) {
        return ApiResponse.success(Map.of("sourceIds", novelArticleService.findExistingSourceIds(siteCode, sourceIds)));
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
    public ApiResponse<NovelChapter> saveArticleChapter(@RequestBody NovelArticleChapterSaveRequest request) {
        try {
            return ApiResponse.success(novelArticleService.saveChapterFromWorker(request));
        } catch (Exception e) {
            log.error("保存小说章节失败", e);
            return ApiResponse.error("保存小说章节失败: " + e.getMessage());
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
