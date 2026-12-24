package com.synccloud.filesync.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 单章按需拉取的互斥锁：同一章并发点开时只让一个请求真正打 worker。
 * <p>
 * Redis 可用时用 {@code SET key token NX PX ttl} 做分布式锁；Redis 未启用
 * （crawler.redis.enabled=false，见 CrawlerQueueService）时退化为进程内锁，
 * 单实例部署足够，多副本部署需要启用 Redis。
 */
@Slf4j
@Service
public class UaaChapterFetchLock {
    private static final String KEY_PREFIX = "uaa:read:chapter:";

    private final ObjectProvider<StringRedisTemplate> redisTemplateProvider;
    private final Map<Long, ReentrantLock> localLocks = new ConcurrentHashMap<>();
    private final Map<Long, String> localTokens = new ConcurrentHashMap<>();

    @Value("${crawler.redis.enabled:false}")
    private boolean redisEnabled;

    @Value("${crawler.read-api.lock-ttl-seconds:110}")
    private long lockTtlSeconds;

    @Value("${crawler.read-api.lock-wait-seconds:5}")
    private long lockWaitSeconds;

    public UaaChapterFetchLock(ObjectProvider<StringRedisTemplate> redisTemplateProvider) {
        this.redisTemplateProvider = redisTemplateProvider;
    }

    /** 抢锁成功返回 token，失败返回 null。 */
    public String tryLock(Long chapterId) {
        if (chapterId == null) {
            return null;
        }
        String token = UUID.randomUUID().toString();
        StringRedisTemplate redis = redis();
        if (redis != null) {
            try {
                Boolean ok = redis.opsForValue()
                        .setIfAbsent(KEY_PREFIX + chapterId, token, Duration.ofSeconds(Math.max(5, lockTtlSeconds)));
                return Boolean.TRUE.equals(ok) ? token : null;
            } catch (Exception e) {
                log.warn("UAA 章节锁 Redis 写入失败，退化为本地锁 chapterId={} err={}", chapterId, e.getMessage());
            }
        }
        ReentrantLock lock = localLocks.computeIfAbsent(chapterId, id -> new ReentrantLock());
        if (!lock.tryLock()) {
            return null;
        }
        localTokens.put(chapterId, token);
        return token;
    }

    public void unlock(Long chapterId, String token) {
        if (chapterId == null || token == null) {
            return;
        }
        StringRedisTemplate redis = redis();
        if (redis != null) {
            try {
                String current = redis.opsForValue().get(KEY_PREFIX + chapterId);
                if (token.equals(current)) {
                    redis.delete(KEY_PREFIX + chapterId);
                }
                return;
            } catch (Exception e) {
                log.warn("UAA 章节锁 Redis 释放失败 chapterId={} err={}", chapterId, e.getMessage());
            }
        }
        String currentToken = localTokens.remove(chapterId);
        if (token.equals(currentToken)) {
            ReentrantLock lock = localLocks.get(chapterId);
            if (lock != null && lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }

    /** 未抢到锁时最多等多久（毫秒），由 crawler.read-api.lock-wait-seconds 控制。 */
    public long waitMillis() {
        return TimeUnit.SECONDS.toMillis(Math.max(1, lockWaitSeconds));
    }

    private StringRedisTemplate redis() {
        if (!redisEnabled) {
            return null;
        }
        return redisTemplateProvider.getIfAvailable();
    }
}
