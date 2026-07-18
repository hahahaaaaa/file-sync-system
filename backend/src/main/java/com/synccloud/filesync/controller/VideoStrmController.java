package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.dto.VideoStrmProbeRunRequest;
import com.synccloud.filesync.dto.VideoStrmProgressDTO;
import com.synccloud.filesync.dto.VideoStrmTaskDTO;
import com.synccloud.filesync.entity.VideoStrmMapping;
import com.synccloud.filesync.entity.VideoStrmTask;
import com.synccloud.filesync.repository.VideoStrmMappingRepository;
import com.synccloud.filesync.repository.VideoStrmTaskRepository;
import com.synccloud.filesync.scheduler.VideoStrmSchedulerService;
import com.synccloud.filesync.service.VideoStrmProgressService;
import com.synccloud.filesync.service.VideoStrmProbeRunnerService;
import com.synccloud.filesync.service.VideoStrmProbeProgressService;
import com.synccloud.filesync.service.VideoStrmProbeStateService;
import com.synccloud.filesync.service.VideoStrmRunnerService;
import com.synccloud.filesync.model.videostrm.RunSummary;
import com.synccloud.filesync.service.VideoStrmService;
import com.synccloud.filesync.service.Cloud115AccountIssueService;
import com.synccloud.filesync.service.RateLimitService;
import com.synccloud.filesync.util.RedirectUrlUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.quartz.SchedulerException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.web.bind.annotation.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.concurrent.CompletableFuture;

@Slf4j
@RestController
@RequestMapping({"/video-strm", "/api/video-strm"})
@RequiredArgsConstructor
public class VideoStrmController {
    private final VideoStrmTaskRepository taskRepository;
    private final VideoStrmMappingRepository mappingRepository;
    private final VideoStrmService videoStrmService;
    private final VideoStrmSchedulerService schedulerService;
    private final com.synccloud.filesync.service.VideoStrmFileWatchService watchService;
    private final com.synccloud.filesync.service.MediaLibraryRefreshService mediaLibraryRefreshService;
    private final VideoStrmRunnerService runnerService;
    private final VideoStrmProgressService progressService;
    private final VideoStrmProbeRunnerService probeRunnerService;
    private final VideoStrmProbeStateService probeStateService;
    private final VideoStrmProbeProgressService probeProgressService;
    private final Cloud115AccountIssueService cloud115AccountIssueService;
    private final RateLimitService rateLimitService;
    private final com.synccloud.filesync.service.BatchDeleteService batchDeleteService;

    @GetMapping("/tasks")
    public ApiResponse<List<VideoStrmTaskDTO>> listTasks() {
        List<VideoStrmTask> tasks = taskRepository.findAll();
        List<VideoStrmTaskDTO> dtos = tasks.stream()
                .map(videoStrmService::toTaskDto)
                .toList();
        return ApiResponse.success(dtos);
    }

    @PostMapping("/tasks")
    public ApiResponse<VideoStrmTask> createTask(@RequestBody VideoStrmTask task) {
        try {
            if (task.getGenerateMode() != null) {
                String gm = task.getGenerateMode().toUpperCase();
                if (!"FULL".equals(gm) && !"SEPARATE".equals(gm)) {
                    return ApiResponse.error("generateMode 必须是 FULL 或 SEPARATE");
                }
                task.setGenerateMode(gm);
            }
            if (task.getRefreshMode() != null) {
                String rm = task.getRefreshMode().toUpperCase();
                if (!"FAILED_ONLY".equals(rm) && !"SCHEDULED".equals(rm) && !"ALL".equals(rm)) {
                    return ApiResponse.error("refreshMode 必须是 FAILED_ONLY 或 SCHEDULED");
                }
                if ("ALL".equals(rm)) rm = "SCHEDULED";
                task.setRefreshMode(rm);
            }
            if (task.getRedirectBaseUrl() != null) {
                task.setRedirectBaseUrl(RedirectUrlUtils.normalizeBaseUrl(task.getRedirectBaseUrl()));
            }
            VideoStrmTask saved = taskRepository.save(task);
            if (Boolean.TRUE.equals(saved.getEnabled())) {
                schedulerService.scheduleTask(saved);
            }
            if (Boolean.TRUE.equals(saved.getRealTimeWatchEnabled())) {
                watchService.startOrUpdateWatch(saved.getId());
            }
            return ApiResponse.success(saved);
        } catch (Exception e) {
            log.error("创建STRM任务失败", e);
            return ApiResponse.error("创建STRM任务失败: " + e.getMessage());
        }
    }

