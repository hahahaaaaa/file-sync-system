package com.synccloud.filesync.reader.spi;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * G14: 两级缓存一致性锚点。
 * L1 进程内 Caffeine 存正文（LRU 200 章 / 3 本）；L2 Redis 只存 chapterUrl -> contentHash
 * 索引、书源 version 与抓取锁（TTL 7 天，正文不落 Redis）。
 * 命中规则：L1 命中直接返回；L1 未命中查 L2，索引命中且 novel_chapter.content_state=READY
 * 则从库读，否则回落引擎实时抓取；书源 version 变化时主动清索引。
 */
@Slf4j
@Component
public class ReaderCacheStore {

    private static final String IDX_PREFIX = "reader:chapter:hash:";
    private static final String VER_PREFIX = "reader:source:version:";
    private static final Duration TTL = Duration.ofDays(7);

    private final ObjectProvider<StringRedisTemplate> redisProvider;
    private final Cache<String, String> l1 = Caffeine.newBuilder().maximumSize(200).build();
    private final ConcurrentHashMap<String, ReentrantLock> localLocks = new ConcurrentHashMap<>();

    public ReaderCacheStore(ObjectProvider<StringRedisTemplate> redisProvider) {
        this.redisProvider = redisProvider;
    }

    private StringRedisTemplate redis() {
        try {
            return redisProvider.getIfAvailable();
        } catch (Exception e) {
            return null;
        }
    }

    public String l1Get(String chapterUrl) {
        return l1.getIfPresent(chapterUrl);
    }

    public void l1Put(String chapterUrl, String content) {
        if (content != null) l1.put(chapterUrl, content);
    }

    /** G14: 书源 version 变化时主动清正文缓存索引。 */
    public void l1InvalidateAll() {
        l1.invalidateAll();
    }

    /** L2 只存索引，不存正文。 */
    public String indexGet(String chapterUrl) {
        StringRedisTemplate redis = redis();
        if (redis == null) return null;
        try {
            return redis.opsForValue().get(IDX_PREFIX + chapterUrl);
        } catch (Exception e) {
            log.debug("reader L2 索引读取失败 err={}", e.getMessage());
            return null;
        }
    }

    public void indexPut(String chapterUrl, String contentHash) {
        StringRedisTemplate redis = redis();
        if (redis == null || contentHash == null) return;
        try {
            redis.opsForValue().set(IDX_PREFIX + chapterUrl, contentHash, TTL);
        } catch (Exception e) {
            log.debug("reader L2 索引写入失败 err={}", e.getMessage());
        }
    }

    /** G14: 书源更新后清索引（version 变化主动失效）。 */
    public void bumpVersion(Long bookSourceId) {
        StringRedisTemplate redis = redis();
        if (redis == null) return;
        try {
            redis.opsForValue().set(VER_PREFIX + bookSourceId, UUID.randomUUID().toString(), TTL);
        } catch (Exception e) {
            log.debug("reader 版本标记写入失败 err={}", e.getMessage());
        }
    }

    /** G22/G27: 章节锁，保证并发点开同一章只有一个请求真打引擎。 */
    public String tryLock(String chapterUrl) {
        StringRedisTemplate redis = redis();
        if (redis != null) {
            String token = UUID.randomUUID().toString();
            try {
                Boolean ok = redis.opsForValue().setIfAbsent(
                        "reader:chapter:lock:" + chapterUrl, token, Duration.ofSeconds(60));
                return Boolean.TRUE.equals(ok) ? token : null;
            } catch (Exception e) {
                log.debug("reader 章节锁 Redis 写入失败，退化本地锁 err={}", e.getMessage());
            }
        }
        ReentrantLock lock = localLocks.computeIfAbsent(chapterUrl, k -> new ReentrantLock());
        return lock.tryLock() ? "local" : null;
    }

    public void unlock(String chapterUrl, String token) {
        if (token == null) return;
        if ("local".equals(token)) {
            ReentrantLock lock = localLocks.get(chapterUrl);
            if (lock != null) {
                lock.unlock();
                localLocks.remove(chapterUrl, lock);
            }
            return;
        }
        StringRedisTemplate redis = redis();
        if (redis == null) return;
        try {
            Object current = redis.opsForValue().get("reader:chapter:lock:" + chapterUrl);
            if (token.equals(current)) redis.delete("reader:chapter:lock:" + chapterUrl);
        } catch (Exception e) {
            log.debug("reader 章节锁释放失败 err={}", e.getMessage());
        }
    }
}
