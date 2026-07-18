package com.synccloud.filesync.controller.sync;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.dto.SyncProgressDTO;
import com.synccloud.filesync.dto.SyncTaskDTO;
import com.synccloud.filesync.entity.OAuthToken;
import com.synccloud.filesync.entity.SyncTask;
import com.synccloud.filesync.scheduler.SyncSchedulerService;
import com.synccloud.filesync.service.CloudAccountService;
import com.synccloud.filesync.service.FileWatchService;
import com.synccloud.filesync.service.OAuthService;
import com.synccloud.filesync.service.RateLimitService;
import com.synccloud.filesync.service.sync.SyncExecutionService;
import com.synccloud.filesync.service.sync.SyncPauseResumeService;
import com.synccloud.filesync.service.sync.SyncProgressService;
import com.synccloud.filesync.service.sync.SyncTaskService;
import com.synccloud.filesync.storage.StorageProvider;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.quartz.SchedulerException;
import org.springframework.web.bind.annotation.*;

import java.nio.file.FileSystems;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * 同步任务控制器 - 任务CRUD、启停
 */
@Slf4j
@RestController
@RequestMapping("/sync")
@RequiredArgsConstructor
public class SyncTaskController {

    private final SyncTaskService syncTaskService;
    private final SyncExecutionService syncExecutionService;
    private final SyncPauseResumeService syncPauseResumeService;
    private final SyncProgressService syncProgressService;
    private final FileWatchService fileWatchService;
    private final SyncSchedulerService syncSchedulerService;
    private final RateLimitService rateLimitService;
    private final CloudAccountService cloudAccountService;
    private final OAuthService oAuthService;

    /**
     * 获取所有同步任务
     */
    @GetMapping("/tasks")
    public ApiResponse<List<SyncTask>> getAllTasks() {
        return ApiResponse.success(syncTaskService.getAllTasks());
    }

    /**
     * 获取任务详情
     */
    @GetMapping("/tasks/{id}")
    public ApiResponse<SyncTask> getTask(@PathVariable Long id) {
        return syncTaskService.getTask(id)
                .map(ApiResponse::success)
                .orElse(ApiResponse.error("任务不存在"));
    }

    /**
     * 创建同步任务
     */
    @PostMapping("/tasks")
    public ApiResponse<SyncTask> createTask(@Valid @RequestBody SyncTaskDTO dto) {
        SyncTask task = syncTaskService.createSyncTask(dto);
        try {
            if (task.isEnabled() && task.getExecutionMode() != SyncTask.ExecutionMode.CLIENT) {
                syncSchedulerService.scheduleTask(task);
            } else {
                syncSchedulerService.unscheduleTask(task.getId());
            }
        } catch (SchedulerException e) {
            log.warn("同步任务调度失败: {}", e.getMessage());
        }
        // 刷新文件监控
        if (task.getExecutionMode() != SyncTask.ExecutionMode.CLIENT) {
            fileWatchService.refreshWatch(task);
        }
        return ApiResponse.success("创建成功", task);
    }

    /**
     * 更新同步任务
     */
    @PutMapping("/tasks/{id}")
    public ApiResponse<SyncTask> updateTask(@PathVariable Long id, @Valid @RequestBody SyncTaskDTO dto) {
        SyncTask task = syncTaskService.updateSyncTask(id, dto);
        try {
            syncSchedulerService.unscheduleTask(id);
            if (task.isEnabled() && task.getExecutionMode() != SyncTask.ExecutionMode.CLIENT) {
                syncSchedulerService.scheduleTask(task);
            }
        } catch (SchedulerException e) {
            log.warn("同步任务调度失败: {}", e.getMessage());
        }
        // 刷新文件监控
        if (task.getExecutionMode() == SyncTask.ExecutionMode.CLIENT) {
            fileWatchService.stopWatching(task.getId());
        } else {
            fileWatchService.refreshWatch(task);
        }
        return ApiResponse.success("更新成功", task);
    }

    /**
     * 删除同步任务
     */
    @DeleteMapping("/tasks/{id}")
    public ApiResponse<Void> deleteTask(@PathVariable Long id) {
        // 停止文件监控
        fileWatchService.stopWatching(id);
        try {
            syncSchedulerService.unscheduleTask(id);
        } catch (SchedulerException e) {
            log.warn("取消同步任务调度失败: {}", e.getMessage());
        }
        syncTaskService.deleteTask(id);
        return ApiResponse.success("删除成功", null);
    }