    @PutMapping("/tasks/{id}")
    public ApiResponse<VideoStrmTask> updateTask(@PathVariable Long id, @RequestBody VideoStrmTask task) {
        try {
            VideoStrmTask existing = taskRepository.findById(id).orElseThrow(() -> new IllegalArgumentException("任务不存在"));
            
            if (task.getTaskName() != null) {
                existing.setTaskName(task.getTaskName());
            }
            if (task.getCloudAccountId() != null) {
                existing.setCloudAccountId(task.getCloudAccountId());
            }
            if (task.getRootPath() != null) {
                existing.setRootPath(task.getRootPath());
            }
            if (task.getOutputBasePath() != null) {
                existing.setOutputBasePath(task.getOutputBasePath());
            }
            if (task.getRecursive() != null) {
                existing.setRecursive(task.getRecursive());
            }
            if (task.getConcurrency() != null) {
                existing.setConcurrency(task.getConcurrency());
            }
            if (task.getCronExpression() != null) {
                existing.setCronExpression(task.getCronExpression());
            }
            if (task.getEnabled() != null) {
                existing.setEnabled(task.getEnabled());
            }
            if (task.getDeleteCloudWhenStrmMissing() != null) {
                existing.setDeleteCloudWhenStrmMissing(task.getDeleteCloudWhenStrmMissing());
            }
            if (task.getDeleteStrmWhenCloudMissing() != null) {
                existing.setDeleteStrmWhenCloudMissing(task.getDeleteStrmWhenCloudMissing());
            }
            if (task.getRealTimeWatchEnabled() != null) {
                existing.setRealTimeWatchEnabled(task.getRealTimeWatchEnabled());
            }
            if (task.getUrlExpiryHours() != null) {
                existing.setUrlExpiryHours(task.getUrlExpiryHours());
            }
            if (task.getProbeEnabled() != null) {
                existing.setProbeEnabled(task.getProbeEnabled());
            }
            if (task.getProbeIntervalMinutes() != null) {
                existing.setProbeIntervalMinutes(task.getProbeIntervalMinutes());
            }
            if (task.getEmbyRefreshEnabled() != null) {
                existing.setEmbyRefreshEnabled(task.getEmbyRefreshEnabled());
            }
            if (task.getEmbyAccountId() != null) {
                existing.setEmbyAccountId(task.getEmbyAccountId());
            }
            if (task.getEmbyServerUrl() != null) {
                String url = task.getEmbyServerUrl().trim();
                existing.setEmbyServerUrl(url.isEmpty() ? null : url);
            }
            if (task.getEmbyApiKey() != null) {
                String key = task.getEmbyApiKey().trim();
                existing.setEmbyApiKey(key.isEmpty() ? null : key);
            }
            if (task.getEmbyRefreshMode() != null) {
                existing.setEmbyRefreshMode(task.getEmbyRefreshMode());
            }
            if (task.getEmbyLibraryIds() != null) {
                String ids = task.getEmbyLibraryIds().trim();
                existing.setEmbyLibraryIds(ids.isEmpty() ? null : ids);
            }
            if (task.getGenerateMode() != null) {
                String gm = task.getGenerateMode().toUpperCase();
                if (!"FULL".equals(gm) && !"SEPARATE".equals(gm)) {
                    return ApiResponse.error("generateMode 必须是 FULL 或 SEPARATE");
                }
                existing.setGenerateMode(gm);
            }
            if (task.getRefreshMode() != null) {
                String rm = task.getRefreshMode().toUpperCase();
                if (!"FAILED_ONLY".equals(rm) && !"SCHEDULED".equals(rm) && !"ALL".equals(rm)) {
                    return ApiResponse.error("refreshMode 必须是 FAILED_ONLY 或 SCHEDULED");
                }
                if ("ALL".equals(rm)) rm = "SCHEDULED";
                existing.setRefreshMode(rm);
            }
            if (task.getRefreshCronExpression() != null) {
                existing.setRefreshCronExpression(task.getRefreshCronExpression());
            }
            if (task.getPlaybackFailedSeconds() != null) {
                existing.setPlaybackFailedSeconds(task.getPlaybackFailedSeconds());
            }
            if (task.getWebhookEnabled() != null) {
                existing.setWebhookEnabled(task.getWebhookEnabled());
            }
            if (task.getRedirectEnabled() != null) {
                existing.setRedirectEnabled(task.getRedirectEnabled());
            }
            if (task.getRedirectBaseUrl() != null) {
                existing.setRedirectBaseUrl(RedirectUrlUtils.normalizeBaseUrl(task.getRedirectBaseUrl()));
            }
            
            VideoStrmTask saved = taskRepository.save(existing);

            try {
                schedulerService.unscheduleTask(id);
            } catch (SchedulerException ignored) {
            }
            watchService.stopWatch(id);
            if (Boolean.TRUE.equals(saved.getEnabled())) {
                schedulerService.scheduleTask(saved);
            }
            if (Boolean.TRUE.equals(saved.getRealTimeWatchEnabled())) {
                watchService.startOrUpdateWatch(saved.getId());
            }
            return ApiResponse.success(saved);
        } catch (Exception e) {
            log.error("更新STRM任务失败", e);
            return ApiResponse.error("更新STRM任务失败: " + e.getMessage());
        }
    }

