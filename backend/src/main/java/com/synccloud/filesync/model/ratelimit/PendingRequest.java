package com.synccloud.filesync.model.ratelimit;

import java.util.concurrent.CompletableFuture;

/**
 * 待处理请求
 */
@SuppressWarnings("rawtypes")
public class PendingRequest {
    private final String requestId;
    private final String description;
    private final RetryCallback callback;
    private final CompletableFuture future;
    private volatile long timestamp;
    private int rebuildCount;

    public PendingRequest(String requestId, String description, RetryCallback callback,
                          CompletableFuture future, long timestamp) {
        this.requestId = requestId;
        this.description = description;
        this.callback = callback;
        this.future = future;
        this.timestamp = timestamp;
        this.rebuildCount = 0;
    }

    public String requestId() { return requestId; }
    public String description() { return description; }
    public RetryCallback callback() { return callback; }
    public CompletableFuture future() { return future; }
    public long timestamp() { return timestamp; }
    public void setTimestamp(long timestamp) { this.timestamp = timestamp; }
    public int rebuildCount() { return rebuildCount; }
    public void incrementRebuildCount() { this.rebuildCount++; }
}
