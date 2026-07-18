package com.synccloud.filesync.service;

import com.synccloud.filesync.client.Cloud115ApiClient;
import com.synccloud.filesync.entity.ConflictHistory;
import com.synccloud.filesync.entity.FileMetadataCache;
import com.synccloud.filesync.entity.SyncHistory;
import com.synccloud.filesync.repository.ConflictHistoryRepository;
import com.synccloud.filesync.repository.FileMetadataCacheRepository;
import com.synccloud.filesync.repository.SyncHistoryRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.Map;

/**
 * 冲突解决服务
 * 实现三种冲突解决策略
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ConflictResolutionService {
    
    private final Cloud115ApiClient apiClient;
    private final FileMetadataCacheRepository metadataCacheRepository;
    private final ConflictDetectionService conflictDetectionService;
    private final ConflictHistoryRepository conflictHistoryRepository;
    private final SyncHistoryRepository syncHistoryRepository;
    
    private static final DateTimeFormatter CONFLICT_TIME_FORMAT = 
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH-mm-ss");
    
    /**
     * 冲突解决策略枚举
     */
    public enum ConflictStrategy {
        AUTO_RENAME,      // 自动重命名（默认）
        OVERWRITE_CLOUD,  // 覆盖远程
        KEEP_CLOUD        // 保留远程
    }
    
    /**
     * 解决冲突
     * 
     * @param taskId 任务ID
     * @param localPath 本地文件路径
     * @param cloudFileInfo 云端文件信息
     * @param strategy 冲突策略
     * @param targetDirId 云端目标目录ID
     * @return 解决结果
     */
    @Transactional
    public ConflictResolutionResult resolveConflict(
            Long taskId,
            Path localPath,
            Map<String, Object> cloudFileInfo,
            ConflictStrategy strategy,
            String targetDirId) {
        
        log.info("解决文件冲突: {} (策略: {})", localPath.getFileName(), strategy);
        FileMetadataCache.ConflictType conflictType = metadataCacheRepository
                .findBySyncTaskIdAndLocalPath(taskId, localPath.toString())
                .map(FileMetadataCache::getConflictType)
                .orElse(null);
        String cachedCloudPath = metadataCacheRepository
                .findBySyncTaskIdAndLocalPath(taskId, localPath.toString())
                .map(FileMetadataCache::getCloudPath)
                .orElse(null);
        
        try {
            ConflictResolutionResult result;
            switch (strategy) {
                case AUTO_RENAME:
                    result = resolveByAutoRename(taskId, localPath, cloudFileInfo, targetDirId);
                    break;
                    
                case OVERWRITE_CLOUD:
                    result = resolveByOverwriteCloud(taskId, localPath, cloudFileInfo, targetDirId);
                    break;
                    
                case KEEP_CLOUD:
                    result = resolveByKeepCloud(taskId, localPath, cloudFileInfo);
                    break;
                    
                default:
                    throw new IllegalArgumentException("不支持的冲突策略: " + strategy);
            }

            recordConflictHistory(taskId, localPath, cachedCloudPath, conflictType, strategy, result);
            return result;
            
        } catch (Exception e) {
            log.error("解决冲突失败: {}", localPath, e);
            
            ConflictResolutionResult result = ConflictResolutionResult.builder()
                    .success(false)
                    .strategy(strategy)
                    .errorMessage(e.getMessage())
                    .build();
            recordConflictHistory(taskId, localPath, cachedCloudPath, conflictType, strategy, result);
            return result;
        }
    }

    private void recordConflictHistory(
            Long taskId,
            Path localPath,
            String cachedCloudPath,
            FileMetadataCache.ConflictType conflictType,
            ConflictStrategy strategy,
            ConflictResolutionResult result) {
        try {
            String cloudFileId = metadataCacheRepository
                    .findBySyncTaskIdAndLocalPath(taskId, localPath.toString())
                    .map(FileMetadataCache::getCloudFileId)
                    .orElse(null);

            ConflictHistory history = ConflictHistory.builder()
                    .syncTaskId(taskId)
                    .fileName(localPath.getFileName().toString())
                    .localPath(localPath.toString())
                    .cloudPath(cachedCloudPath)
                    .cloudFileId(cloudFileId)
                    .conflictType(conflictType)
                    .strategy(ConflictHistory.ConflictStrategy.valueOf(strategy.name()))
                    .success(result != null && result.isSuccess())
                    .message(result != null
                            ? (result.isSuccess() ? result.getAction() : result.getErrorMessage())
                            : "冲突处理无返回结果")
                    .build();
            conflictHistoryRepository.save(history);

            SyncHistory.OperationType opType = switch (strategy) {
                case AUTO_RENAME -> SyncHistory.OperationType.CONFLICT_AUTO_RENAME;
                case OVERWRITE_CLOUD -> SyncHistory.OperationType.CONFLICT_OVERWRITE_CLOUD;
                case KEEP_CLOUD -> SyncHistory.OperationType.CONFLICT_KEEP_CLOUD;
            };
            SyncHistory.OperationStatus status = (result != null && result.isSuccess())
                    ? SyncHistory.OperationStatus.SUCCESS
                    : SyncHistory.OperationStatus.FAILED;
            String message = result != null
                    ? (result.isSuccess() ? result.getAction() : result.getErrorMessage())
                    : "冲突处理无返回结果";
            Long size = null;
            try {
                if (localPath != null && Files.exists(localPath)) {
                    size = Files.size(localPath);
                }
            } catch (Exception ignored) {
            }

            syncHistoryRepository.save(SyncHistory.builder()
                    .syncTaskId(taskId)
                    .operationType(opType)
                    .fileName(localPath.getFileName().toString())
                    .localPath(localPath.toString())
                    .cloudPath(cachedCloudPath)
                    .fileSize(size)
                    .status(status)
                    .errorMessage(message)
                    .build());
        } catch (Exception e) {
            log.warn("记录冲突处理历史失败: {}", localPath, e);
        }
    }
    
    /**
     * 策略1：自动重命名（默认）
     * 将本地文件重命名为 "文件名 (冲突副本 2024-01-01).ext"，并下载远程最新版
     */
    private ConflictResolutionResult resolveByAutoRename(
            Long taskId,
            Path localPath,
            Map<String, Object> cloudFileInfo,
            String targetDirId) throws Exception {
        
        log.info("使用自动重命名策略解决冲突: {}", localPath.getFileName());
        
        // 生成重命名后的文件名
        String conflictFileName = generateConflictFileName(localPath);
        Path conflictPath = localPath.getParent().resolve(conflictFileName);
        
        // 重命名本地文件
        Files.move(localPath, conflictPath);
        log.info("本地文件已重命名: {} -> {}", localPath.getFileName(), conflictFileName);
        
        // 下载云端最新版本到原路径
        String pickCode = (String) cloudFileInfo.get("pc");
        if (pickCode == null || pickCode.isEmpty()) {
            throw new RuntimeException("云端文件缺少pick_code");
        }
        
        boolean downloaded = apiClient.downloadFile(pickCode, localPath, null);
        if (!downloaded) {
            // 下载失败，恢复重命名
            Files.move(conflictPath, localPath);
            throw new RuntimeException("下载云端文件失败");
        }
        
        log.info("已下载云端最新版本: {}", localPath.getFileName());
        
        // 更新元数据
        String cloudFileId = (String) cloudFileInfo.get("fid");
        conflictDetectionService.updateMetadata(
                taskId, localPath, null, cloudFileId, cloudFileInfo,
                FileMetadataCache.SyncDirection.DOWNLOAD
        );
        
        // 标记冲突已解决
        metadataCacheRepository.findBySyncTaskIdAndLocalPath(taskId, localPath.toString())
                .ifPresent(cache -> conflictDetectionService.resolveConflict(cache.getId()));
        
        return ConflictResolutionResult.builder()
                .success(true)
                .strategy(ConflictStrategy.AUTO_RENAME)
                .action("本地文件重命名为: " + conflictFileName + "，云端文件已下载")
                .conflictFilePath(conflictPath.toString())
                .build();
    }
    
    /**
     * 策略2：覆盖远程
     * 强制上传本地文件到云端
     */
    private ConflictResolutionResult resolveByOverwriteCloud(
            Long taskId,
            Path localPath,
            Map<String, Object> cloudFileInfo,
            String targetDirId) throws Exception {
        
        log.info("使用覆盖远程策略解决冲突: {}", localPath.getFileName());
        
        String fileName = localPath.getFileName().toString();
        String cloudFileId = (String) cloudFileInfo.get("fid");
        
        // 删除云端旧文件
        if (cloudFileId != null) {
            boolean deleted = apiClient.deleteFiles(Collections.singletonList(cloudFileId));
            if (!deleted) {
                log.warn("删除云端旧文件失败，继续上传");
            } else {
                log.info("已删除云端旧文件: {}", fileName);
            }
        }
        
        // 上传本地文件
        String newFileId = apiClient.uploadFile(localPath, targetDirId, null, null);
        if (newFileId == null || newFileId.isEmpty()) {
            throw new RuntimeException("上传文件失败");
        }
        
        log.info("本地文件已上传覆盖云端: {}", fileName);
        
        // 获取新文件信息并更新元数据
        // 这里简化处理，实际应该重新获取文件信息
        conflictDetectionService.updateMetadata(
                taskId, localPath, null, newFileId, null,
                FileMetadataCache.SyncDirection.UPLOAD
        );
        
        // 标记冲突已解决
        metadataCacheRepository.findBySyncTaskIdAndLocalPath(taskId, localPath.toString())
                .ifPresent(cache -> {
                    cache.resolveConflict();
                    metadataCacheRepository.save(cache);
                });
        
        return ConflictResolutionResult.builder()
                .success(true)
                .strategy(ConflictStrategy.OVERWRITE_CLOUD)
                .action("本地文件已上传并覆盖云端")
                .build();
    }
    
    /**
     * 策略3：保留远程
     * 丢弃本地修改，下载云端文件覆盖本地
     */
    private ConflictResolutionResult resolveByKeepCloud(
            Long taskId,
            Path localPath,
            Map<String, Object> cloudFileInfo) throws Exception {
        
        log.info("使用保留远程策略解决冲突: {}", localPath.getFileName());
        
        String fileName = localPath.getFileName().toString();
        
        // 备份本地文件（可选）
        Path backupPath = null;
        if (Files.exists(localPath)) {
            String backupFileName = generateBackupFileName(localPath);
            backupPath = localPath.getParent().resolve(backupFileName);
            Files.copy(localPath, backupPath);
            log.info("本地文件已备份: {}", backupFileName);
        }
        
        // 下载云端文件覆盖本地
        String pickCode = (String) cloudFileInfo.get("pc");
        if (pickCode == null || pickCode.isEmpty()) {
            throw new RuntimeException("云端文件缺少pick_code");
        }
        
        // 删除本地文件
        if (Files.exists(localPath)) {
            Files.delete(localPath);
        }
        
        // 下载云端文件
        boolean downloaded = apiClient.downloadFile(pickCode, localPath, null);
        if (!downloaded) {
            // 下载失败，恢复备份
            if (backupPath != null && Files.exists(backupPath)) {
                Files.move(backupPath, localPath);
            }
            throw new RuntimeException("下载云端文件失败");
        }
        
        // 删除备份
        if (backupPath != null && Files.exists(backupPath)) {
            Files.delete(backupPath);
        }
        
        log.info("已下载云端文件覆盖本地: {}", fileName);
        
        // 更新元数据
        String cloudFileId = (String) cloudFileInfo.get("fid");
        conflictDetectionService.updateMetadata(
                taskId, localPath, null, cloudFileId, cloudFileInfo,
                FileMetadataCache.SyncDirection.DOWNLOAD
        );
        
        // 标记冲突已解决
        metadataCacheRepository.findBySyncTaskIdAndLocalPath(taskId, localPath.toString())
                .ifPresent(cache -> {
                    cache.resolveConflict();
                    metadataCacheRepository.save(cache);
                });
        
        return ConflictResolutionResult.builder()
                .success(true)
                .strategy(ConflictStrategy.KEEP_CLOUD)
                .action("云端文件已下载覆盖本地修改")
                .build();
    }
    
    /**
     * 生成冲突文件名
     * 格式: "文件名 (冲突副本 2024-01-01).ext"
     */
    private String generateConflictFileName(Path filePath) {
        String fileName = filePath.getFileName().toString();
        String timeStr = LocalDateTime.now().format(CONFLICT_TIME_FORMAT);
        Path parent = filePath.getParent() != null ? filePath.getParent() : Paths.get(".");
        
        int dotIndex = fileName.lastIndexOf('.');
        if (dotIndex > 0) {
            String baseName = fileName.substring(0, dotIndex);
            String extension = fileName.substring(dotIndex);
            String candidate = baseName + " (冲突副本 " + timeStr + ")" + extension;
            if (!Files.exists(parent.resolve(candidate))) {
                return candidate;
            }
            for (int i = 1; ; i++) {
                candidate = baseName + " (冲突副本 " + timeStr + ") (" + i + ")" + extension;
                if (!Files.exists(parent.resolve(candidate))) {
                    return candidate;
                }
            }
        } else {
            String candidate = fileName + " (冲突副本 " + timeStr + ")";
            if (!Files.exists(parent.resolve(candidate))) {
                return candidate;
            }
            for (int i = 1; ; i++) {
                candidate = fileName + " (冲突副本 " + timeStr + ") (" + i + ")";
                if (!Files.exists(parent.resolve(candidate))) {
                    return candidate;
                }
            }
        }
    }
    
    /**
     * 生成备份文件名
     */
    private String generateBackupFileName(Path filePath) {
        String fileName = filePath.getFileName().toString();
        String timeStr = LocalDateTime.now().format(CONFLICT_TIME_FORMAT);
        Path parent = filePath.getParent() != null ? filePath.getParent() : Paths.get(".");
        
        int dotIndex = fileName.lastIndexOf('.');
        if (dotIndex > 0) {
            String baseName = fileName.substring(0, dotIndex);
            String extension = fileName.substring(dotIndex);
            String candidate = baseName + " (备份 " + timeStr + ")" + extension;
            if (!Files.exists(parent.resolve(candidate))) {
                return candidate;
            }
            for (int i = 1; ; i++) {
                candidate = baseName + " (备份 " + timeStr + ") (" + i + ")" + extension;
                if (!Files.exists(parent.resolve(candidate))) {
                    return candidate;
                }
            }
        } else {
            String candidate = fileName + " (备份 " + timeStr + ")";
            if (!Files.exists(parent.resolve(candidate))) {
                return candidate;
            }
            for (int i = 1; ; i++) {
                candidate = fileName + " (备份 " + timeStr + ") (" + i + ")";
                if (!Files.exists(parent.resolve(candidate))) {
                    return candidate;
                }
            }
        }
    }
    
    /**
     * 冲突解决结果
     */
    @lombok.Data
    @lombok.Builder
    public static class ConflictResolutionResult {
        private boolean success;
        private ConflictStrategy strategy;
        private String action;
        private String conflictFilePath;  // 冲突副本路径（自动重命名策略）
        private String errorMessage;
    }
}