    @DeleteMapping("/tasks/{id}")
    public ApiResponse<Void> deleteTask(@PathVariable Long id) {
        try {
            try {
                schedulerService.unscheduleTask(id);
            } catch (SchedulerException ignored) {
            }
            watchService.stopWatch(id);
            mappingRepository.findByTaskId(id).forEach(mappingRepository::delete);
            taskRepository.deleteById(id);
            return ApiResponse.success("已删除任务", null);
        } catch (Exception e) {
            log.error("删除STRM任务失败", e);
            return ApiResponse.error("删除STRM任务失败: " + e.getMessage());
        }
    }

    @PostMapping("/tasks/{id}/run")
    public ApiResponse<RunSummary> runTask(@PathVariable Long id, @RequestParam(required = false) String operator) {
        try {
            VideoStrmTask task = taskRepository.findById(id).orElseThrow(() -> new IllegalArgumentException("任务不存在"));
            if (cloud115AccountIssueService != null && cloud115AccountIssueService.isBlocked()) {
                var st = cloud115AccountIssueService.getStatus();
                videoStrmService.recordAccountIssuePause(id, operator, st != null ? st.getErrorCode() : "911", st != null ? st.getCaptchaUrl() : null);
                return ApiResponse.error("115账号异常：请在手机App完成验证/激活后，在系统设置页点击“已完成验证，继续运行”", "911");
            }
            boolean isCloud115 = task.getCloudAccountId() == null || task.getCloudAccountId() == 0L;
            if (isCloud115 && rateLimitService.isRateLimited()) {
                long remaining = rateLimitService.getRemainingWaitSeconds();
                CompletableFuture<Void> future = new CompletableFuture<>();
                rateLimitService.addPendingRequest(
                        "video-strm-run-" + id + "-" + System.currentTimeMillis(),
                        "STRM任务运行: " + id,
                        () -> {
                            videoStrmService.runTask(id, operator);
                            return null;
                        },
                        future
                );
                return ApiResponse.error("API风控中，已加入队列，剩余 " + remaining + " 秒");
            }
            RunSummary summary = videoStrmService.runTask(id, operator);
            return ApiResponse.success(summary);
        } catch (Exception e) {
            log.error("执行STRM任务失败", e);
            return ApiResponse.error("执行STRM任务失败: " + e.getMessage());
        }
    }

    @PostMapping("/tasks/{id}/run-async")
    public ApiResponse<VideoStrmProgressDTO> runTaskAsync(@PathVariable Long id, @RequestParam(required = false) String operator) {
        try {
            VideoStrmTask task = taskRepository.findById(id).orElseThrow(() -> new IllegalArgumentException("任务不存在"));
            if (cloud115AccountIssueService != null && cloud115AccountIssueService.isBlocked()) {
                var st = cloud115AccountIssueService.getStatus();
                videoStrmService.recordAccountIssuePause(id, operator, st != null ? st.getErrorCode() : "911", st != null ? st.getCaptchaUrl() : null);
                return ApiResponse.error("115账号异常：请在手机App完成验证/激活后，在系统设置页点击“已完成验证，继续运行”", "911");
            }
            boolean isCloud115 = task.getCloudAccountId() == null || task.getCloudAccountId() == 0L;
            if (isCloud115 && rateLimitService.isRateLimited()) {
                long remaining = rateLimitService.getRemainingWaitSeconds();
                CompletableFuture<Void> future = new CompletableFuture<>();
                rateLimitService.addPendingRequest(
                        "video-strm-run-async-" + id + "-" + System.currentTimeMillis(),
                        "STRM任务异步运行: " + id,
                        () -> {
                            runnerService.runAsync(id, operator);
                            return null;
                        },
                        future
                );
                return ApiResponse.error("API风控中，已加入队列，剩余 " + remaining + " 秒");
            }
            VideoStrmProgressDTO started = runnerService.runAsync(id, operator);
            return ApiResponse.success(started);
        } catch (Exception e) {
            log.error("执行STRM任务失败", e);
            return ApiResponse.error("执行STRM任务失败: " + e.getMessage());
        }
    }

