package com.synccloud.filesync.service;

import com.synccloud.filesync.model.ratelimit.RetryCallback;
import com.synccloud.filesync.service.ratelimit.RateLimitNotificationService;
import com.synccloud.filesync.service.ratelimit.RateLimitPendingQueue;
import com.synccloud.filesync.service.ratelimit.RateLimitStateService;
import com.synccloud.filesync.storage.StorageProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * API限流处理服务（门面）
 * 已拆分为 ratelimit 子包中的专项服务，此类保留以兼容现有调用方。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RateLimitService {

    private final RateLimitStateService stateService;
    private final RateLimitPendingQueue pendingQueue;
    private final RateLimitNotificationService notificationService;

    public boolean isRateLimitError(int statusCode, String responseBody) {
        return stateService.isRateLimitError(statusCode, responseBody);
    }

    public void triggerRateLimit() {
        stateService.triggerRateLimit();
    }

    public void triggerRateLimit(StorageProvider provider, Long cloudAccountId, String reason) {
        stateService.triggerRateLimit(provider, cloudAccountId, reason);
    }

    public void triggerRateLimit(StorageProvider provider, String accountId, Long cloudAccountId, String reason) {
        stateService.triggerRateLimit(provider, accountId, cloudAccountId, reason);
    }

    public void triggerRateLimit(StorageProvider provider, String accountId, Long cloudAccountId, String reason, String impactDescription) {
        stateService.triggerRateLimit(provider, accountId, cloudAccountId, reason, impactDescription);
    }

    public void clearRateLimit() {
        stateService.clearRateLimit();
    }

    public void clearRateLimit(StorageProvider provider, Long cloudAccountId) {
        stateService.clearRateLimit(provider, cloudAccountId);
    }

    public void clearRateLimit(StorageProvider provider, String accountId, Long cloudAccountId) {
        stateService.clearRateLimit(provider, accountId, cloudAccountId);
    }

    public boolean isRateLimited() {
        return stateService.isRateLimited();
    }

    public boolean isRateLimited(StorageProvider provider, Long cloudAccountId) {
        return stateService.isRateLimited(provider, cloudAccountId);
    }

    public boolean isRateLimited(StorageProvider provider, String accountId, Long cloudAccountId) {
        return stateService.isRateLimited(provider, accountId, cloudAccountId);
    }

    public long getRemainingWaitSeconds() {
        return stateService.getRemainingWaitSeconds();
    }

    public long getRemainingWaitSeconds(StorageProvider provider, Long cloudAccountId) {
        return stateService.getRemainingWaitSeconds(provider, cloudAccountId);
    }

    public long getRemainingWaitSeconds(StorageProvider provider, String accountId, Long cloudAccountId) {
        return stateService.getRemainingWaitSeconds(provider, accountId, cloudAccountId);
    }

    public <T> void addPendingRequest(String requestId, String description, RetryCallback<T> callback,
                                       CompletableFuture<T> future) {
        pendingQueue.addPendingRequest(requestId, description, callback, future);
    }

    public <T> void addPendingRequest(StorageProvider provider, Long cloudAccountId, String requestId, String description,
                                      RetryCallback<T> callback, CompletableFuture<T> future) {
        pendingQueue.addPendingRequest(provider, cloudAccountId, requestId, description, callback, future);
    }

    public <T> void addPendingRequest(StorageProvider provider, String accountId, Long cloudAccountId, String requestId, String description,
                                      RetryCallback<T> callback, CompletableFuture<T> future) {
        pendingQueue.addPendingRequest(provider, accountId, cloudAccountId, requestId, description, callback, future);
    }

    public int getPendingRequestCount() {
        return pendingQueue.getPendingRequestCount();
    }

    public int getPendingRequestCount(StorageProvider provider, Long cloudAccountId) {
        return pendingQueue.getPendingRequestCount(provider, cloudAccountId);
    }

    public int getPendingRequestCount(StorageProvider provider, String accountId, Long cloudAccountId) {
        return pendingQueue.getPendingRequestCount(provider, accountId, cloudAccountId);
    }

    public Map<String, Object> getStatus() {
        return stateService.getStatus();
    }

    public Map<String, Object> getStatus(StorageProvider provider, Long cloudAccountId) {
        return stateService.getStatus(provider, cloudAccountId);
    }

    public Map<String, Object> getStatus(StorageProvider provider, String accountId, Long cloudAccountId) {
        return stateService.getStatus(provider, accountId, cloudAccountId);
    }

    public int clearPendingRequests() {
        return pendingQueue.clearPendingRequests();
    }

    public int clearPendingRequests(StorageProvider provider, Long cloudAccountId) {
        return pendingQueue.clearPendingRequests(provider, cloudAccountId);
    }

    public int clearPendingRequests(StorageProvider provider, String accountId, Long cloudAccountId) {
        return pendingQueue.clearPendingRequests(provider, accountId, cloudAccountId);
    }

    public void confirmCleared(StorageProvider provider, String accountId, Long cloudAccountId) {
        stateService.confirmCleared(provider, accountId, cloudAccountId);
    }
}
