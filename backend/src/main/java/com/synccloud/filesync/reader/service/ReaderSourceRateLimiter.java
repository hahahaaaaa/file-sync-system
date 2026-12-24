package com.synccloud.filesync.reader.service;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/** G23: 按源令牌桶（此处以信号量近似并发上限）+ 全局容量，默认不依赖 concurrent_rate。 */
@Component
public class ReaderSourceRateLimiter {

    private static final int PER_SOURCE = 2;
    private static final int GLOBAL = 16;

    private final Map<Long, Semaphore> perSource = new ConcurrentHashMap<>();
    private final Semaphore global = new Semaphore(GLOBAL);

    public boolean acquire(Long bookSourceId) {
        try {
            if (!global.tryAcquire(5, TimeUnit.SECONDS)) return false;
            Semaphore source = perSource.computeIfAbsent(
                    bookSourceId == null ? 0L : bookSourceId, k -> new Semaphore(PER_SOURCE));
            if (!source.tryAcquire(5, TimeUnit.SECONDS)) {
                global.release();
                return false;
            }
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    public void release(Long bookSourceId) {
        Semaphore source = perSource.get(bookSourceId == null ? 0L : bookSourceId);
        if (source != null) source.release();
        global.release();
    }
}
