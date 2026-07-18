package com.synccloud.filesync.service.sync;

import com.synccloud.filesync.dto.SyncProgressDTO;
import com.synccloud.filesync.entity.SyncTask;
import com.synccloud.filesync.model.sync.SyncFileOperation;
import com.synccloud.filesync.model.sync.SyncPausedContext;
import com.synccloud.filesync.model.sync.SyncRecursiveScanState;
import com.synccloud.filesync.model.sync.SyncScanDirectoryCursor;
import com.synccloud.filesync.repository.SyncTaskRepository;
import com.synccloud.filesync.service.PauseStateService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 同步暂停/恢复服务
 * 职责：暂停状态机、暂停上下文持久化与恢复
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SyncPauseResumeService {

    private final DataSource dataSource;
    private final PauseStateService pauseStateService;
    private final SyncTaskRepository taskRepository;
    private final SyncProgressService syncProgressService;
    private final SyncConcurrencyService syncConcurrencyService;

    private final Map<Long, Boolean> pauseRequestedMap = new ConcurrentHashMap<>();
    private final Map<Long, SyncPausedContext> pausedContextMap = new ConcurrentHashMap<>();

    public void pauseSync(Long taskId) {
        java.util.concurrent.atomic.AtomicBoolean running = syncConcurrencyService.getRunningFlag(taskId);
        if (running != null) {
            // 仅标记暂停请求，不直接设为false（让执行线程自己处理保存上下文后退出）
            pauseRequestedMap.put(taskId, true);
            // 为了兼容现有逻辑，还是设为false来触发检查，但在检查处会判断是否为暂停
            running.set(false);
        }
        // 中断正在下载的线程，实现真正的暂停
        syncConcurrencyService.interruptTaskThreads(taskId);
        try {
            taskRepository.findById(taskId).ifPresent(task -> {
                SyncTask.TaskStatus prev = task.getStatus();
                task.setStatus(SyncTask.TaskStatus.PAUSED);
                taskRepository.save(task);
                log.info("任务状态变更: {} {} -> PAUSED", task.getTaskName(), prev);
            });
        } catch (Exception ignored) {
        }

        // 更新内存中的进度状态
        SyncProgressDTO progress = syncProgressService.getProgressMap().get(taskId);
        if (progress != null) {
            progress.setStatus("PAUSED");
            syncProgressService.broadcastProgress(taskId);
        }
    }

    public void stopSync(Long taskId) {
        // 清除暂停请求和上下文
        pauseRequestedMap.remove(taskId);
        pausedContextMap.remove(taskId);

        // 清理数据库中的暂停记录
        pauseStateService.clearPauseState(taskId);

        java.util.concurrent.atomic.AtomicBoolean running = syncConcurrencyService.getRunningFlag(taskId);
        if (running != null) {
            running.set(false);
        }
        // 中断正在下载的线程，实现真正的停止
        syncConcurrencyService.interruptTaskThreads(taskId);

        // 更新数据库状态为 CANCELLED (可选，视需求而定，这里保持原有一致性或明确设为CANCELLED)
        // 为了配合暂停功能，停止应当意味着完全取消
        taskRepository.findById(taskId).ifPresent(task -> {
            SyncTask.TaskStatus prev = task.getStatus();
            task.setStatus(SyncTask.TaskStatus.CANCELLED);
            taskRepository.save(task);
            log.info("任务状态变更: {} {} -> CANCELLED", task.getTaskName(), prev);
        });

        // 即时更新内存进度并广播，避免后续线程覆盖为 COMPLETED
        SyncProgressDTO progress = syncProgressService.getProgressMap().get(taskId);
        if (progress != null) {
            progress.setStatus("CANCELLED");
            syncProgressService.broadcastProgressImmediately(taskId);
        }
        syncProgressService.clearTaskState(taskId);
    }

    public Set<Long> getPausedTaskIds() {
        return new HashSet<>(pausedContextMap.keySet());
    }

    public void savePausedContext(Long taskId, List<SyncFileOperation> uploadOps, List<SyncFileOperation> downloadOps, long totalBytes, int processedCount, long transferredBytes) {
        savePausedContext(taskId, uploadOps, downloadOps, totalBytes, processedCount, transferredBytes, null);
    }

    public void savePausedContext(Long taskId, List<SyncFileOperation> uploadOps, List<SyncFileOperation> downloadOps,
                                  long totalBytes, int processedCount, long transferredBytes,
                                  SyncRecursiveScanState scanState) {
        SyncPausedContext ctx = new SyncPausedContext();
        ctx.uploadOps = uploadOps != null ? new ArrayList<>(uploadOps) : new ArrayList<>();
        ctx.downloadOps = downloadOps != null ? new ArrayList<>(downloadOps) : new ArrayList<>();
        ctx.totalBytes = totalBytes;
        ctx.processedCount = processedCount;
        ctx.transferredBytes = transferredBytes;
        ctx.scanState = copyScanState(scanState);
        pausedContextMap.put(taskId, ctx);

        // 同时持久化到数据库
        SyncProgressDTO progress = syncProgressService.getProgressMap().get(taskId);
        if (progress != null) {
            persistPauseState(taskId, uploadOps, downloadOps, totalBytes, processedCount, transferredBytes, progress, scanState);
        }
    }

    /**
     * 持久化暂停状态到数据库
     */
    public void persistPauseState(Long taskId, List<SyncFileOperation> uploadOps,
                                   List<SyncFileOperation> downloadOps, long totalBytes,
                                   int processedCount, long transferredBytes,
                                   SyncProgressDTO progress) {
        SyncPausedContext ctx = pausedContextMap.get(taskId);
        persistPauseState(taskId, uploadOps, downloadOps, totalBytes, processedCount,
                transferredBytes, progress, ctx != null ? ctx.scanState : null);
    }

    public void persistPauseState(Long taskId, List<SyncFileOperation> uploadOps,
                                   List<SyncFileOperation> downloadOps, long totalBytes,
                                   int processedCount, long transferredBytes,
                                   SyncProgressDTO progress,
                                   SyncRecursiveScanState scanState) {
        try {
            com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            mapper.setVisibility(com.fasterxml.jackson.annotation.PropertyAccessor.FIELD,
                    com.fasterxml.jackson.annotation.JsonAutoDetect.Visibility.ANY);
            mapper.registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule());

            String downloadOpsJson = downloadOps != null && !downloadOps.isEmpty()
                    ? mapper.writeValueAsString(downloadOps) : null;
            String uploadOpsJson = uploadOps != null && !uploadOps.isEmpty()
                    ? mapper.writeValueAsString(uploadOps) : null;

            Map<String, Object> progressMapObj = new HashMap<>();
            progressMapObj.put("totalFiles", progress.getTotalFiles());
            progressMapObj.put("processedFiles", progress.getProcessedFiles());
            progressMapObj.put("totalBytes", progress.getTotalBytes());
            progressMapObj.put("transferredBytes", progress.getTransferredBytes());
            progressMapObj.put("progressPercent", progress.getProgressPercent());
            progressMapObj.put("phase", progress.getPhase());
            String progressJson = mapper.writeValueAsString(progressMapObj);
            String scanStateJson = scanState != null ? mapper.writeValueAsString(copyScanState(scanState)) : null;

            pauseStateService.savePauseState(
                    taskId, downloadOpsJson, uploadOpsJson,
                    totalBytes, processedCount, transferredBytes,
                    progress.getPhase(), progressJson, scanStateJson);
        } catch (Exception e) {
            log.error("持久化暂停状态失败: taskId={}", taskId, e);
        }
    }

    /**
     * 从数据库恢复暂停状态
     */
    public SyncPausedContext restorePauseStateFromDb(Long taskId) {
        try {
            var state = pauseStateService.loadPauseState(taskId);
            if (state == null) return null;

            com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            mapper.setVisibility(com.fasterxml.jackson.annotation.PropertyAccessor.FIELD,
                    com.fasterxml.jackson.annotation.JsonAutoDetect.Visibility.ANY);
            mapper.registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule());

            SyncPausedContext ctx = new SyncPausedContext();
            if (state.getDownloadOpsJson() != null && !state.getDownloadOpsJson().isBlank()) {
                ctx.downloadOps = mapper.readValue(state.getDownloadOpsJson(),
                        new com.fasterxml.jackson.core.type.TypeReference<List<SyncFileOperation>>() {});
            } else {
                ctx.downloadOps = new ArrayList<>();
            }
            if (state.getUploadOpsJson() != null && !state.getUploadOpsJson().isBlank()) {
                ctx.uploadOps = mapper.readValue(state.getUploadOpsJson(),
                        new com.fasterxml.jackson.core.type.TypeReference<List<SyncFileOperation>>() {});
            } else {
                ctx.uploadOps = new ArrayList<>();
            }
            ctx.totalBytes = state.getTotalBytes() != null ? state.getTotalBytes() : 0;
            ctx.processedCount = state.getProcessedCount() != null ? state.getProcessedCount() : 0;
            ctx.transferredBytes = state.getTransferredBytes() != null ? state.getTransferredBytes() : 0;
            if (state.getScanStateJson() != null && !state.getScanStateJson().isBlank()) {
                ctx.scanState = mapper.readValue(state.getScanStateJson(), SyncRecursiveScanState.class);
            }

            log.info("从数据库恢复暂停状态: taskId={}, downloadOps={}, uploadOps={}, processedCount={}, transferredBytes={}, scanState={}",
                    taskId, ctx.downloadOps.size(), ctx.uploadOps.size(), ctx.processedCount, ctx.transferredBytes,
                    ctx.scanState != null ? ctx.scanState.pendingDirectories.size() : 0);
            return ctx;
        } catch (Exception e) {
            log.error("从数据库恢复暂停状态失败: taskId={}", taskId, e);
            return null;
        }
    }

    public boolean isRunning(Long taskId) {
        return syncConcurrencyService.isRunning(taskId);
    }

    // ---- 过渡期间提供给 FileSyncService 的底层访问方法 ----

    public boolean isPauseRequested(Long taskId) {
        return Boolean.TRUE.equals(pauseRequestedMap.get(taskId));
    }

    public void clearPauseRequest(Long taskId) {
        pauseRequestedMap.remove(taskId);
    }

    public void setPauseRequested(Long taskId, boolean value) {
        pauseRequestedMap.put(taskId, value);
    }

    public SyncPausedContext getPausedContext(Long taskId) {
        return pausedContextMap.get(taskId);
    }

    public void setPausedContext(Long taskId, SyncPausedContext ctx) {
        pausedContextMap.put(taskId, ctx);
    }

    public void clearPausedContext(Long taskId) {
        pausedContextMap.remove(taskId);
    }

    public Map<Long, Boolean> getPauseRequestedMap() {
        return pauseRequestedMap;
    }

    public Map<Long, SyncPausedContext> getPausedContextMap() {
        return pausedContextMap;
    }

    private SyncRecursiveScanState copyScanState(SyncRecursiveScanState source) {
        if (source == null) return null;
        SyncRecursiveScanState copy = new SyncRecursiveScanState(source.bidirectional);
        if (source.pendingDirectories != null) {
            for (SyncScanDirectoryCursor cursor : source.pendingDirectories) {
                if (cursor != null) {
                    copy.pendingDirectories.add(new SyncScanDirectoryCursor(
                            cursor.directoryId, cursor.relativePath, cursor.offset));
                }
            }
        }
        if (source.remoteRelativePaths != null) {
            copy.remoteRelativePaths.addAll(source.remoteRelativePaths);
        }
        return copy;
    }
}
