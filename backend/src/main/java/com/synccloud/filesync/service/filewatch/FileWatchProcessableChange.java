package com.synccloud.filesync.service.filewatch;

import java.nio.file.Path;
import java.nio.file.WatchEvent;

/**
 * 可处理的文件变化事件（经过滑动窗口防抖处理后）
 */
public class FileWatchProcessableChange {
    public final Long taskId;
    public final Path filePath;
    public final WatchEvent.Kind<?> kind;
    public final Path renameFrom;

    public FileWatchProcessableChange(Long taskId, Path filePath, WatchEvent.Kind<?> kind, Path renameFrom) {
        this.taskId = taskId;
        this.filePath = filePath;
        this.kind = kind;
        this.renameFrom = renameFrom;
    }
}
