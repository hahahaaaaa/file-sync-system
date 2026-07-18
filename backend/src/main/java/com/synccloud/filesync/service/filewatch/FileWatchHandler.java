package com.synccloud.filesync.service.filewatch;

import com.synccloud.filesync.entity.SyncTask;

import java.nio.file.Path;
import java.util.List;

/**
 * 文件监控处理器接口
 * 每个云存储提供商实现此接口以处理文件变化事件
 */
public interface FileWatchHandler {

    /**
     * 判断是否支持处理该同步任务
     */
    boolean supports(SyncTask task);

    /**
     * 处理一批文件变化事件
     */
    void handleChanges(SyncTask task, Path basePath, List<FileWatchProcessableChange> changes);

    /**
     * 定时心跳，用于重试队列等后台任务
     */
    default void onTick() {}
}