    /**
     * 启动同步任务
     */
    @PostMapping("/tasks/{id}/start")
    public ApiResponse<Void> startSync(@PathVariable Long id) {
        SyncTask task = syncTaskService.getTask(id).orElseThrow(() -> new RuntimeException("任务不存在: " + id));
        if (task.getExecutionMode() == SyncTask.ExecutionMode.CLIENT) {
            return ApiResponse.error("客户端同步任务需要由 Windows 客户端执行，后端不会访问客户端本机路径");
        }
        if (!isWindowsServer() && isWindowsClientPath(task.getLocalPath())) {
            return ApiResponse.error("Windows 本机路径必须由 Windows 客户端执行，后端不会写入该路径");
        }
        String type = task.getCloudAccountType();
        if (type == null || type.isBlank()) {
            Long legacyId = task.getCloudAccountId();
            if (legacyId == null) type = "CLOUD115";
            else if (Long.valueOf(-1L).equals(legacyId)) type = "BAIDU_PAN";
            else type = "OBJECT_STORAGE";
        }

        StorageProvider provider;
        String oauthAccountId = null;
        Long cloudAccountId = null;
        if ("BAIDU_PAN".equalsIgnoreCase(type)) {
            provider = StorageProvider.BAIDU_PAN;
            if (task.getCloudAccountId() != null && task.getCloudAccountId() > 0) {
                OAuthToken token = oAuthService.getTokenByDbId(task.getCloudAccountId()).orElse(null);
                oauthAccountId = token != null ? token.getAccountId() : null;
            } else {
                oauthAccountId = oAuthService.getActiveToken(StorageProvider.BAIDU_PAN).map(OAuthToken::getAccountId).orElse(null);
            }
        } else if ("OBJECT_STORAGE".equalsIgnoreCase(type)) {
            cloudAccountId = task.getCloudAccountId();
            provider = cloudAccountId != null ? cloudAccountService.getRequired(cloudAccountId).getProvider() : null;
        } else {
            provider = StorageProvider.CLOUD115;
            if (task.getCloudAccountId() != null && task.getCloudAccountId() > 0) {
                OAuthToken token = oAuthService.getTokenByDbId(task.getCloudAccountId()).orElse(null);
                oauthAccountId = token != null ? token.getAccountId() : null;
            } else {
                oauthAccountId = oAuthService.getActiveToken(StorageProvider.CLOUD115).map(OAuthToken::getAccountId).orElse(null);
            }
        }

        if (provider != null && rateLimitService.isRateLimited(provider, oauthAccountId, cloudAccountId)) {
            long remaining = rateLimitService.getRemainingWaitSeconds(provider, oauthAccountId, cloudAccountId);
            CompletableFuture<Void> future = new CompletableFuture<>();
            rateLimitService.addPendingRequest(
                    provider,
                    oauthAccountId,
                    cloudAccountId,
                    "sync-start-" + id + "-" + System.currentTimeMillis(),
                    "同步任务启动: " + id,
                    () -> {
                        syncExecutionService.startSync(id);
                        return null;
                    },
                    future
            );
            return ApiResponse.error("API风控中，已加入队列，剩余 " + remaining + " 秒");
        }
        syncExecutionService.startSync(id);
        return ApiResponse.success("同步任务已启动", null);
    }

    private boolean isWindowsServer() {
        return FileSystems.getDefault().getSeparator().equals("\\");
    }

    private boolean isWindowsClientPath(String path) {
        if (path == null || path.isBlank()) {
            return false;
        }
        String normalized = path.replace('/', '\\');
        return normalized.matches("^[A-Za-z]:\\\\.*")
                || normalized.startsWith("\\\\?\\")
                || normalized.startsWith("\\\\");
    }

    /**
     * 暂停同步任务
     */
    @PostMapping("/tasks/{id}/pause")
    public ApiResponse<Void> pauseSync(@PathVariable Long id) {
        syncPauseResumeService.pauseSync(id);
        return ApiResponse.success("同步任务已暂停", null);
    }

    /**
     * 停止同步任务
     */
    @PostMapping("/tasks/{id}/stop")
    public ApiResponse<Void> stopSync(@PathVariable Long id) {
        syncPauseResumeService.stopSync(id);
        return ApiResponse.success("同步任务已停止", null);
    }

    /**
     * 获取同步进度
     */
    @GetMapping("/tasks/{id}/progress")
    public ApiResponse<SyncProgressDTO> getProgress(@PathVariable Long id) {
        SyncProgressDTO progress = syncProgressService.getProgress(id);
        return ApiResponse.success(progress);
    }

    /**
     * 获取所有运行中任务的进度
     */
    @GetMapping("/progress/running")
    public ApiResponse<List<SyncProgressDTO>> getAllRunningProgress() {
        return ApiResponse.success(syncProgressService.getAllRunningProgress());
    }
}
