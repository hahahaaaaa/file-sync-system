package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.synccloud.filesync.client.Cloud115ApiClient;
import com.synccloud.filesync.config.VideoStrmProperties;
import com.synccloud.filesync.dto.VideoUrl;
import com.synccloud.filesync.entity.VideoStrmMapping;
import com.synccloud.filesync.repository.VideoStrmMappingRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.concurrent.atomic.AtomicInteger;

@Slf4j
@Service
@ConditionalOnProperty(prefix = "video-strm.redirect", name = "enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
public class CloudUrlService {

    private final VideoStrmProperties properties;
    private final Cloud115ApiClient cloud115ApiClient;
    private final VideoStrmMappingRepository mappingRepository;

    private final Object rateLock = new Object();
    private volatile long nextAllowedRequestAtMs = 0;
    private final AtomicInteger consecutiveFailures = new AtomicInteger(0);
    private volatile long circuitBreakerOpenTime = 0;

    public VideoUrl getVideoUrl(String mappingId) {
        if (isCircuitBreakerOpen()) {
            log.warn("Circuit breaker is open, failing fast for mappingId: {}", mappingId);
            throw new RuntimeException("Cloud API circuit breaker is open");
        }

        rateLimit();

        try {
            var mappingOpt = mappingRepository.findById(Long.parseLong(mappingId));
            if (mappingOpt.isEmpty()) {
                log.error("Mapping not found for mappingId: {}", mappingId);
                throw new RuntimeException("Mapping not found: " + mappingId);
            }

            VideoStrmMapping mapping = mappingOpt.get();
            String pickCode = mapping.getPickCode();

            if (pickCode == null || pickCode.isBlank()) {
                log.error("Pick code is null for mappingId: {}", mappingId);
                throw new RuntimeException("Pick code not available for mapping: " + mappingId);
            }

            String url = fetchUrlWithRetry(pickCode);
            VideoUrl videoUrl = VideoUrl.builder()
                    .url(url)
                    .pickCode(pickCode)
                    .expireTime(System.currentTimeMillis() + (long) properties.getCache().getTtlMinutes() * 60 * 1000)
                    .accountType("CLOUD115")
                    .build();
            resetCircuitBreaker();
            return videoUrl;
        } catch (Exception e) {
            recordFailure();
            throw new RuntimeException(e.getMessage(), e);
        }
    }

    private void rateLimit() {
        int qps = properties.getCloud().getRateLimitQps();
        long spacingMs = 1000L / Math.max(qps, 1);
        long waitMs;
        synchronized (rateLock) {
            long now = System.currentTimeMillis();
            waitMs = Math.max(0, nextAllowedRequestAtMs - now);
            nextAllowedRequestAtMs = Math.max(nextAllowedRequestAtMs, now) + spacingMs;
        }
        if (waitMs > 0) {
            try {
                Thread.sleep(waitMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new RuntimeException("rate limited interrupted");
            }
        }
    }

    private String fetchUrlWithRetry(String pickCode) throws Exception {
        int maxRetries = properties.getCloud().getRetryMax();

        for (int attempt = 0; attempt <= maxRetries; attempt++) {
            try {
                String url = extractPlayUrl(cloud115ApiClient.getVideoPlay(pickCode));
                if (url != null && !url.isBlank()) {
                    return url;
                }
            } catch (Exception e) {
                log.warn("Attempt {}/{} failed for pickCode: {}", attempt + 1, maxRetries + 1, pickCode, e);
                if (attempt < maxRetries) {
                    try {
                        long delay = (long) (200 * Math.pow(2, attempt));
                        Thread.sleep(delay);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw new RuntimeException("Interrupted during retry", ie);
                    }
                }
            }
        }

        throw new RuntimeException("Failed to fetch video URL after " + (maxRetries + 1) + " attempts");
    }

    private String extractPlayUrl(JsonNode res) {
        JsonNode data = res.path("data");
        JsonNode videoUrlNode = data.path("video_url");
        if (videoUrlNode.isArray() && videoUrlNode.size() > 0) {
            JsonNode first = videoUrlNode.get(0);
            if (first.isTextual()) return first.asText();
            if (first.has("url") && first.get("url").isTextual()) return first.get("url").asText();
            if (first.has("play_url") && first.get("play_url").isTextual()) return first.get("play_url").asText();
            if (first.has("m3u8") && first.get("m3u8").isTextual()) return first.get("m3u8").asText();
        }
        if (data.has("url") && data.get("url").isTextual()) return data.get("url").asText();
        if (data.has("play_url") && data.get("play_url").isTextual()) return data.get("play_url").asText();
        throw new RuntimeException("未获取到播放地址");
    }

    private boolean isCircuitBreakerOpen() {
        if (circuitBreakerOpenTime == 0) {
            return false;
        }
        long openDuration = (long) properties.getCloud().getCircuitBreaker().getOpenSeconds() * 1000;
        if (System.currentTimeMillis() - circuitBreakerOpenTime > openDuration) {
            log.info("Circuit breaker reset, closing circuit");
            circuitBreakerOpenTime = 0;
            consecutiveFailures.set(0);
            return false;
        }
        return true;
    }

    private void recordFailure() {
        int failures = consecutiveFailures.incrementAndGet();
        int threshold = properties.getCloud().getCircuitBreaker().getFailureThreshold();
        if (failures >= threshold) {
            log.warn("Circuit breaker opened after {} consecutive failures", failures);
            circuitBreakerOpenTime = System.currentTimeMillis();
        }
    }

    private void resetCircuitBreaker() {
        consecutiveFailures.set(0);
    }
}
