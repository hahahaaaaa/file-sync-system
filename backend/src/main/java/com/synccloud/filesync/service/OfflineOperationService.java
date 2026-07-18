package com.synccloud.filesync.service;

import com.synccloud.filesync.client.Cloud115ApiClient;
import com.synccloud.filesync.entity.OfflineOperation;
import com.synccloud.filesync.entity.SyncHistory;
import com.synccloud.filesync.repository.OfflineOperationRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 离线操作管理服务
 * 负责离线操作的记录、重放和管理
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OfflineOperationService {
    
    private final OfflineOperationRepository operationRepository;
    private final NetworkStatusService networkStatusService;
    private final Cloud115ApiClient apiClient;
    private final FileSyncService fileSyncService;
    private final ChunkedTransferService chunkedTransferService;
    private final DirectoryTreeCacheService treeCacheService;
    
    private final AtomicBoolean isReplaying = new AtomicBoolean(false);
    private final AtomicInteger totalOperations = new AtomicInteger(0);
    private final AtomicInteger processedOperations = new AtomicInteger(0);
    
    /**
     * 记录离线操作
     */
    @Transactional
    public OfflineOperation recordOperation(OfflineOperation operation) {
        log.info("记录离线操作: {} - {} (任务:{})", 
                operation.getOperationType(), operation.getFileName(), operation.getSyncTaskId());
        
        OfflineOperation saved = operationRepository.save(operation);
        totalOperations.incrementAndGet();
        
        return saved;
    }
    
    /**
     * 记录上传操作
     */
    @Transactional
    public OfflineOperation recordUpload(Long taskId, Path filePath, String targetDirId, String cloudPath) {
        try {
            String fileName = filePath.getFileName().toString();
            long fileSize = Files.size(filePath);
            String sha1 = chunkedTransferService.calculateSHA1Streaming(filePath);
            
            OfflineOperation operation = OfflineOperation.builder()
                    .syncTaskId(taskId)
                    .operationType(OfflineOperation.OperationType.UPLOAD)
                    .localPath(filePath.toString())
                    .cloudPath(cloudPath)
                    .fileName(fileName)
                    .fileSize(fileSize)
                    .fileSha1(sha1)
                    .targetDirectoryId(targetDirId)
                    .priority(3) // 上传优先级较高
                    .build();
            
            return recordOperation(operation);
            
        } catch (Exception e) {
            log.error("记录上传操作失败: {}", filePath, e);
            return null;
        }
    }
    
    /**
     * 记录删除云端文件操作
     */
    @Transactional
    public OfflineOperation recordDeleteCloud(Long taskId, String fileName, String cloudPath, String targetDirId) {
        OfflineOperation operation = OfflineOperation.builder()
                .syncTaskId(taskId)
                .operationType(OfflineOperation.OperationType.DELETE_CLOUD)
                .fileName(fileName)
                .cloudPath(cloudPath)
                .targetDirectoryId(targetDirId)
                .priority(2) // 删除操作优先级中等
                .build();
        
        return recordOperation(operation);
    }
    
    /**
     * 记录重命名操作
     */
    @Transactional
    public OfflineOperation recordRename(Long taskId, String oldFileName, String newFileName, 
                                        String cloudPath, String targetDirId) {
        OfflineOperation operation = OfflineOperation.builder()
                .syncTaskId(taskId)
                .operationType(OfflineOperation.OperationType.RENAME)
                .oldFileName(oldFileName)
                .fileName(newFileName)
                .cloudPath(cloudPath)
                .targetDirectoryId(targetDirId)
                .priority(1) // 重命名优先级最高
                .build();
        
        return recordOperation(operation);
    }
    
    /**
     * 定时检查并重放离线操作（每分钟执行一次）
     */
    @Scheduled(fixedDelay = 60000, initialDelay = 10000)
    public void scheduledReplay() {
        // 检查网络状态
        if (!networkStatusService.isOnline(true)) {
            log.debug("网络离线，跳过操作重放");
            return;
        }
        
        // 检查是否有待执行的操作
        long pendingCount = operationRepository.countByStatus(OfflineOperation.OperationStatus.PENDING);
        if (pendingCount == 0) {
            return;
        }
        
        log.info("检测到 {} 个待执行的离线操作，开始重放", pendingCount);
        replayOperations();
    }
    
    /**
     * 重放所有待执行的操作
     */
    @Async
    public void replayOperations() {
        if (!isReplaying.compareAndSet(false, true)) {
            log.warn("操作重放已在进行中，跳过");
            return;
        }
        
        try {
            log.info("开始重放离线操作...");
            
            List<OfflineOperation> operations = operationRepository.findPendingOperations(LocalDateTime.now());
            totalOperations.set(operations.size());
            processedOperations.set(0);
            
            log.info("找到 {} 个待重放操作", operations.size());
            
            for (OfflineOperation operation : operations) {
                // 检查网络状态
                if (!networkStatusService.isOnline()) {
                    log.warn("网络断开，暂停操作重放");
                    break;
                }
                
                // 执行操作
                executeOperation(operation);
                
                processedOperations.incrementAndGet();
            }
            
            log.info("离线操作重放完成: 处理 {}/{} 个操作", 
                    processedOperations.get(), totalOperations.get());
            
        } catch (Exception e) {
            log.error("重放离线操作失败", e);
        } finally {
            isReplaying.set(false);
        }
    }
    
    /**
     * 执行单个操作
     */
    @Transactional
    public void executeOperation(OfflineOperation operation) {
        log.info("执行离线操作 #{}: {} - {}", 
                operation.getId(), operation.getOperationType(), operation.getFileName());
        
        // 标记为处理中
        operation.setStatus(OfflineOperation.OperationStatus.PROCESSING);
        operationRepository.save(operation);
        
        try {
            switch (operation.getOperationType()) {
                case UPLOAD:
                    executeUpload(operation);
                    break;
                case DELETE_CLOUD:
                    executeDeleteCloud(operation);
                    break;
                case RENAME:
                    executeRename(operation);
                    break;
                case UPDATE:
                    executeUpdate(operation);
                    break;
                default:
                    log.warn("不支持的操作类型: {}", operation.getOperationType());
                    operation.setStatus(OfflineOperation.OperationStatus.FAILED);
                    operation.setErrorMessage("不支持的操作类型");
            }
            
            // 如果没有异常，标记为完成
            if (operation.getStatus() == OfflineOperation.OperationStatus.PROCESSING) {
                operation.setStatus(OfflineOperation.OperationStatus.COMPLETED);
                operation.setCompletedTime(LocalDateTime.now());
                log.info("操作执行成功 #{}: {}", operation.getId(), operation.getFileName());
            }
            
        } catch (Exception e) {
            log.error("执行操作失败 #{}: {}", operation.getId(), operation.getFileName(), e);
            
            operation.incrementRetry();
            
            if (operation.canRetry()) {
                // 可以重试，设置为待执行，延迟执行
                operation.setStatus(OfflineOperation.OperationStatus.PENDING);
                operation.setScheduledTime(LocalDateTime.now().plusMinutes(operation.getRetryCount() * 5L));
                operation.setErrorMessage(e.getMessage());
                log.info("操作将在 {} 分钟后重试 (第{}/{}次)", 
                        operation.getRetryCount() * 5, operation.getRetryCount(), operation.getMaxRetries());
            } else {
                // 超过最大重试次数，标记为失败
                operation.setStatus(OfflineOperation.OperationStatus.FAILED);
                operation.setErrorMessage("超过最大重试次数: " + e.getMessage());
                log.error("操作最终失败 #{}: {}", operation.getId(), operation.getFileName());
            }
        } finally {
            operationRepository.save(operation);
        }
    }
    
    /**
     * 执行上传操作
     */
    private void executeUpload(OfflineOperation operation) throws Exception {
        Path filePath = Paths.get(operation.getLocalPath());
        
        // 检查文件是否存在
        if (!Files.exists(filePath)) {
            throw new RuntimeException("文件不存在: " + filePath);
        }
        
        // 检查文件是否被修改（通过SHA1）
        if (operation.getFileSha1() != null) {
            String currentSha1 = chunkedTransferService.calculateSHA1Streaming(filePath);
            if (!currentSha1.equals(operation.getFileSha1())) {
                log.warn("文件已被修改，更新SHA1: {} -> {}", operation.getFileSha1(), currentSha1);
                operation.setFileSha1(currentSha1);
                operation.setFileSize(Files.size(filePath));
            }
        }
        
        // 执行上传
        String fileId = apiClient.uploadFile(
                filePath, 
                operation.getTargetDirectoryId(), 
                null, 
                null
        );
        
        if (fileId == null || fileId.isEmpty()) {
            throw new RuntimeException("上传返回空ID");
        }
        
        // 记录历史
        fileSyncService.recordHistory(
                operation.getSyncTaskId(),
                SyncHistory.OperationType.UPLOAD,
                operation.getFileName(),
                operation.getLocalPath(),
                operation.getCloudPath(),
                operation.getFileSize(),
                SyncHistory.OperationStatus.SUCCESS,
                null,
                0L
        );
        treeCacheService.markDirectoryDirty(operation.getTargetDirectoryId());
    }
    
    /**
     * 执行删除云端文件操作
     */
    private void executeDeleteCloud(OfflineOperation operation) throws Exception {
        // 查找云端文件ID
        List<java.util.Map<String, Object>> files = apiClient.getFileList(
                operation.getTargetDirectoryId(), 100, 0, null);
        
        String fileId = null;
        for (java.util.Map<String, Object> file : files) {
            if (operation.getFileName().equals(file.get("fn"))) {
                fileId = (String) file.get("fid");
                break;
            }
        }
        
        if (fileId == null) {
            log.warn("云端文件不存在，可能已被删除: {}", operation.getFileName());
            return;
        }
        
        // 执行删除
        boolean deleted = apiClient.deleteFiles(Collections.singletonList(fileId));
        
        if (!deleted) {
            throw new RuntimeException("删除失败");
        }
        
        // 记录历史
        fileSyncService.recordHistory(
                operation.getSyncTaskId(),
                SyncHistory.OperationType.DELETE_CLOUD,
                operation.getFileName(),
                operation.getLocalPath(),
                operation.getCloudPath(),
                0L,
                SyncHistory.OperationStatus.SUCCESS,
                null,
                0L
        );
        treeCacheService.markDirectoryDirty(operation.getTargetDirectoryId());
    }
    
    /**
     * 执行重命名操作
     */
    private void executeRename(OfflineOperation operation) throws Exception {
        // 查找云端旧文件ID
        List<java.util.Map<String, Object>> files = apiClient.getFileList(
                operation.getTargetDirectoryId(), 100, 0, null);
        
        String fileId = null;
        for (java.util.Map<String, Object> file : files) {
            if (operation.getOldFileName().equals(file.get("fn"))) {
                fileId = (String) file.get("fid");
                break;
            }
        }
        
        if (fileId == null) {
            throw new RuntimeException("找不到要重命名的文件: " + operation.getOldFileName());
        }
        
        // 执行重命名
        boolean renamed = apiClient.renameFile(fileId, operation.getFileName());
        
        if (!renamed) {
            throw new RuntimeException("重命名失败");
        }
        
        // 记录历史
        fileSyncService.recordHistory(
                operation.getSyncTaskId(),
                SyncHistory.OperationType.RENAME,
                operation.getOldFileName() + " -> " + operation.getFileName(),
                operation.getLocalPath(),
                operation.getCloudPath(),
                0L,
                SyncHistory.OperationStatus.SUCCESS,
                null,
                0L
        );
        treeCacheService.markDirectoryDirty(operation.getTargetDirectoryId());
    }
    
    /**
     * 执行更新操作（覆盖上传）
     */
    private void executeUpdate(OfflineOperation operation) throws Exception {
        // 先删除云端旧文件
        try {
            executeDeleteCloud(operation);
        } catch (Exception e) {
            log.warn("删除旧文件失败: {}", e.getMessage());
        }
        
        // 再上传新文件
        executeUpload(operation);
    }
    
    /**
     * 取消操作
     */
    @Transactional
    public void cancelOperation(Long operationId) {
        operationRepository.findById(operationId).ifPresent(operation -> {
            operation.setStatus(OfflineOperation.OperationStatus.CANCELLED);
            operationRepository.save(operation);
            log.info("操作已取消 #{}: {}", operationId, operation.getFileName());
        });
    }
    
    /**
     * 清理已完成的操作（保留最近N天）
     */
    @Transactional
    public void cleanupCompletedOperations(int keepDays) {
        LocalDateTime beforeTime = LocalDateTime.now().minusDays(keepDays);
        operationRepository.deleteCompletedBefore(beforeTime);
        log.info("已清理{}天前的已完成操作", keepDays);
    }
    
    /**
     * 获取待处理操作数量
     */
    public long getPendingCount() {
        return operationRepository.countByStatus(OfflineOperation.OperationStatus.PENDING);
    }
    
    /**
     * 获取重放进度
     */
    public ReplayProgress getReplayProgress() {
        return ReplayProgress.builder()
                .isReplaying(isReplaying.get())
                .totalOperations(totalOperations.get())
                .processedOperations(processedOperations.get())
                .pendingCount(getPendingCount())
                .build();
    }
    
    /**
     * 重放进度信息
     */
    @lombok.Data
    @lombok.Builder
    public static class ReplayProgress {
        private boolean isReplaying;
        private int totalOperations;
        private int processedOperations;
        private long pendingCount;
        
        public double getProgressPercent() {
            if (totalOperations == 0) {
                return 0.0;
            }
            return (double) processedOperations / totalOperations * 100.0;
        }
    }
}
