package com.synccloud.filesync.service.duplicate;

import com.synccloud.filesync.dto.DuplicateProgressDTO;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 重复文件扫描上下文
 */
public class ScanContext {
    private final List<String> directories;
    private final List<String> types;
    private final List<String> suffixes;
    private final Long taskId;
    private final AtomicBoolean stopRequested;
    private final AtomicInteger scannedCount;
    private final DuplicateProgressDTO progress;
    private final SimpMessagingTemplate messagingTemplate;
    private final Runnable stopChecker;
    private final AtomicInteger lastBroadcast = new AtomicInteger(0);
    private final Object progressLock = new Object();

    public ScanContext(List<String> directories, List<String> types, List<String> suffixes,
                       Long taskId, AtomicBoolean stopRequested, AtomicInteger scannedCount,
                       DuplicateProgressDTO progress, SimpMessagingTemplate messagingTemplate,
                       Runnable stopChecker) {
        this.directories = directories;
        this.types = types;
        this.suffixes = suffixes;
        this.taskId = taskId;
        this.stopRequested = stopRequested;
        this.scannedCount = scannedCount;
        this.progress = progress;
        this.messagingTemplate = messagingTemplate;
        this.stopChecker = stopChecker;
    }

    public List<String> getDirectories() {
        return directories;
    }

    public List<String> getTypes() {
        return types;
    }

    public List<String> getSuffixes() {
        return suffixes;
    }

    public Long getTaskId() {
        return taskId;
    }

    public AtomicBoolean getStopRequested() {
        return stopRequested;
    }

    public AtomicInteger getScannedCount() {
        return scannedCount;
    }

    public DuplicateProgressDTO getProgress() {
        return progress;
    }

    public SimpMessagingTemplate getMessagingTemplate() {
        return messagingTemplate;
    }

    public AtomicInteger getLastBroadcast() {
        return lastBroadcast;
    }

    public Object getProgressLock() {
        return progressLock;
    }

    public void checkStop() {
        if (stopChecker != null) {
            stopChecker.run();
        } else if (stopRequested != null && stopRequested.get()) {
            throw new ScanPausedException();
        }
    }

    public void broadcastProgress() {
        if (progress != null && messagingTemplate != null) {
            messagingTemplate.convertAndSend("/topic/duplicate-progress", progress);
        }
    }
}