    @PostMapping("/tasks/{id}/probe-run")
    public ApiResponse<Void> runProbeAsync(@PathVariable Long id, @RequestBody(required = false) VideoStrmProbeRunRequest req) {
        try {
            VideoStrmTask task = taskRepository.findById(id).orElseThrow(() -> new IllegalArgumentException("任务不存在"));
            if (cloud115AccountIssueService != null && cloud115AccountIssueService.isBlocked()) {
                var st = cloud115AccountIssueService.getStatus();
                videoStrmService.recordAccountIssuePause(id, req != null ? req.getOperator() : null, st != null ? st.getErrorCode() : "911", st != null ? st.getCaptchaUrl() : null);
                return ApiResponse.error("115账号异常：请在手机App完成验证/激活后，在系统设置页点击“已完成验证，继续运行”", "911");
            }
            if (!probeStateService.tryStart(id)) {
                return ApiResponse.success("探测已在运行中", null);
            }
            task.setProbeLastRunAt(java.time.LocalDateTime.now());
            taskRepository.save(task);
            Integer refreshConcurrency = req != null ? req.getRefreshConcurrency() : null;
            String operator = req != null ? req.getOperator() : null;
            probeRunnerService.runProbe(id, operator, refreshConcurrency);
            return ApiResponse.success("已启动探测", null);
        } catch (Exception e) {
            log.error("启动STRM探测失败", e);
            return ApiResponse.error("启动探测失败: " + e.getMessage());
        }
    }

    @PostMapping("/tasks/{id}/pause")
    public ApiResponse<VideoStrmProgressDTO> pause(@PathVariable Long id) {
        // 优先检查运行中的任务
        VideoStrmProgressDTO taskProgress = progressService.get(id);
        if (taskProgress != null && "RUNNING".equals(taskProgress.getStatus())) {
            boolean ok = progressService.requestPause(id);
            return ok ? ApiResponse.success("任务已暂停", progressService.get(id)) : ApiResponse.error("任务暂停失败");
        }

        // 其次检查运行中的探测任务
        VideoStrmProgressDTO probeProgress = probeProgressService.get(id);
        if (probeProgress != null && "RUNNING".equals(probeProgress.getStatus())) {
            boolean ok = probeProgressService.requestPause(id);
            return ok ? ApiResponse.success("探测任务已暂停", probeProgressService.get(id)) : ApiResponse.error("探测任务暂停失败");
        }

        return ApiResponse.error("任务不在运行中，无法暂停");
    }

    @PostMapping("/tasks/{id}/resume")
    public ApiResponse<VideoStrmProgressDTO> resume(@PathVariable Long id) {
        // 优先检查暂停中的任务
        VideoStrmProgressDTO taskProgress = progressService.get(id);
        if (taskProgress != null && "PAUSED".equals(taskProgress.getStatus())) {
            boolean ok = progressService.requestResume(id);
            return ok ? ApiResponse.success("任务已继续", progressService.get(id)) : ApiResponse.error("任务继续失败");
        }

        // 其次检查暂停中的探测任务
        VideoStrmProgressDTO probeProgress = probeProgressService.get(id);
        if (probeProgress != null && "PAUSED".equals(probeProgress.getStatus())) {
            boolean ok = probeProgressService.requestResume(id);
            return ok ? ApiResponse.success("探测任务已继续", probeProgressService.get(id)) : ApiResponse.error("探测任务继续失败");
        }

        return ApiResponse.error("任务未处于暂停状态，无法继续");
    }

    @GetMapping("/tasks/{id}/probe-progress")
    public ApiResponse<VideoStrmProgressDTO> getProbeProgress(@PathVariable Long id) {
        return ApiResponse.success(probeProgressService.get(id));
    }

