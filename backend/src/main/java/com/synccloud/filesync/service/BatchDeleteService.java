package com.synccloud.filesync.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * 批量删除防抖服务
 * 用于合并短时间内多次删除请求，减少云端 API 调用
 */
@Slf4j
@Service
public class BatchDeleteService {

    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(2);
    private final Map<String, DeleteBatch> pendingBatches = new ConcurrentHashMap<>();
    
    // 默认防抖延迟：5秒
    private static final long DEFAULT_DEBOUNCE_SECONDS = 5;

    /**
     * 提交一个删除请求到防抖队列
     * 
     * @param batchKey 批次键（通常是 taskId）
     * @param itemId 要删除的项 ID
     * @param deleteHandler 实际执行删除的处理器
     */
    public void submitDelete(String batchKey, Long itemId, Consumer<List<Long>> deleteHandler) {
        submitDelete(batchKey, itemId, DEFAULT_DEBOUNCE_SECONDS, deleteHandler);
    }

    /**
     * 提交一个删除请求到防抖队列（带自定义延迟）
     * 
     * @param batchKey 批次键（通常是 taskId）
     * @param itemId 要删除的项 ID
     * @param delaySeconds 防抖延迟秒数
     * @param deleteHandler 实际执行删除的处理器
     */
    public void submitDelete(String batchKey, Long itemId, long delaySeconds, Consumer<List<Long>> deleteHandler) {
        DeleteBatch batch = pendingBatches.computeIfAbsent(batchKey, k -> new DeleteBatch());
        
        synchronized (batch) {
            batch.itemIds.add(itemId);
            
            // 取消之前的定时任务
            if (batch.scheduledTask != null) {
                batch.scheduledTask.cancel(false);
                log.debug("Cancelled previous batch for key: {}, new item: {}", batchKey, itemId);
            }
            
            // 设置新的定时任务
            long delay = Math.max(1, delaySeconds);
            batch.scheduledTask = scheduler.schedule(() -> {
                executeBatch(batchKey, batch, deleteHandler);
            }, delay, TimeUnit.SECONDS);
            
            log.debug("Delete request queued: batchKey={}, itemId={}, currentBatchSize={}, delay={}s",
                    batchKey, itemId, batch.itemIds.size(), delay);
        }
    }

    /**
     * 立即执行指定批次的删除（用于用户离开页面等情况）
     */
    public void flushBatch(String batchKey, Consumer<List<Long>> deleteHandler) {
        DeleteBatch batch = pendingBatches.get(batchKey);
        if (batch == null) return;
        
        synchronized (batch) {
            if (batch.scheduledTask != null) {
                batch.scheduledTask.cancel(false);
            }
            executeBatch(batchKey, batch, deleteHandler);
        }
    }

    /**
     * 获取指定批次的待删除数量
     */
    public int getPendingCount(String batchKey) {
        DeleteBatch batch = pendingBatches.get(batchKey);
        if (batch == null) return 0;
        synchronized (batch) {
            return batch.itemIds.size();
        }
    }

    private void executeBatch(String batchKey, DeleteBatch batch, Consumer<List<Long>> deleteHandler) {
        List<Long> itemsToDelete;
        synchronized (batch) {
            if (batch.itemIds.isEmpty()) {
                pendingBatches.remove(batchKey);
                return;
            }
            itemsToDelete = List.copyOf(batch.itemIds);
            batch.itemIds.clear();
            batch.scheduledTask = null;
        }
        
        try {
            log.info("执行批量删除: batchKey={}, 数量={}", batchKey, itemsToDelete.size());
            deleteHandler.accept(itemsToDelete);
            log.info("批量删除完成: batchKey={}, 数量={}", batchKey, itemsToDelete.size());
        } catch (Exception e) {
            log.error("批量删除失败: batchKey={}, 数量={}, 错误={}",
                    batchKey, itemsToDelete.size(), e.getMessage(), e);
            throw e;
        } finally {
            pendingBatches.remove(batchKey);
        }
    }

    private static class DeleteBatch {
        final java.util.List<Long> itemIds = new java.util.ArrayList<>();
        volatile ScheduledFuture<?> scheduledTask;
    }
}
