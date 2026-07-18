package com.synccloud.filesync.model.cache;

import java.util.Collections;
import java.util.Map;
import java.util.Set;

/**
 * 目录树缓存快照
 */
public class Snapshot {
    private final boolean ready;
    private final long lastSuccessAtMs;
    private final long lastAttemptAtMs;
    private final int consecutiveFailures;
    private final int fileCount;
    private final String lastMessage;
    private final Map<String, DirNode> idToDir;
    private final Map<String, String> pathToId;
    private final Set<String> dirtyDirIds;
    private final Set<String> trackedDirIds;

    public Snapshot(boolean ready,
                    long lastSuccessAtMs,
                    long lastAttemptAtMs,
                    int consecutiveFailures,
                    int fileCount,
                    String lastMessage,
                    Map<String, DirNode> idToDir,
                    Map<String, String> pathToId,
                    Set<String> dirtyDirIds,
                    Set<String> trackedDirIds) {
        this.ready = ready;
        this.lastSuccessAtMs = lastSuccessAtMs;
        this.lastAttemptAtMs = lastAttemptAtMs;
        this.consecutiveFailures = consecutiveFailures;
        this.fileCount = fileCount;
        this.lastMessage = lastMessage;
        this.idToDir = idToDir;
        this.pathToId = pathToId;
        this.dirtyDirIds = dirtyDirIds;
        this.trackedDirIds = trackedDirIds;
    }

    public boolean ready() { return ready; }
    public long lastSuccessAtMs() { return lastSuccessAtMs; }
    public long lastAttemptAtMs() { return lastAttemptAtMs; }
    public int consecutiveFailures() { return consecutiveFailures; }
    public int fileCount() { return fileCount; }
    public String lastMessage() { return lastMessage; }
    public Map<String, DirNode> idToDir() { return idToDir; }
    public Map<String, String> pathToId() { return pathToId; }
    public Set<String> dirtyDirIds() { return dirtyDirIds; }
    public Set<String> trackedDirIds() { return trackedDirIds; }

    public static Snapshot empty() {
        return new Snapshot(false, 0L, 0L, 0, 0, "empty",
                Collections.emptyMap(), Collections.emptyMap(),
                CacheUtils.newDirtySet(), CacheUtils.newTrackedSet());
    }

    public Snapshot failed(String msg) {
        return new Snapshot(
                this.ready,
                this.lastSuccessAtMs,
                System.currentTimeMillis(),
                this.consecutiveFailures + 1,
                this.fileCount,
                msg,
                this.idToDir,
                this.pathToId,
                this.dirtyDirIds,
                this.trackedDirIds
        );
    }

    public Snapshot copyWithMessage(String msg) {
        return new Snapshot(
                this.ready,
                this.lastSuccessAtMs,
                System.currentTimeMillis(),
                this.consecutiveFailures,
                this.fileCount,
                msg,
                this.idToDir,
                this.pathToId,
                this.dirtyDirIds,
                this.trackedDirIds
        );
    }
}
