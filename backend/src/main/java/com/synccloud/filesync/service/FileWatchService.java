package com.synccloud.filesync.service;

import com.synccloud.filesync.dto.FileWatchMetricsDTO;
import com.synccloud.filesync.entity.SyncTask;
import com.synccloud.filesync.service.filewatch.FileWatchEngine;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 本地文件监控服务
 * 该服务已拆分为 filewatch 包下的多个专用类，当前类作为兼容外观保留。
 *
 * @deprecated 请直接使用 FileWatchEngine 或注入对应的 FileWatchHandler。
 */
@Deprecated
@Slf4j
@Service
@RequiredArgsConstructor
public class FileWatchService {

    private final FileWatchEngine fileWatchEngine;

    public void loadWatchTasks() {
        fileWatchEngine.loadWatchTasks();
    }

    public void startWatching(SyncTask task) {
        fileWatchEngine.startWatching(task);
    }

    public void stopWatching(Long taskId) {
        fileWatchEngine.stopWatching(taskId);
    }

    public void refreshWatch(SyncTask task) {
        fileWatchEngine.refreshWatch(task);
    }

    public FileWatchMetricsDTO getMetrics() {
        return fileWatchEngine.getMetrics();
    }

    public void resetMetrics() {
        fileWatchEngine.resetMetrics();
    }
}
