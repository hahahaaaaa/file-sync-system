package com.synccloud.filesync.config;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Prometheus监控指标配置
 */
@Component
public class MetricsConfig {
    
    private final MeterRegistry registry;
    
    private final AtomicInteger activeSyncTasks = new AtomicInteger(0);
    private final AtomicInteger pendingDuplicateGroups = new AtomicInteger(0);
    private final AtomicLong totalSyncedFiles = new AtomicLong(0);
    private final AtomicLong totalDeletedFiles = new AtomicLong(0);
    private final AtomicLong totalUploadedBytes = new AtomicLong(0);
    private final AtomicLong totalDownloadedBytes = new AtomicLong(0);
    private final AtomicInteger activeOAuthTokens = new AtomicInteger(0);
    private final AtomicInteger cacheHitCount = new AtomicInteger(0);
    private final AtomicInteger cacheMissCount = new AtomicInteger(0);
    private final AtomicLong savedStorageSpace = new AtomicLong(0);
    private final AtomicInteger blacklistCount = new AtomicInteger(0);
    private final AtomicInteger whitelistCount = new AtomicInteger(0);
    private final AtomicInteger apiCallCount = new AtomicInteger(0);
    private final AtomicInteger apiErrorCount = new AtomicInteger(0);
    
    public MetricsConfig(MeterRegistry registry) {
        this.registry = registry;
        
        // 活跃同步任务数
        Gauge.builder("filesync.tasks.active", activeSyncTasks, AtomicInteger::get)
                .description("当前活跃的同步任务数")
                .register(registry);
        
        // 待处理重复组数
        Gauge.builder("filesync.duplicates.pending", pendingDuplicateGroups, AtomicInteger::get)
                .description("待处理的重复文件组数")
                .register(registry);
        
        // 总同步文件数
        Gauge.builder("filesync.files.synced.total", totalSyncedFiles, AtomicLong::get)
                .description("已同步的文件总数")
                .register(registry);
        
        // 总删除文件数
        Gauge.builder("filesync.files.deleted.total", totalDeletedFiles, AtomicLong::get)
                .description("已删除的文件总数")
                .register(registry);
        
        // 总上传字节数
        Gauge.builder("filesync.bytes.uploaded.total", totalUploadedBytes, AtomicLong::get)
                .description("总上传字节数")
                .baseUnit("bytes")
                .register(registry);
        
        // 总下载字节数
        Gauge.builder("filesync.bytes.downloaded.total", totalDownloadedBytes, AtomicLong::get)
                .description("总下载字节数")
                .baseUnit("bytes")
                .register(registry);
        
        // OAuth令牌数
        Gauge.builder("filesync.oauth.tokens.active", activeOAuthTokens, AtomicInteger::get)
                .description("活跃OAuth令牌数")
                .register(registry);
        
        // 缓存命中数
        Gauge.builder("filesync.cache.hits", cacheHitCount, AtomicInteger::get)
                .description("目录缓存命中数")
                .register(registry);
        
        // 缓存未命中数
        Gauge.builder("filesync.cache.misses", cacheMissCount, AtomicInteger::get)
                .description("目录缓存未命中数")
                .register(registry);
        
        // 节省存储空间
        Gauge.builder("filesync.storage.saved", savedStorageSpace, AtomicLong::get)
                .description("通过排重节省的存储空间")
                .baseUnit("bytes")
                .register(registry);
        
        // 黑名单条目数
        Gauge.builder("filesync.filterlist.blacklist", blacklistCount, AtomicInteger::get)
                .description("黑名单条目数")
                .register(registry);
        
        // 白名单条目数
        Gauge.builder("filesync.filterlist.whitelist", whitelistCount, AtomicInteger::get)
                .description("白名单条目数")
                .register(registry);
        
        // API调用次数
        Gauge.builder("filesync.api.calls.total", apiCallCount, AtomicInteger::get)
                .description("API调用总次数")
                .register(registry);
        
        // API错误次数
        Gauge.builder("filesync.api.errors.total", apiErrorCount, AtomicInteger::get)
                .description("API错误总次数")
                .register(registry);
    }
    
    public void incrementActiveTasks() {
        activeSyncTasks.incrementAndGet();
    }
    
    public void decrementActiveTasks() {
        activeSyncTasks.decrementAndGet();
    }
    
    public void setPendingDuplicateGroups(int count) {
        pendingDuplicateGroups.set(count);
    }
    
    public void addSyncedFiles(long count) {
        totalSyncedFiles.addAndGet(count);
    }
    
    public void addDeletedFiles(long count) {
        totalDeletedFiles.addAndGet(count);
    }
    
    public void addUploadedBytes(long bytes) {
        totalUploadedBytes.addAndGet(bytes);
    }
    
    public void addDownloadedBytes(long bytes) {
        totalDownloadedBytes.addAndGet(bytes);
    }
    
    public void setActiveOAuthTokens(int count) {
        activeOAuthTokens.set(count);
    }
    
    public void incrementCacheHit() {
        cacheHitCount.incrementAndGet();
    }
    
    public void incrementCacheMiss() {
        cacheMissCount.incrementAndGet();
    }
    
    public void addSavedStorageSpace(long bytes) {
        savedStorageSpace.addAndGet(bytes);
    }
    
    public void setBlacklistCount(int count) {
        blacklistCount.set(count);
    }
    
    public void setWhitelistCount(int count) {
        whitelistCount.set(count);
    }
    
    public void incrementApiCall() {
        apiCallCount.incrementAndGet();
    }
    
    public void incrementApiError() {
        apiErrorCount.incrementAndGet();
    }
    
    /**
     * 获取同步操作计时器
     */
    public Timer getSyncOperationTimer(String operation) {
        return Timer.builder("filesync.sync.operation.duration")
                .tag("operation", operation)
                .description("同步操作耗时")
                .register(registry);
    }
    
    /**
     * 获取API调用计时器
     */
    public Timer getApiCallTimer(String endpoint) {
        return Timer.builder("filesync.api.call.duration")
                .tag("endpoint", endpoint)
                .description("API调用耗时")
                .register(registry);
    }
}
