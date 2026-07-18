package com.synccloud.filesync.service.ratelimit;

import com.synccloud.filesync.model.ratelimit.RateLimitContext;
import com.synccloud.filesync.model.ratelimit.RateLimitKey;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Map;

/**
 * 限流通知服务：负责 WebSocket 状态广播
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RateLimitNotificationService {

    private final SimpMessagingTemplate messagingTemplate;

    public void broadcastRateLimitStatus(RateLimitKey key, RateLimitContext ctx, boolean limited, String message) {
        Map<String, Object> status = new HashMap<>();
        status.put("provider", key.provider() != null ? key.provider().name() : null);
        status.put("cloudAccountId", key.cloudAccountId());
        status.put("rateLimited", limited);
        status.put("message", message);
        status.put("pendingCount", ctx.pendingRequests().size());
        status.put("remainingSeconds", ctx.getRemainingWaitSeconds());
        status.put("timestamp", System.currentTimeMillis());

        try {
            messagingTemplate.convertAndSend("/topic/rate-limit-status", status);
        } catch (Exception e) {
            log.error("广播风控状态失败", e);
        }
    }

    public void broadcastQueueStatus(RateLimitKey key, RateLimitContext ctx) {
        Map<String, Object> status = new HashMap<>();
        status.put("provider", key.provider() != null ? key.provider().name() : null);
        status.put("cloudAccountId", key.cloudAccountId());
        status.put("pendingCount", ctx.pendingRequests().size());
        status.put("rateLimited", ctx.isRateLimited().get());
        status.put("remainingSeconds", ctx.getRemainingWaitSeconds());

        try {
            messagingTemplate.convertAndSend("/topic/queue-status", status);
        } catch (Exception e) {
            log.error("广播队列状态失败", e);
        }
    }
}
