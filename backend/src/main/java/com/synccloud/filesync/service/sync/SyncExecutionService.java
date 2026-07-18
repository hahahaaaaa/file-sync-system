package com.synccloud.filesync.service.sync;

import com.synccloud.filesync.client.Cloud115ApiClient;
import com.synccloud.filesync.dto.SyncProgressDTO;
import com.synccloud.filesync.entity.SyncHistory;
import com.synccloud.filesync.entity.SyncTask;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.model.sync.SyncPausedContext;
import com.synccloud.filesync.repository.SyncTaskRepository;
import com.synccloud.filesync.service.Cloud115AccountIssueService;
import com.synccloud.filesync.service.EmailAlertNotificationService;
import com.synccloud.filesync.service.OAuthService;
import com.synccloud.filesync.service.PauseStateService;
import com.synccloud.filesync.service.sync.engine.BaiduSyncEngine;
import com.synccloud.filesync.service.sync.engine.ObjectStorageSyncEngine;
import com.synccloud.filesync.service.sync.engine.SyncEngine;
import com.synccloud.filesync.service.util.SyncFileLockService;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.nio.file.FileSystems;

/**
 * 同步执行入口/编排器
 * 负责：接收同步请求、验证任务状态、按云类型分派到具体引擎、处理异常和历史记录
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SyncExecutionService {

    private final SyncTaskService syncTaskService;
    private final SyncProgressService syncProgressService;
    private final SyncConcurrencyService syncConcurrencyService;
    private final SyncPauseResumeService syncPauseResumeService;
    private final SyncHistoryService syncHistoryService;
    private final SyncEngine syncEngine;
    private final BaiduSyncEngine baiduSyncEngine;
    private final ObjectStorageSyncEngine objectStorageSyncEngine;
    private final Cloud115ApiClient apiClient;
    private final OAuthService oAuthService;
    private final Cloud115AccountIssueService cloud115AccountIssueService;
    private final EmailAlertNotificationService emailAlertNotificationService;

    // Extra dependencies needed for orchestration
    private final DataSource dataSource;
    private final PauseStateService pauseStateService;
    private final SyncTaskRepository taskRepository;

    private static final long TASK_RUN_DIR_SUPPRESS_MS = 6 * 60 * 60 * 1000L;

    @PostConstruct
    public void init() {
        try (Connection conn = dataSource.getConnection(); Statement st = conn.createStatement()) {
            try { st.execute("ALTER TABLE sync_history ALTER COLUMN operation_type VARCHAR(32)"); } catch (Exception ignored) {}
            try { st.execute("ALTER TABLE sync_history ALTER COLUMN status VARCHAR(32)"); } catch (Exception ignored) {}
            try { st.execute("ALTER TABLE sync_history ALTER COLUMN error_message VARCHAR(2048)"); } catch (Exception ignored) {}
            try {
                ResultSet rs = conn.createStatement().executeQuery(
                        "SELECT CONSTRAINT_NAME FROM INFORMATION_SCHEMA.CONSTRAINTS WHERE TABLE_NAME = 'SYNC_HISTORY' AND CONSTRAINT_TYPE = 'CHECK'");
                while (rs.next()) {
                    String name = rs.getString(1);
                    try { st.execute("ALTER TABLE sync_history DROP CONSTRAINT " + name); } catch (Exception ignored2) {}
                }
            } catch (Exception ignored) {}
        } catch (Exception ignored) {}
    }

    /**
     * 启动同步任务
     */
    @Async
    public void startSync(Long taskId) {
        runSync(taskId, null);
    }

    @Async
    public void startSync(Long taskId, LocalDateTime nextSyncTime) {
        runSync(taskId, nextSyncTime);
    }

    /**
     * 核心编排方法
     */
    public void runSync(Long taskId, LocalDateTime nextSyncTime) {
        SyncTask task = taskRepository.findById(taskId)
                .orElseThrow(() -> new RuntimeException("任务不存在: " + taskId));
        if (task.getExecutionMode() == SyncTask.ExecutionMode.CLIENT) {
            log.warn("跳过客户端同步任务的后端执行: taskId={}, localPath={}", taskId, task.getLocalPath());
            return;
        }
        if (!isWindowsServer() && isWindowsClientPath(task.getLocalPath())) {
            log.warn("拒绝在非 Windows 后端执行 Windows 本机路径同步: taskId={}, localPath={}", taskId, task.getLocalPath());
            throw new BusinessException("Windows 本机路径必须由 Windows 客户端执行，后端不会写入该路径");
        }
        String taskLocalPath = task.getLocalPath();

        if (cloud115AccountIssueService != null && cloud115AccountIssueService.isBlocked()) {
            syncPauseResumeService.pauseSync(taskId);
            var st = cloud115AccountIssueService.getStatus();
            syncHistoryService.recordAccountIssuePause(taskId, "115账号异常，请登录手机App验证激活后继续", st != null ? st.getErrorCode() : "911", st != null ? st.getCaptchaUrl() : null);
            return;
        }

        // 清除暂停标记，防止立即停止
        syncPauseResumeService.getPauseRequestedMap().remove(taskId);

        if (!syncConcurrencyService.tryStartTask(taskId)) {
            log.warn("任务 {} 已在运行中", taskId);
            return;
        }
        long runStartMs = System.currentTimeMillis();

        try {
            log.info("开始执行同步任务: {}", task.getTaskName());

            SyncTask.TaskStatus prevStatus = task.getStatus();
            task.setStatus(SyncTask.TaskStatus.RUNNING);
            taskRepository.save(task);
            log.info("任务状态变更: {} {} -> RUNNING", task.getTaskName(), prevStatus);

            SyncProgressDTO progress;
            // 检查是否有暂停的上下文（内存 -> 数据库）
            SyncPausedContext pausedCtx = syncPauseResumeService.getPausedContextMap().get(taskId);
            if (pausedCtx == null) {
                // 内存中没有，尝试从数据库恢复
                pausedCtx = syncPauseResumeService.restorePauseStateFromDb(taskId);
                if (pausedCtx != null) {
                    syncPauseResumeService.getPausedContextMap().put(taskId, pausedCtx);
                    log.info("任务 {} 从数据库恢复暂停状态", taskId);
                }
            }
            if (pausedCtx != null) {
                log.info("任务 {} 从暂停处恢复", taskId);
                progress = syncProgressService.getProgressMap().get(taskId);
                if (progress == null) {
                    progress = SyncProgressDTO.builder()
                            .taskId(taskId)
                            .taskName(task.getTaskName())
                            .status("RUNNING")
                            .build();
                    syncProgressService.getProgressMap().put(taskId, progress);
                } else {
                    progress.setStatus("RUNNING");
                }
                // 恢复进度显示
                progress.setProcessedFiles(pausedCtx.processedCount);
                progress.setTotalFiles(pausedCtx.processedCount + pausedCtx.uploadOps.size() + pausedCtx.downloadOps.size());
                progress.setTotalBytes(pausedCtx.totalBytes);
                progress.setTransferredBytes(pausedCtx.transferredBytes);
                syncProgressService.broadcastProgress(taskId);
            } else {
                // 新开始的任务，清除可能残留的上下文
                syncPauseResumeService.getPausedContextMap().remove(taskId);
                progress = SyncProgressDTO.builder()
                        .taskId(taskId)
                        .taskName(task.getTaskName())
                        .processedFiles(0)
                        .totalFiles(0)
                        .progressPercent(0)
                        .status("RUNNING")
                        .phase("SCANNING")
                        .build();
                syncProgressService.getProgressMap().put(taskId, progress);
                syncProgressService.broadcastProgress(taskId);
            }

            boolean suppressed = false;
            try {
                if (Boolean.TRUE.equals(task.getRealTimeSync()) && taskLocalPath != null && !taskLocalPath.isBlank()) {
                    SyncFileLockService.markDirectorySyncing(taskLocalPath, TASK_RUN_DIR_SUPPRESS_MS);
                    suppressed = true;
                }

                // 按云类型分派到具体引擎
                String type = task.getCloudAccountType();
                if (type == null || type.isBlank()) {
                    Long legacyId = task.getCloudAccountId();
                    if (legacyId == null) type = "CLOUD115";
                    else if (Long.valueOf(-1L).equals(legacyId)) type = "BAIDU_PAN";
                    else type = "OBJECT_STORAGE";
                }

                if ("BAIDU_PAN".equalsIgnoreCase(type)) {
                    baiduSyncEngine.executeBaiduPanSync(task, progress, taskLocalPath, task.getCloudPath());
                } else if ("OBJECT_STORAGE".equalsIgnoreCase(type)) {
                    if (task.getCloudAccountId() == null) throw new BusinessException("对象存储账号未选择");
                    objectStorageSyncEngine.executeObjectStorageSync(task, progress, taskLocalPath, task.getCloudPath());
                } else {
                    syncEngine.executeSync(task, progress);
                }

                if (Boolean.TRUE.equals(syncPauseResumeService.getPauseRequestedMap().get(taskId))) {
                    log.info("同步任务已暂停: {}", task.getTaskName());
                    syncHistoryService.recordHistory(taskId, SyncHistory.OperationType.TRIGGER, task.getTaskName(), task.getLocalPath(), task.getCloudPath(), null,
                            SyncHistory.OperationStatus.SKIPPED,
                            syncHistoryService.buildTaskRunMessage("任务已暂停/停止，跳过本次周期", nextSyncTime),
                            System.currentTimeMillis() - runStartMs);
                    return;
                }

                SyncTask currentTask = taskRepository.findById(taskId).orElse(task);
                if (currentTask.getStatus() == SyncTask.TaskStatus.CANCELLED) {
                    log.info("同步任务已取消: {}", task.getTaskName());
                    syncHistoryService.recordHistory(taskId, SyncHistory.OperationType.TRIGGER, task.getTaskName(), task.getLocalPath(), task.getCloudPath(), null,
                            SyncHistory.OperationStatus.SKIPPED,
                            syncHistoryService.buildTaskRunMessage("任务已暂停/停止，跳过本次周期", nextSyncTime),
                            System.currentTimeMillis() - runStartMs);
                    return;
                }

                task.setStatus(SyncTask.TaskStatus.COMPLETED);
                task.setLastSyncTime(LocalDateTime.now());
                taskRepository.save(task);
                log.info("任务状态变更: {} RUNNING -> COMPLETED", task.getTaskName());

                progress.setStatus("COMPLETED");
                progress.setProgressPercent(100);
                syncProgressService.broadcastProgress(taskId);

                // 任务完成，清理暂停状态
                pauseStateService.clearPauseState(taskId);
                syncPauseResumeService.getPausedContextMap().remove(taskId);

                log.info("同步任务完成: {}", task.getTaskName());
                syncHistoryService.recordHistory(taskId, SyncHistory.OperationType.TRIGGER, task.getTaskName(), task.getLocalPath(), task.getCloudPath(), null,
                        SyncHistory.OperationStatus.SUCCESS,
                        syncHistoryService.buildTaskRunMessage(null, nextSyncTime),
                        System.currentTimeMillis() - runStartMs);
            } finally {
                if (suppressed) {
                    SyncFileLockService.markDirectorySyncComplete(taskLocalPath);
                }
            }

        } catch (Exception e) {
            log.error("同步任务失败: {}", task.getTaskName(), e);
            if (syncHistoryService.isCloud115AccountIssue(e)) {
                syncPauseResumeService.pauseSync(taskId);
                syncHistoryService.recordAccountIssuePause(taskId, "115账号异常，请登录手机App验证激活后继续", null, null);
                try {
                    SyncProgressDTO progress = syncProgressService.getProgressMap().get(taskId);
                    if (progress != null) {
                        progress.setStatus("PAUSED");
                        progress.setCurrentFile("115账号异常：请在手机App完成验证/激活后继续");
                        syncProgressService.broadcastProgress(taskId);
                    }
                } catch (Exception ignored) {
                }
                return;
            }
            task.setStatus(SyncTask.TaskStatus.FAILED);
            taskRepository.save(task);

            SyncProgressDTO progress = syncProgressService.getProgressMap().get(taskId);
            if (progress != null) {
                progress.setStatus("ERROR");
                syncProgressService.broadcastProgress(taskId);
            }
            syncHistoryService.recordHistory(taskId, SyncHistory.OperationType.TRIGGER, task.getTaskName(), task.getLocalPath(), task.getCloudPath(), null,
                    SyncHistory.OperationStatus.FAILED,
                    syncHistoryService.buildTaskRunMessage(e.getMessage(), nextSyncTime),
                    System.currentTimeMillis() - runStartMs);
            try {
                if (emailAlertNotificationService != null) {
                    emailAlertNotificationService.notifySyncTaskFailed(task, e.getMessage(), nextSyncTime);
                }
            } catch (Exception ignored) {
            }
        } finally {
            if (Boolean.TRUE.equals(task.getRealTimeSync()) && taskLocalPath != null && !taskLocalPath.isBlank()) {
                SyncFileLockService.endDirectorySyncing(taskLocalPath);
            }
            syncConcurrencyService.stopTask(taskId);
        }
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
}
