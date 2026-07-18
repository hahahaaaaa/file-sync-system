package com.synccloud.filesync.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class TaskPauseCoordinatorService {
    private final ObjectProvider<FileSyncService> fileSyncServiceProvider;
    private final ObjectProvider<DuplicateDetectorService> duplicateDetectorServiceProvider;
    private final ObjectProvider<VideoStrmProgressService> videoStrmProgressServiceProvider;
    private final ObjectProvider<VideoStrmProbeProgressService> videoStrmProbeProgressServiceProvider;

    public void pauseAllRunningSyncTasks() {
        FileSyncService fileSyncService = fileSyncServiceProvider.getIfAvailable();
        if (fileSyncService == null) return;
        int count = 0;
        for (var p : fileSyncService.getAllRunningProgress()) {
            if (p == null || p.getTaskId() == null) continue;
            fileSyncService.pauseSync(p.getTaskId());
            count++;
        }
        log.info("暂停所有运行中的同步任务: 共 {} 个", count);
    }

    public void pauseAllRunningSyncTasks(String reason, String errorCode, String captchaUrl) {
        FileSyncService fileSyncService = fileSyncServiceProvider.getIfAvailable();
        if (fileSyncService == null) return;
        for (var p : fileSyncService.getAllRunningProgress()) {
            if (p == null || p.getTaskId() == null) continue;
            fileSyncService.pauseSync(p.getTaskId());
            fileSyncService.recordAccountIssuePause(p.getTaskId(), reason, errorCode, captchaUrl);
        }
    }

    public void pauseAllRunningCloud115Tasks(String reason, String errorCode, String captchaUrl) {
        log.warn("暂停所有运行中的115任务: reason={}, errorCode={}", reason, errorCode);
        pauseAllRunningSyncTasks(reason, errorCode, captchaUrl);
        DuplicateDetectorService duplicateDetectorService = duplicateDetectorServiceProvider.getIfAvailable();
        if (duplicateDetectorService != null && duplicateDetectorService.isScanning()) {
            Long taskId = duplicateDetectorService.getProgress() != null ? duplicateDetectorService.getProgress().getTaskId() : null;
            log.warn("暂停排重任务: taskId={}", taskId);
            duplicateDetectorService.pauseTask(taskId);
        }
        VideoStrmProgressService videoStrmProgressService = videoStrmProgressServiceProvider.getIfAvailable();
        if (videoStrmProgressService != null) {
            for (var p : videoStrmProgressService.getAllRunning()) {
                if (p == null || p.getTaskId() == null) continue;
                if ("RUNNING".equals(p.getStatus())) {
                    log.warn("暂停VideoStrm任务: taskId={}", p.getTaskId());
                    videoStrmProgressService.requestPause(p.getTaskId());
                }
            }
        }
        VideoStrmProbeProgressService probeProgressService = videoStrmProbeProgressServiceProvider.getIfAvailable();
        if (probeProgressService != null) {
            for (var p : probeProgressService.getAllRunning()) {
                if (p == null || p.getTaskId() == null) continue;
                if ("RUNNING".equals(p.getStatus())) {
                    log.warn("暂停VideoStrm探测任务: taskId={}", p.getTaskId());
                    probeProgressService.requestPause(p.getTaskId());
                }
            }
        }
    }

    public void resumeAllPausedSyncTasks() {
        log.info("恢复所有已暂停的同步任务");
        FileSyncService fileSyncService = fileSyncServiceProvider.getIfAvailable();
        if (fileSyncService == null) return;
        for (Long taskId : fileSyncService.getPausedTaskIds()) {
            if (taskId == null) continue;
            try {
                fileSyncService.startSync(taskId);
                log.info("已恢复同步任务: taskId={}", taskId);
            } catch (Exception e) {
                log.warn("恢复同步任务失败: taskId={}, error={}", taskId, e.getMessage());
            }
        }
    }

    public List<String> pauseAllRunningCloud115TasksCollect(String reason, String errorCode, String captchaUrl) {
        List<String> paused = new ArrayList<>();
        FileSyncService fileSyncService = fileSyncServiceProvider.getIfAvailable();
        if (fileSyncService != null) {
            for (var p : fileSyncService.getAllRunningProgress()) {
                if (p == null || p.getTaskId() == null) continue;
                paused.add(p.getTaskName() != null && !p.getTaskName().isBlank() ? p.getTaskName() : String.valueOf(p.getTaskId()));
            }
        }
        pauseAllRunningCloud115Tasks(reason, errorCode, captchaUrl);
        return paused;
    }

    public List<String> resumeAllPausedSyncTasksCollect() {
        List<String> resumed = new ArrayList<>();
        FileSyncService fileSyncService = fileSyncServiceProvider.getIfAvailable();
        if (fileSyncService == null) return resumed;
        for (Long taskId : fileSyncService.getPausedTaskIds()) {
            if (taskId == null) continue;
            resumed.add(fileSyncService.getTaskDisplayName(taskId));
        }
        resumeAllPausedSyncTasks();
        return resumed;
    }
}