    @GetMapping("/probe-progress/running")
    public ApiResponse<List<VideoStrmProgressDTO>> getAllRunningProbeProgress() {
        return ApiResponse.success(probeProgressService.getAllRunning());
    }

    @GetMapping("/tasks/{id}/progress")
    public ApiResponse<VideoStrmProgressDTO> getTaskProgress(@PathVariable Long id) {
        return ApiResponse.success(progressService.get(id));
    }

    @GetMapping("/progress/running")
    public ApiResponse<List<VideoStrmProgressDTO>> getAllRunningProgress() {
        return ApiResponse.success(progressService.getAllRunning());
    }

    @GetMapping("/mappings")
    public ApiResponse<Page<VideoStrmMapping>> listMappings(@RequestParam Long taskId,
                                                            @RequestParam(required = false) String status,
                                                            @RequestParam(required = false) String keyword,
                                                            @RequestParam(defaultValue = "0") int page,
                                                            @RequestParam(defaultValue = "20") int size) {
        try {
            VideoStrmMapping.Status st = null;
            if (status != null && !status.isBlank()) {
                st = VideoStrmMapping.Status.valueOf(status);
            }
            Page<VideoStrmMapping> mappings = mappingRepository.searchByTask(taskId, st, keyword, PageRequest.of(Math.max(0, page), Math.max(1, size)));
            return ApiResponse.success(mappings);
        } catch (Exception e) {
            log.error("获取映射列表失败", e);
            return ApiResponse.error("获取映射列表失败: " + e.getMessage());
        }
    }

    @PostMapping("/mappings/{id}/regenerate")
    public ApiResponse<Void> regenerate(@PathVariable Long id, @RequestParam(required = false) String operator) {
        try {
            VideoStrmMapping mapping = mappingRepository.findById(id).orElseThrow(() -> new IllegalArgumentException("映射不存在"));
            VideoStrmTask task = taskRepository.findById(mapping.getTaskId()).orElseThrow(() -> new IllegalArgumentException("任务不存在"));
            Path strmPath = Paths.get(mapping.getStrmPath());
            Files.deleteIfExists(strmPath);
            mapping.setStatus(VideoStrmMapping.Status.ACTIVE);
            mappingRepository.save(mapping);
            videoStrmService.runTask(task.getId(), operator);
            return ApiResponse.success("已触发重新生成", null);
        } catch (Exception e) {
            log.error("重新生成失败", e);
            return ApiResponse.error("重新生成失败: " + e.getMessage());
        }
    }

    @DeleteMapping("/mappings/{id}")
    public ApiResponse<Void> deleteMapping(@PathVariable Long id, 
                                          @RequestParam(defaultValue = "false") boolean immediate) {
        try {
            VideoStrmMapping mapping = mappingRepository.findById(id).orElseThrow(() -> new IllegalArgumentException("映射不存在"));
            Long taskId = mapping.getTaskId();
            
            if (immediate) {
                // 立即删除模式
                mappingRepository.delete(mapping);
                return ApiResponse.success("已删除映射", null);
            }
            
            // 防抖删除模式
            String batchKey = "mapping-delete-task-" + taskId;
            int pendingCount = batchDeleteService.getPendingCount(batchKey);
            
            batchDeleteService.submitDelete(batchKey, id, 5, itemIds -> {
                List<VideoStrmMapping> mappingsToDelete = mappingRepository.findAllById(itemIds);
                mappingRepository.deleteAll(mappingsToDelete);
                log.info("批量删除映射完成: taskId={}, count={}", taskId, itemIds.size());
            });
            
            return ApiResponse.success(String.format("删除请求已加入队列，将在5秒内执行（当前队列: %d）", pendingCount + 1), null);
        } catch (Exception e) {
            log.error("删除映射失败", e);
            return ApiResponse.error("删除映射失败: " + e.getMessage());
        }
    }

