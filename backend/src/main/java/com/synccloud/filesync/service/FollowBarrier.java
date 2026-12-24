package com.synccloud.filesync.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 追更串行屏障（D20）：追更批次执行期间，普通采集任务排在后面。
 *
 * <p>真实串行由 worker 侧保证（先 drain {@code crawler:tasks:follow}，再消费 {@code crawler:tasks}）；
 * 后端屏障记录批次状态与截止时间，到点强制放行，避免追更把普通采集饿死（R-6）。
 */
@Slf4j
@Service
public class FollowBarrier {

    private static final String KEY = "crawler:follow:barrier";
    public static final String STATE_OPEN = "OPEN";
    public static final String STATE_DRAINING = "DRAINING";

    private final ObjectProvider<StringRedisTemplate> redisTemplateProvider;

    public FollowBarrier(ObjectProvider<StringRedisTemplate> redisTemplateProvider) {
        this.redisTemplateProvider = redisTemplateProvider;
    }

    /** 开始一轮追更批次：state=DRAINING + 待处理数 + 截止时间。 */
    public void begin(String batchId, int pending, int maxDurationMinutes) {
        Instant deadline = Instant.now().plus(Duration.ofMinutes(Math.max(1, maxDurationMinutes)));
        StringRedisTemplate redis = redis();
        if (redis == null) {
            return;
        }
        try {
            Map<String, String> values = new LinkedHashMap<>();
            values.put("batchId", batchId);
            values.put("pending", String.valueOf(Math.max(0, pending)));
            values.put("state", STATE_DRAINING);
            values.put("startedAt", Instant.now().toString());
            values.put("deadline", deadline.toString());
            redis.opsForHash().putAll(KEY, values);
            redis.expire(KEY, Duration.ofMinutes(Math.max(5, maxDurationMinutes) + 30L));
        } catch (Exception e) {
            log.warn("追更屏障写入失败 batchId={}: {}", batchId, e.getMessage());
        }
    }

    /** 批次投递完成（worker 异步执行），屏障置 OPEN，普通任务可继续消费。 */
    public void open(String batchId) {
        StringRedisTemplate redis = redis();
        if (redis == null) {
            return;
        }
        try {
            redis.opsForHash().put(KEY, "state", STATE_OPEN);
            redis.opsForHash().put(KEY, "pending", "0");
            redis.opsForHash().put(KEY, "openedAt", Instant.now().toString());
            log.info("追更屏障已放行 batchId={}", batchId);
        } catch (Exception e) {
            log.warn("追更屏障放行失败 batchId={}: {}", batchId, e.getMessage());
        }
    }

    /** 到 deadline 仍未放行则强制放行，并把未完成记 warning（防饿死）。 */
    public void forceOpenIfExpired() {
        Map<Object, Object> state = state();
        if (state.isEmpty() || STATE_OPEN.equals(String.valueOf(state.get("state")))) {
            return;
        }
        Object deadline = state.get("deadline");
        if (deadline == null) {
            return;
        }
        try {
            if (Instant.parse(String.valueOf(deadline)).isBefore(Instant.now())) {
                log.warn("追更屏障超过截止时间，强制放行 batchId={} pending={}",
                        state.get("batchId"), state.get("pending"));
                open(String.valueOf(state.get("batchId")));
            }
        } catch (Exception e) {
            log.warn("追更屏障 deadline 解析失败: {}", e.getMessage());
        }
    }

    public Map<Object, Object> state() {
        StringRedisTemplate redis = redis();
        if (redis == null) {
            return Map.of();
        }
        try {
            return redis.opsForHash().entries(KEY);
        } catch (Exception e) {
            return Map.of();
        }
    }

    private StringRedisTemplate redis() {
        return redisTemplateProvider.getIfAvailable();
    }
}
