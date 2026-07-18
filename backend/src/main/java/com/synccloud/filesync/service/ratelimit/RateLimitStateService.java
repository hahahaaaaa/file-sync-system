package com.synccloud.filesync.service.ratelimit;

import com.synccloud.filesync.entity.OAuthToken;
import com.synccloud.filesync.entity.RateLimitPolicy;
import com.synccloud.filesync.entity.RateLimitStrategy;
import com.synccloud.filesync.model.ratelimit.RateLimitClearedEvent;
import com.synccloud.filesync.model.ratelimit.RateLimitContext;
import com.synccloud.filesync.model.ratelimit.RateLimitKey;
import com.synccloud.filesync.repository.OAuthTokenRepository;
import com.synccloud.filesync.service.CloudAccountService;
import com.synccloud.filesync.service.EmailAlertNotificationService;
import com.synccloud.filesync.service.RateLimitPolicyService;
import com.synccloud.filesync.storage.StorageProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;

/**
 * 限流状态服务：限流状态管理、触发、清除、查询
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RateLimitStateService {

    private final RateLimitPolicyService policyService;
    private final CloudAccountService cloudAccountService;
    private final EmailAlertNotificationService emailAlertNotificationService;
    private final OAuthTokenRepository oAuthTokenRepository;
    private final RateLimitNotificationService notificationService;
    private final ApplicationEventPublisher eventPublisher;

    private final ConcurrentHashMap<RateLimitKey, RateLimitContext> contexts = new ConcurrentHashMap<>();
    private ScheduledExecutorService scheduler;

    @PostConstruct
    public void init() {
        scheduler = Executors.newScheduledThreadPool(1);
        scheduler.scheduleWithFixedDelay(this::checkRateLimitStatuses, 10, 10, TimeUnit.SECONDS);
        log.info("API限流状态服务已启动");
    }

    @PreDestroy
    public void shutdown() {
        if (scheduler != null) {
            scheduler.shutdown();
        }
        log.info("API限流状态服务已关闭");
    }

    public boolean isRateLimitError(int statusCode, String responseBody) {
        if (statusCode == 405) {
            return true;
        }
        if (responseBody != null) {
            String lowerBody = responseBody.toLowerCase();
            if (lowerBody.contains("rate limit") ||
                lowerBody.contains("too many request") ||
                lowerBody.contains("频繁") ||
                lowerBody.contains("限制")) {
                return true;
            }
        }
        return false;
    }

    public void triggerRateLimit() {
        triggerRateLimit(StorageProvider.CLOUD115, null, null, "API请求触发风控");
    }

    public void triggerRateLimit(StorageProvider provider, Long cloudAccountId, String reason) {
        triggerRateLimit(provider, null, cloudAccountId, reason);
    }

    public void triggerRateLimit(StorageProvider provider, String accountId, Long cloudAccountId, String reason) {
        triggerRateLimit(provider, accountId, cloudAccountId, reason, null);
    }

    public void triggerRateLimit(StorageProvider provider, String accountId, Long cloudAccountId, String reason, String impactDescription) {
        RateLimitKey key = normalizeKey(provider, accountId, cloudAccountId);
        RateLimitPolicy policy = policyService.getEffectivePolicy(key.provider(), key.accountId(), key.cloudAccountId());
        if (policy.getEnabled() != null && !policy.getEnabled()) {
            return;
        }
        if (policy.getStrategy() == RateLimitStrategy.NONE) {
            return;
        }
        RateLimitContext ctx = contexts.computeIfAbsent(key, k -> new RateLimitContext(policy.getWaitSeconds()));
        if (impactDescription != null && !impactDescription.isBlank()) {
            ctx.recordImpact(impactDescription);
        }
        boolean newlyLimited = ctx.isRateLimited().compareAndSet(false, true);
        ctx.setPendingClearNotify(false);
        ctx.consecutiveFailures().incrementAndGet();
        ctx.setWaitSeconds(policy.getWaitSeconds() != null && policy.getWaitSeconds() > 0 ? policy.getWaitSeconds() : 1800);
        if (newlyLimited) {
            ctx.setRateLimitStartTime(LocalDateTime.now());
            log.warn("检测到API风控: provider={}, accountId={}, cloudAccountId={}, waitSeconds={}",
                    key.provider(), key.accountId(), key.cloudAccountId(), ctx.waitSeconds());
            notificationService.broadcastRateLimitStatus(key, ctx, true, "API请求触发风控，等待中...");
            if (Boolean.TRUE.equals(policy.getEmailNotify())) {
                emailAlertNotificationService.notifyRateLimitTriggered(
                        key.provider() != null ? key.provider().name() : "",
                        resolveAccountName(key.provider(), key.accountId(), key.cloudAccountId()),
                        ctx.getRemainingWaitSeconds(),
                        reason,
                        ctx.getRecentImpactsSnapshot(10),
                        ctx.pendingRequests().size()
                );
            }
        }
    }

    public void clearRateLimit() {
        clearRateLimit(StorageProvider.CLOUD115, null, null);
    }

    public void clearRateLimit(StorageProvider provider, Long cloudAccountId) {
        clearRateLimit(provider, null, cloudAccountId);
    }

    public void clearRateLimit(StorageProvider provider, String accountId, Long cloudAccountId) {
        RateLimitKey key = normalizeKey(provider, accountId, cloudAccountId);
        RateLimitContext ctx = contexts.get(key);
        if (ctx == null) return;
        if (ctx.isRateLimited().compareAndSet(true, false)) {
            log.info("风控解除: provider={}, accountId={}, cloudAccountId={}", key.provider(), key.accountId(), key.cloudAccountId());
            ctx.setPendingClearNotify(false);
            ctx.setRateLimitStartTime(null);
            ctx.consecutiveFailures().set(0);
            notificationService.broadcastRateLimitStatus(key, ctx, false, "风控已解除");
            RateLimitPolicy policy = policyService.getEffectivePolicy(key.provider(), key.accountId(), key.cloudAccountId());
            if (Boolean.TRUE.equals(policy.getEmailNotify())) {
                emailAlertNotificationService.notifyRateLimitCleared(
                        key.provider() != null ? key.provider().name() : "",
                        resolveAccountName(key.provider(), key.accountId(), key.cloudAccountId()),
                        ctx.getRecentImpactsSnapshot(10),
                        ctx.pendingRequests().size()
                );
            }
            eventPublisher.publishEvent(new RateLimitClearedEvent(this, key));
        }
    }

    public boolean isRateLimited() {
        return isRateLimited(StorageProvider.CLOUD115, null, null);
    }

    public boolean isRateLimited(StorageProvider provider, Long cloudAccountId) {
        return isRateLimited(provider, null, cloudAccountId);
    }

    public boolean isRateLimited(StorageProvider provider, String accountId, Long cloudAccountId) {
        RateLimitKey key = normalizeKey(provider, accountId, cloudAccountId);
        RateLimitContext ctx = contexts.get(key);
        return ctx != null && ctx.isRateLimited().get();
    }

    public long getRemainingWaitSeconds() {
        return getRemainingWaitSeconds(StorageProvider.CLOUD115, null, null);
    }

    public long getRemainingWaitSeconds(StorageProvider provider, Long cloudAccountId) {
        return getRemainingWaitSeconds(provider, null, cloudAccountId);
    }

    public long getRemainingWaitSeconds(StorageProvider provider, String accountId, Long cloudAccountId) {
        RateLimitKey key = normalizeKey(provider, accountId, cloudAccountId);
        RateLimitContext ctx = contexts.get(key);
        if (ctx == null) return 0;
        return ctx.getRemainingWaitSeconds();
    }

    private void checkRateLimitStatuses() {
        for (Map.Entry<RateLimitKey, RateLimitContext> entry : contexts.entrySet()) {
            RateLimitKey key = entry.getKey();
            RateLimitContext ctx = entry.getValue();
            if (ctx == null || !ctx.isRateLimited().get() || ctx.rateLimitStartTime() == null) {
                continue;
            }
            long remaining = ctx.getRemainingWaitSeconds();
            if (remaining <= 0) {
                log.info("风控等待时间已到，尝试恢复请求: provider={}, accountId={}, cloudAccountId={}", key.provider(), key.accountId(), key.cloudAccountId());
                if (key.provider() == StorageProvider.CLOUD115) {
                    releaseAfterWait(key);
                } else {
                    clearRateLimit(key.provider(), key.accountId(), key.cloudAccountId());
                }
            } else {
                notificationService.broadcastRateLimitStatus(key, ctx, true, String.format("风控中，剩余等待 %d 秒", remaining));
            }
        }
    }

    public void confirmCleared(StorageProvider provider, String accountId, Long cloudAccountId) {
        RateLimitKey key = normalizeKey(provider, accountId, cloudAccountId);
        RateLimitContext ctx = contexts.get(key);
        if (ctx == null) return;
        if (ctx.pendingClearNotify()) {
            ctx.setPendingClearNotify(false);
            RateLimitPolicy policy = policyService.getEffectivePolicy(key.provider(), key.accountId(), key.cloudAccountId());
            if (Boolean.TRUE.equals(policy.getEmailNotify())) {
                emailAlertNotificationService.notifyRateLimitCleared(
                        key.provider() != null ? key.provider().name() : "",
                        resolveAccountName(key.provider(), key.accountId(), key.cloudAccountId()),
                        ctx.getRecentImpactsSnapshot(10),
                        ctx.pendingRequests().size()
                );
            }
        }
    }

    private void releaseAfterWait(RateLimitKey key) {
        RateLimitContext ctx = contexts.get(key);
        if (ctx == null) return;
        if (!ctx.isRateLimited().compareAndSet(true, false)) {
            return;
        }
        ctx.setPendingClearNotify(true);
        ctx.setRateLimitStartTime(null);
        notificationService.broadcastRateLimitStatus(key, ctx, false, "等待结束，尝试恢复请求");
        eventPublisher.publishEvent(new RateLimitClearedEvent(this, key));
    }

    RateLimitContext getContext(RateLimitKey key) {
        return contexts.get(key);
    }

    RateLimitContext getOrCreateContext(RateLimitKey key, int waitSeconds) {
        return contexts.computeIfAbsent(key, k -> new RateLimitContext(waitSeconds));
    }

    RateLimitKey normalizeKey(StorageProvider provider, String accountId, Long cloudAccountId) {
        StorageProvider p = provider != null ? provider : StorageProvider.CLOUD115;
        if (p == StorageProvider.CLOUD115 || p == StorageProvider.BAIDU_PAN) {
            String acc = accountId;
            if (acc == null || acc.isBlank()) {
                acc = resolveActiveAccountId(p);
            }
            return new RateLimitKey(p, acc, null);
        }
        return new RateLimitKey(p, null, cloudAccountId);
    }

    private String resolveActiveAccountId(StorageProvider provider) {
        try {
            StorageProvider p = provider != null ? provider : StorageProvider.CLOUD115;
            Optional<OAuthToken> tokenOpt = p == StorageProvider.CLOUD115
                    ? oAuthTokenRepository.findFirstByActiveTrueOrderByUpdatedAtDesc()
                    : oAuthTokenRepository.findFirstByProviderAndActiveTrueOrderByUpdatedAtDesc(p);
            return tokenOpt.map(OAuthToken::getAccountId).orElse(null);
        } catch (Exception e) {
            return null;
        }
    }

    String resolveAccountName(StorageProvider provider, String accountId, Long cloudAccountId) {
        if (provider == StorageProvider.CLOUD115 || provider == StorageProvider.BAIDU_PAN) {
            if (accountId == null || accountId.isBlank()) {
                return provider == StorageProvider.BAIDU_PAN ? "百度网盘" : "115网盘";
            }
            try {
                Optional<OAuthToken> tokenOpt = oAuthTokenRepository.findByAccountId(accountId);
                if (tokenOpt.isPresent()) {
                    String name = tokenOpt.get().getAccountName();
                    return name != null && !name.isBlank() ? name : accountId;
                }
            } catch (Exception ignored) {
            }
            return accountId;
        }
        if (cloudAccountId == null) {
            return null;
        }
        try {
            var acc = cloudAccountService.getRequired(cloudAccountId);
            return acc != null ? acc.getName() : null;
        } catch (Exception e) {
            return null;
        }
    }

    public Map<String, Object> getStatus() {
        return getStatus(StorageProvider.CLOUD115, null);
    }

    public Map<String, Object> getStatus(StorageProvider provider, Long cloudAccountId) {
        return getStatus(provider, null, cloudAccountId);
    }

    public Map<String, Object> getStatus(StorageProvider provider, String accountId, Long cloudAccountId) {
        RateLimitKey key = normalizeKey(provider, accountId, cloudAccountId);
        RateLimitContext ctx = contexts.get(key);
        Map<String, Object> status = new HashMap<>();
        status.put("provider", key.provider() != null ? key.provider().name() : null);
        status.put("accountId", key.accountId());
        status.put("cloudAccountId", key.cloudAccountId());
        status.put("rateLimited", ctx != null && ctx.isRateLimited().get());
        status.put("pendingCount", ctx != null ? ctx.pendingRequests().size() : 0);
        status.put("remainingSeconds", ctx != null ? ctx.getRemainingWaitSeconds() : 0);
        status.put("consecutiveFailures", ctx != null ? ctx.consecutiveFailures().get() : 0);
        status.put("rateLimitStartTime", ctx != null ? ctx.rateLimitStartTime() : null);
        return status;
    }
}