    @PostMapping("/mappings/{id}/delete-strm")
    public ApiResponse<Void> deleteStrm(@PathVariable Long id,
                                        @RequestParam(defaultValue = "false") boolean immediate) {
        try {
            VideoStrmMapping mapping = mappingRepository.findById(id).orElseThrow(() -> new IllegalArgumentException("映射不存在"));
            Long taskId = mapping.getTaskId();

            if (immediate) {
                // 立即删除模式
                Files.deleteIfExists(Paths.get(mapping.getStrmPath()));
                return ApiResponse.success("已删除STRM文件", null);
            }

            // 防抖删除模式
            String batchKey = "strm-delete-task-" + taskId;
            int pendingCount = batchDeleteService.getPendingCount(batchKey);

            batchDeleteService.submitDelete(batchKey, id, 5, itemIds -> {
                for (Long mappingId : itemIds) {
                    VideoStrmMapping m = mappingRepository.findById(mappingId).orElse(null);
                    if (m != null && m.getStrmPath() != null) {
                        try {
                            Files.deleteIfExists(Paths.get(m.getStrmPath()));
                        } catch (Exception ex) {
                            log.warn("删除STRM文件失败: mappingId={}, path={}, error={}",
                                    mappingId, m.getStrmPath(), ex.getMessage());
                        }
                    }
                }
                log.info("批量删除STRM文件完成: taskId={}, count={}", taskId, itemIds.size());
            });

            return ApiResponse.success(String.format("删除请求已加入队列，将在5秒内执行（当前队列: %d）", pendingCount + 1), null);
        } catch (Exception e) {
            log.error("删除STRM失败", e);
            return ApiResponse.error("删除STRM失败: " + e.getMessage());
        }
    }

    @PostMapping("/mappings/batch-flush")
    public ApiResponse<Void> flushBatchDeletes(@RequestParam Long taskId) {
        try {
            // 立即执行映射删除队列
            String mappingBatchKey = "mapping-delete-task-" + taskId;
            int mappingPending = batchDeleteService.getPendingCount(mappingBatchKey);
            if (mappingPending > 0) {
                batchDeleteService.flushBatch(mappingBatchKey, itemIds -> {
                    List<VideoStrmMapping> mappingsToDelete = mappingRepository.findAllById(itemIds);
                    mappingRepository.deleteAll(mappingsToDelete);
                    log.info("手动刷新批量删除映射完成: taskId={}, count={}", taskId, itemIds.size());
                });
            }

            // 立即执行 STRM 文件删除队列
            String strmBatchKey = "strm-delete-task-" + taskId;
            int strmPending = batchDeleteService.getPendingCount(strmBatchKey);
            if (strmPending > 0) {
                batchDeleteService.flushBatch(strmBatchKey, itemIds -> {
                    for (Long mappingId : itemIds) {
                        VideoStrmMapping m = mappingRepository.findById(mappingId).orElse(null);
                        if (m != null && m.getStrmPath() != null) {
                            try {
                                Files.deleteIfExists(Paths.get(m.getStrmPath()));
                            } catch (Exception ex) {
                                log.warn("手动刷新删除STRM文件失败: mappingId={}, path={}, error={}",
                                        mappingId, m.getStrmPath(), ex.getMessage());
                            }
                        }
                    }
                    log.info("手动刷新批量删除STRM文件完成: taskId={}, count={}", taskId, itemIds.size());
                });
            }

            int totalFlushed = mappingPending + strmPending;
            if (totalFlushed > 0) {
                return ApiResponse.success(String.format("已立即执行 %d 个待删除请求", totalFlushed), null);
            } else {
                return ApiResponse.success("没有待执行的删除请求", null);
            }
        } catch (Exception e) {
            log.error("刷新批量删除失败", e);
            return ApiResponse.error("刷新批量删除失败: " + e.getMessage());
        }
    }

    @PostMapping("/emby/test")
    public ApiResponse<Boolean> testEmby(@RequestBody Map<String, String> req) {
        String serverUrl = req.get("serverUrl");
        String apiKey = req.get("apiKey");
        try {
            boolean ok = mediaLibraryRefreshService.testConnection(serverUrl, apiKey);
            return ApiResponse.success(ok);
        } catch (Exception e) {
            return ApiResponse.error("测试连接失败: " + e.getMessage());
        }
    }

    @PostMapping("/emby/refresh")
    public ApiResponse<Void> refreshEmby(@RequestParam Long taskId, @RequestParam(required = false) String operator) {
        try {
            VideoStrmTask task = taskRepository.findById(taskId).orElseThrow(() -> new IllegalArgumentException("任务不存在"));
            mediaLibraryRefreshService.requestRefresh(task, operator);
            return ApiResponse.success("已触发刷新", null);
        } catch (Exception e) {
            return ApiResponse.error("触发刷新失败: " + e.getMessage());
        }
    }
}
