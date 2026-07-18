package com.synccloud.filesync.service.ratelimit;

import com.synccloud.filesync.entity.RateLimitPolicy;
import com.synccloud.filesync.entity.RateLimitStrategy;
import com.synccloud.filesync.model.ratelimit.PendingRequest;
import com.synccloud.filesync.model.ratelimit.RateLimitClearedEvent;
import com.synccloud.filesync.model.ratelimit.RateLimitContext;
import com.synccloud.filesync.model.ratelimit.RateLimitKey;
import com.synccloud.filesync.model.ratelimit.RetryCallback;
import com.synccloud.filesync.service.RateLimitPolicyService;
import com.synccloud.filesync.storage.StorageProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * 限流挂起请求队列管理：负责挂起请求的入队、重试与过期处理
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RateLimitPendingQueue {

    private static final int MAX_PENDING_REQUESTS = 1000;
    private static final long MIN_PENDING_REQUEST_EXPIRE_MILLIS = TimeUnit.MINUTES.toMillis(30);
    private static final long MAX_PENDING_REQUEST_KEEP_MILLIS = TimeUnit.HOURS.toMillis(24);
    private static final long PENDING_REQUEST_EXPIRE_GRACE_SECONDS = 60;

    private final RateLimitPolicyService policyService;
    private final RateLimitStateService stateService;
    private final RateLimitNotificationService notificationService;

    public <T> void addPendingRequest(String requestId, String description, RetryCallback<T> callback,
                                       CompletableFuture<T> future) {
        addPendingRequest(StorageProvider.CLOUD115, null, null, requestId, description, callback, future);
    }

    public <T> void addPendingRequest(StorageProvider provider, Long cloudAccountId, String requestId, String description,
                                      RetryCallback<T> callback, CompletableFuture<T> future) {
        addPendingRequest(provider, null, cloudAccountId, requestId, description, callback, future);
    }

    public <T> void addPendingRequest(StorageProvider provider, String accountId, Long cloudAccountId, String requestId, String description,
                                      RetryCallback<T> callback, CompletableFuture<T> future) {
        RateLimitKey key = stateService.normalizeKey(provider, accountId, cloudAccountId);
        RateLimitPolicy policy = policyService.getEffectivePolicy(key.provider(), key.accountId(), key.cloudAccountId());
        if (policy.getEnabled() != null && !policy.getEnabled()) {
            future.completeExceptionally(new RuntimeException("风控策略未启用"));
            return;
        }
        if (policy.getStrategy() != RateLimitStrategy.QUEUE) {
            future.completeExceptionally(new RuntimeException("风控策略不允许入队"));
            return;
        }
        RateLimitContext ctx = stateService.getOrCreateContext(key, policy.getWaitSeconds());
        if (ctx.pendingRequests().size() >= MAX_PENDING_REQUESTS) {
            log.warn("待处理请求队列已满，丢弃请求: {}", description);
            future.completeExceptionally(new RuntimeException("请求队列已满"));
            return;
        }

        PendingRequest request = new PendingRequest(requestId, description, callback, future, System.currentTimeMillis());
        ctx.pendingRequests().offer(request);
        ctx.recordImpact(description);

        log.info("请求已加入待处理队列: provider={}, accountId={}, cloudAccountId={}, desc={} (队列大小: {})",
                key.provider(), key.accountId(), key.cloudAccountId(), description, ctx.pendingRequests().size());

        notificationService.broadcastQueueStatus(key, ctx);
    }

    public int getPendingRequestCount() {
        return getPendingRequestCount(StorageProvider.CLOUD115, null, null);
    }

    public int getPendingRequestCount(StorageProvider provider, Long cloudAccountId) {
        return getPendingRequestCount(provider, null, cloudAccountId);
    }

    public int getPendingRequestCount(StorageProvider provider, String accountId, Long cloudAccountId) {
        RateLimitKey key = stateService.normalizeKey(provider, accountId, cloudAccountId);
        RateLimitContext ctx = stateService.getContext(key);
        return ctx != null ? ctx.pendingRequests().size() : 0;
    }

    @EventListener
    public void onRateLimitCleared(RateLimitClearedEvent event) {
        RateLimitKey key = event.getKey();
        RateLimitContext ctx = stateService.getContext(key);
        if (ctx != null) {
            processPendingRequests(key, ctx);
        }
    }

    @SuppressWarnings("unchecked")
    public void processPendingRequests(RateLimitKey key, RateLimitContext ctx) {
        log.info("开始处理待处理请求: provider={}, cloudAccountId={}, 队列大小={}", key.provider(), key.cloudAccountId(), ctx.pendingRequests().size());

        int successCount = 0;
        int failCount = 0;

        while (!ctx.pendingRequests().isEmpty()) {
            PendingRequest request = ctx.pendingRequests().poll();
            if (request == null) {
                break;
            }

            long nowMillis = System.currentTimeMillis();
            long ageMillis = nowMillis - request.timestamp();
            if (ageMillis > MAX_PENDING_REQUEST_KEEP_MILLIS) {
                log.warn("请求已过期太久，跳过: {} (ageMillis={})", request.description(), ageMillis);
                request.future().completeExceptionally(new RuntimeException("请求已过期"));
                continue;
            }
            long expireMillis = computePendingRequestExpireMillis(ctx);
            if (ageMillis > expireMillis) {
                request.setTimestamp(nowMillis);
                request.incrementRebuildCount();
                log.info("请求已过期，已自动重建: {} (rebuildCount={}, ageMillis={}, expireMillis={})",
                        request.description(), request.rebuildCount(), ageMillis, expireMillis);
            }

            try {
                Thread.sleep(500);
                Object result = request.callback().execute();
                request.future().complete(result);
                successCount++;
                log.info("待处理请求执行成功: {}", request.description());
            } catch (Exception e) {
                log.error("待处理请求执行失败: {}", request.description(), e);
                String msg = e.getMessage();
                if (msg != null && (msg.contains("405") || msg.contains("429") || stateService.isRateLimitError(0, msg))) {
                    log.warn("重试时再次触发风控，重新进入等待状态");
                    stateService.triggerRateLimit(key.provider(), key.accountId(), key.cloudAccountId(), "重试时再次触发风控");
                    ctx.pendingRequests().offer(request);
                    break;
                }
                request.future().completeExceptionally(e);
                failCount++;
            }

            notificationService.broadcastQueueStatus(key, ctx);
        }

        log.info("待处理请求处理完成: 成功 {}, 失败 {}", successCount, failCount);
    }

    private long computePendingRequestExpireMillis(RateLimitContext ctx) {
        long dynamicWaitSeconds = Math.min((long) ctx.waitSeconds() + (ctx.consecutiveFailures().get() * 30L), 1800L);
        long candidateMillis = TimeUnit.SECONDS.toMillis(dynamicWaitSeconds + PENDING_REQUEST_EXPIRE_GRACE_SECONDS);
        return Math.max(MIN_PENDING_REQUEST_EXPIRE_MILLIS, candidateMillis);
    }

    public int clearPendingRequests() {
        return clearPendingRequests(StorageProvider.CLOUD115, null, null);
    }

    public int clearPendingRequests(StorageProvider provider, Long cloudAccountId) {
        return clearPendingRequests(provider, null, cloudAccountId);
    }

    public int clearPendingRequests(StorageProvider provider, String accountId, Long cloudAccountId) {
        RateLimitKey key = stateService.normalizeKey(provider, accountId, cloudAccountId);
        RateLimitContext ctx = stateService.getContext(key);
        if (ctx == null) return 0;
        int count = ctx.pendingRequests().size();
        while (!ctx.pendingRequests().isEmpty()) {
            PendingRequest request = ctx.pendingRequests().poll();
            if (request != null) {
                request.future().completeExceptionally(new RuntimeException("请求已被手动取消"));
            }
        }
        log.info("已清除 {} 个待处理请求: provider={}, accountId={}, cloudAccountId={}", count, key.provider(), key.accountId(), key.cloudAccountId());
        notificationService.broadcastQueueStatus(key, ctx);
        return count;
    }
}
