package com.synccloud.filesync.model.ratelimit;

import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 限流上下文
 */
public final class RateLimitContext {
    private final AtomicBoolean isRateLimited = new AtomicBoolean(false);
    private volatile LocalDateTime rateLimitStartTime;
    private volatile int waitSeconds;
    private final ConcurrentLinkedQueue<PendingRequest> pendingRequests = new ConcurrentLinkedQueue<>();
    private final AtomicLong consecutiveFailures = new AtomicLong(0);
    private volatile boolean pendingClearNotify = false;
    private final Deque<String> recentImpacts = new ArrayDeque<>();
    private static final int MAX_RECENT_IMPACTS = 50;

    public RateLimitContext(Integer waitSeconds) {
        this.waitSeconds = waitSeconds != null && waitSeconds > 0 ? waitSeconds : 1800;
    }

    public AtomicBoolean isRateLimited() { return isRateLimited; }
    public LocalDateTime rateLimitStartTime() { return rateLimitStartTime; }
    public void setRateLimitStartTime(LocalDateTime rateLimitStartTime) { this.rateLimitStartTime = rateLimitStartTime; }
    public int waitSeconds() { return waitSeconds; }
    public void setWaitSeconds(int waitSeconds) { this.waitSeconds = waitSeconds; }
    public ConcurrentLinkedQueue<PendingRequest> pendingRequests() { return pendingRequests; }
    public AtomicLong consecutiveFailures() { return consecutiveFailures; }
    public boolean pendingClearNotify() { return pendingClearNotify; }
    public void setPendingClearNotify(boolean pendingClearNotify) { this.pendingClearNotify = pendingClearNotify; }

    public long getRemainingWaitSeconds() {
        if (!isRateLimited.get() || rateLimitStartTime == null) {
            return 0;
        }
        long elapsedSeconds = java.time.Duration.between(rateLimitStartTime, LocalDateTime.now()).getSeconds();
        long dynamicWait = Math.min((long) waitSeconds + (consecutiveFailures.get() * 30L), 1800L);
        long remaining = dynamicWait - elapsedSeconds;
        return Math.max(0, remaining);
    }

    public void recordImpact(String description) {
        if (description == null) return;
        String d = description.trim();
        if (d.isEmpty()) return;
        synchronized (recentImpacts) {
            recentImpacts.remove(d);
            recentImpacts.addFirst(d);
            while (recentImpacts.size() > MAX_RECENT_IMPACTS) {
                recentImpacts.removeLast();
            }
        }
    }

    public List<String> getRecentImpactsSnapshot(int limit) {
        int n = Math.max(0, limit);
        synchronized (recentImpacts) {
            if (recentImpacts.isEmpty() || n == 0) return Collections.emptyList();
            List<String> out = new ArrayList<>(Math.min(n, recentImpacts.size()));
            int i = 0;
            for (String s : recentImpacts) {
                out.add(s);
                i++;
                if (i >= n) break;
            }
            return out;
        }
    }
}
