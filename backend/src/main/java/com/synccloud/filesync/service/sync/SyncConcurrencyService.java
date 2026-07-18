package com.synccloud.filesync.service.sync;

import com.synccloud.filesync.config.SyncProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 同步任务并发控制服务
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SyncConcurrencyService {

    private final SyncProperties syncProperties;

    private final Semaphore concurrentSyncSemaphore = new Semaphore(5); // 默认5个并发
    private volatile int maxConcurrentTasks = 5;

    public boolean tryAcquireSyncPermit() {
        return concurrentSyncSemaphore.tryAcquire();
    }

    public void releaseSyncPermit() {
        concurrentSyncSemaphore.release();
    }

    public void setMaxConcurrentTasks(int max) {
        if (max < 1) max = 1;
        if (max > 20) max = 20;
        int diff = max - maxConcurrentTasks;
        maxConcurrentTasks = max;
        if (diff > 0) {
            concurrentSyncSemaphore.release(diff);
        }
        // Note: reducing permits is not supported via public API, we just track the new max
    }

    public int getMaxConcurrentTasks() {
        return maxConcurrentTasks;
    }

    public int getCurrentRunningTasks() {
        return maxConcurrentTasks - concurrentSyncSemaphore.availablePermits();
    }

    public Map<String, Object> getConcurrencyStatus() {
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("maxConcurrentTasks", maxConcurrentTasks);
        status.put("currentRunningTasks", getCurrentRunningTasks());
        status.put("availablePermits", concurrentSyncSemaphore.availablePermits());
        status.put("queueLength", concurrentSyncSemaphore.getQueueLength());
        return status;
    }

    // ---- 任务运行状态管理 (从 FileSyncService 迁移而来) ----

    private final Map<Long, AtomicBoolean> runningTasks = new ConcurrentHashMap<>();
    private final Map<Long, java.util.List<Thread>> taskThreads = new ConcurrentHashMap<>();

    public boolean isRunning(Long taskId) {
        AtomicBoolean running = runningTasks.get(taskId);
        return running != null && running.get();
    }

    public AtomicBoolean getRunningFlag(Long taskId) {
        return runningTasks.get(taskId);
    }

    public boolean tryStartTask(Long taskId) {
        AtomicBoolean running = runningTasks.computeIfAbsent(taskId, k -> new AtomicBoolean(false));
        return running.compareAndSet(false, true);
    }

    public void stopTask(Long taskId) {
        AtomicBoolean running = runningTasks.get(taskId);
        if (running != null) {
            running.set(false);
        }
    }

    public void removeTask(Long taskId) {
        runningTasks.remove(taskId);
        taskThreads.remove(taskId);
    }

    public Map<Long, AtomicBoolean> getRunningTasks() {
        return runningTasks;
    }

    // ---- 任务线程管理（用于暂停/停止时中断下载线程）----

    public void registerTaskThread(Long taskId, Thread thread) {
        taskThreads.computeIfAbsent(taskId, k -> new java.util.concurrent.CopyOnWriteArrayList<>()).add(thread);
    }

    public void unregisterTaskThread(Long taskId, Thread thread) {
        java.util.List<Thread> threads = taskThreads.get(taskId);
        if (threads != null) threads.remove(thread);
    }

    public java.util.List<Thread> getTaskThreads(Long taskId) {
        return taskThreads.getOrDefault(taskId, new java.util.ArrayList<>());
    }

    public void interruptTaskThreads(Long taskId) {
        java.util.List<Thread> threads = taskThreads.remove(taskId);
        if (threads != null) {
            for (Thread t : threads) {
                if (t != null && t.isAlive()) {
                    t.interrupt();
                }
            }
        }
    }
}
