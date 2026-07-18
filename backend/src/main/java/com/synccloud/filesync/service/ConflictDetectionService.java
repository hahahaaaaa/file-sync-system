package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.FileMetadataCache;
import com.synccloud.filesync.repository.FileMetadataCacheRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Map;
import java.util.Optional;

/**
 * 冲突检测服务
 * 检测本地和云端文件的冲突，并提供解决策略
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ConflictDetectionService {
    
    private final FileMetadataCacheRepository metadataCacheRepository;
    private final ChunkedTransferService chunkedTransferService;
    
    /**
     * 检测文件冲突
     * 
     * @param taskId 任务ID
     * @param localPath 本地文件路径
     * @param cloudFileInfo 云端文件信息
     * @return 冲突检测结果
     */
    public ConflictDetectionResult detectConflict(
            Long taskId, 
            Path localPath, 
            Map<String, Object> cloudFileInfo) {
        
        try {
            // 获取或创建元数据缓存
            Optional<FileMetadataCache> cacheOpt = metadataCacheRepository
                    .findBySyncTaskIdAndLocalPath(taskId, localPath.toString());
            
            FileMetadataCache cache = cacheOpt.orElse(null);
            
            // 检查本地文件状态
            boolean localExists = Files.exists(localPath);
            LocalDateTime localModifiedTime = null;
            String localSha1 = null;
            long localSize = 0;
            
            if (localExists) {
                BasicFileAttributes attrs = Files.readAttributes(localPath, BasicFileAttributes.class);
                localModifiedTime = LocalDateTime.ofInstant(
                        attrs.lastModifiedTime().toInstant(), 
                        ZoneId.systemDefault()
                );
                localSize = Files.size(localPath);
            }
            
            // 检查云端文件状态
            String cloudETag = cloudFileInfo != null ? asString(cloudFileInfo.get("sha1")) : null;
            Long cloudSize = cloudFileInfo != null ? asLong(cloudFileInfo.get("fs")) : null;
            Long cloudModifiedTimestamp = cloudFileInfo != null ? asLong(cloudFileInfo.get("upt")) : null;
            LocalDateTime cloudModifiedTime = cloudModifiedTimestamp != null ?
                    LocalDateTime.ofInstant(
                            java.time.Instant.ofEpochSecond(cloudModifiedTimestamp),
                            ZoneId.systemDefault()
                    ) : null;
            
            // 如果是第一次同步（无缓存）
            // 实时同步场景下，云端存在同名文件但缺少历史基线，默认按“潜在冲突”处理（除非确认内容一致）
            if (cache == null) {
                boolean cloudExists = cloudFileInfo != null;
                if (localExists && cloudExists) {
                    boolean sameBySize = cloudSize != null && cloudSize == localSize;
                    boolean sameBySha1 = false;
                    if (sameBySize && cloudETag != null && !cloudETag.isBlank()) {
                        localSha1 = chunkedTransferService.calculateSHA1Streaming(localPath);
                        sameBySha1 = localSha1 != null && cloudETag.equalsIgnoreCase(localSha1);
                    }
                    if (sameBySha1 && sameBySize) {
                        return ConflictDetectionResult.builder()
                                .hasConflict(false)
                                .conflictType(null)
                                .localExists(true)
                                .cloudExists(true)
                                .localModifiedTime(localModifiedTime)
                                .cloudModifiedTime(cloudModifiedTime)
                                .localSha1(localSha1)
                                .cloudETag(cloudETag)
                                .needsSync(false)
                                .suggestedAction(SyncAction.SKIP)
                                .build();
                    }

                    return ConflictDetectionResult.builder()
                            .hasConflict(true)
                            .conflictType(FileMetadataCache.ConflictType.MODIFY_MODIFY)
                            .localExists(true)
                            .cloudExists(true)
                            .localModifiedTime(localModifiedTime)
                            .cloudModifiedTime(cloudModifiedTime)
                            .localSha1(localSha1)
                            .cloudETag(cloudETag)
                            .needsSync(true)
                            .suggestedAction(SyncAction.CONFLICT_AUTO_RENAME)
                            .build();
                }

                return ConflictDetectionResult.builder()
                        .hasConflict(false)
                        .conflictType(null)
                        .localExists(localExists)
                        .cloudExists(cloudExists)
                        .needsSync(true)
                        .suggestedAction(determineSyncAction(localExists, cloudExists))
                        .build();
            }
            
            // 检查是否有冲突
            boolean localModified = cache.isLocalModified(localModifiedTime);
            boolean cloudModified = cache.isCloudModified(cloudETag) || isCloudTimeModified(cache, cloudModifiedTime);
            
            // 双向修改 = 冲突
            if (localModified && cloudModified) {
                log.warn("检测到文件冲突: {} (本地和云端都已修改)", localPath.getFileName());
                
                return ConflictDetectionResult.builder()
                        .hasConflict(true)
                        .conflictType(FileMetadataCache.ConflictType.MODIFY_MODIFY)
                        .localExists(localExists)
                        .cloudExists(true)
                        .localModifiedTime(localModifiedTime)
                        .cloudModifiedTime(cloudModifiedTime)
                        .lastSyncTime(cache.getLastSyncTime())
                        .localSha1(localSha1)
                        .cloudETag(cloudETag)
                        .needsSync(true)
                        .suggestedAction(SyncAction.CONFLICT_AUTO_RENAME)
                        .build();
            }
            
            // 删除-修改冲突
            if (!localExists && cloudModified) {
                log.warn("检测到删除-修改冲突: {} (本地已删除，云端已修改)", localPath.getFileName());
                
                return ConflictDetectionResult.builder()
                        .hasConflict(true)
                        .conflictType(FileMetadataCache.ConflictType.DELETE_MODIFY)
                        .localExists(false)
                        .cloudExists(true)
                        .cloudModifiedTime(cloudModifiedTime)
                        .lastSyncTime(cache.getLastSyncTime())
                        .needsSync(true)
                        .suggestedAction(SyncAction.DOWNLOAD)
                        .build();
            }
            
            // 修改-删除冲突
            if (localModified && cloudFileInfo == null) {
                log.warn("检测到修改-删除冲突: {} (本地已修改，云端已删除)", localPath.getFileName());
                
                return ConflictDetectionResult.builder()
                        .hasConflict(true)
                        .conflictType(FileMetadataCache.ConflictType.MODIFY_DELETE)
                        .localExists(true)
                        .cloudExists(false)
                        .localModifiedTime(localModifiedTime)
                        .lastSyncTime(cache.getLastSyncTime())
                        .needsSync(true)
                        .suggestedAction(SyncAction.UPLOAD)
                        .build();
            }
            
            // 单向修改，不是冲突
            if (localModified || cloudModified) {
                SyncAction action = localModified ? SyncAction.UPLOAD : SyncAction.DOWNLOAD;
                
                return ConflictDetectionResult.builder()
                        .hasConflict(false)
                        .localExists(localExists)
                        .cloudExists(cloudFileInfo != null)
                        .localModifiedTime(localModifiedTime)
                        .cloudModifiedTime(cloudModifiedTime)
                        .needsSync(true)
                        .suggestedAction(action)
                        .build();
            }
            
            // 无变化
            return ConflictDetectionResult.builder()
                    .hasConflict(false)
                    .localExists(localExists)
                    .cloudExists(cloudFileInfo != null)
                    .needsSync(false)
                    .suggestedAction(SyncAction.SKIP)
                    .build();
            
        } catch (Exception e) {
            log.error("冲突检测失败: {}", localPath, e);
            
            return ConflictDetectionResult.builder()
                    .hasConflict(false)
                    .localExists(Files.exists(localPath))
                    .cloudExists(cloudFileInfo != null)
                    .needsSync(true)
                    .suggestedAction(SyncAction.ERROR)
                    .errorMessage(e.getMessage())
                    .build();
        }
    }

    private boolean isCloudTimeModified(FileMetadataCache cache, LocalDateTime cloudModifiedTime) {
        if (cache == null || cloudModifiedTime == null) return false;
        if (cache.getCloudModifiedTime() != null) {
            return cloudModifiedTime.isAfter(cache.getCloudModifiedTime());
        }
        if (cache.getLastSyncTime() != null) {
            return cloudModifiedTime.isAfter(cache.getLastSyncTime());
        }
        return false;
    }

    private Long asLong(Object value) {
        if (value == null) return null;
        if (value instanceof Number n) return n.longValue();
        if (value instanceof String s) {
            try {
                String trimmed = s.trim();
                if (trimmed.isEmpty()) return null;
                return Long.parseLong(trimmed);
            } catch (Exception ignored) {
                return null;
            }
        }
        try {
            return Long.parseLong(String.valueOf(value));
        } catch (Exception ignored) {
            return null;
        }
    }

    private String asString(Object value) {
        if (value == null) return null;
        String s = String.valueOf(value);
        return s.isEmpty() ? null : s;
    }
    
    /**
     * 确定同步动作（首次同步）
     */
    private SyncAction determineSyncAction(boolean localExists, boolean cloudExists) {
        if (localExists && !cloudExists) {
            return SyncAction.UPLOAD;
        } else if (!localExists && cloudExists) {
            return SyncAction.DOWNLOAD;
        } else if (localExists && cloudExists) {
            return SyncAction.COMPARE_AND_SYNC;
        } else {
            return SyncAction.SKIP;
        }
    }
    
    /**
     * 更新元数据缓存
     */
    @Transactional
    public void updateMetadata(
            Long taskId,
            Path localPath,
            String cloudPath,
            String cloudFileId,
            Map<String, Object> cloudFileInfo,
            FileMetadataCache.SyncDirection direction) {
        
        try {
            Optional<FileMetadataCache> cacheOpt = metadataCacheRepository
                    .findBySyncTaskIdAndLocalPath(taskId, localPath.toString());
            
            FileMetadataCache cache = cacheOpt.orElse(FileMetadataCache.builder()
                    .syncTaskId(taskId)
                    .localPath(localPath.toString())
                    .cloudPath(cloudPath)
                    .build());

            if (cloudPath != null && !cloudPath.isEmpty()) {
                cache.setCloudPath(cloudPath);
            }
            
            // 更新本地信息
            if (Files.exists(localPath)) {
                BasicFileAttributes attrs = Files.readAttributes(localPath, BasicFileAttributes.class);
                cache.setLocalModifiedTime(LocalDateTime.ofInstant(
                        attrs.lastModifiedTime().toInstant(),
                        ZoneId.systemDefault()
                ));
                cache.setFileSize(Files.size(localPath));
                cache.setFileName(localPath.getFileName().toString());
                // 优先复用云端SHA1（刚下载的本地文件与云端一致），避免重复计算SHA1导致大量磁盘读取
                String cloudSha1 = cloudFileInfo != null ? asString(cloudFileInfo.get("sha1")) : null;
                if (cloudSha1 != null && !cloudSha1.isBlank() && direction == FileMetadataCache.SyncDirection.DOWNLOAD) {
                    cache.setFileSha1(cloudSha1);
                } else {
                    cache.setFileSha1(chunkedTransferService.calculateSHA1Streaming(localPath));
                }
            }
            
            // 更新云端信息
            if (cloudFileId != null && !cloudFileId.isEmpty()) {
                cache.setCloudFileId(cloudFileId);
            }
            if (cloudFileInfo != null) {
                cache.setCloudETag(asString(cloudFileInfo.get("sha1")));
                
                Long cloudTimestamp = asLong(cloudFileInfo.get("upt"));
                if (cloudTimestamp != null) {
                    cache.setCloudModifiedTime(LocalDateTime.ofInstant(
                            java.time.Instant.ofEpochSecond(cloudTimestamp),
                            ZoneId.systemDefault()
                    ));
                }
            } else if (direction == FileMetadataCache.SyncDirection.UPLOAD) {
                if (cache.getFileSha1() != null && !cache.getFileSha1().isEmpty()) {
                    cache.setCloudETag(cache.getFileSha1());
                }
                cache.setCloudModifiedTime(LocalDateTime.now());
            }
            
            // 更新同步信息
            cache.setLastSyncTime(LocalDateTime.now());
            cache.setLastSyncDirection(direction);
            cache.setStatus(FileMetadataCache.FileStatus.SYNCED);
            cache.setHasConflict(false);
            cache.setConflictType(null);
            
            metadataCacheRepository.save(cache);
            
            log.debug("已更新文件元数据: {}", localPath.getFileName());
            
        } catch (Exception e) {
            log.error("更新元数据失败: {}", localPath, e);
        }
    }
    
    /**
     * 标记文件为冲突
     */
    @Transactional
    public void markAsConflict(Long taskId, Path localPath, FileMetadataCache.ConflictType conflictType) {
        metadataCacheRepository.findBySyncTaskIdAndLocalPath(taskId, localPath.toString())
                .ifPresent(cache -> {
                    cache.markAsConflict(conflictType);
                    metadataCacheRepository.save(cache);
                    log.info("文件已标记为冲突: {} (类型: {})", localPath.getFileName(), conflictType);
                });
    }
    
    /**
     * 解决冲突
     */
    @Transactional
    public void resolveConflict(Long cacheId) {
        metadataCacheRepository.findById(cacheId).ifPresent(cache -> {
            cache.resolveConflict();
            metadataCacheRepository.save(cache);
            log.info("冲突已解决: {}", cache.getFileName());
        });
    }
    
    /**
     * 冲突检测结果
     */
    @lombok.Data
    @lombok.Builder
    public static class ConflictDetectionResult {
        private boolean hasConflict;
        private FileMetadataCache.ConflictType conflictType;
        private boolean localExists;
        private boolean cloudExists;
        private LocalDateTime localModifiedTime;
        private LocalDateTime cloudModifiedTime;
        private LocalDateTime lastSyncTime;
        private String localSha1;
        private String cloudETag;
        private boolean needsSync;
        private SyncAction suggestedAction;
        private String errorMessage;
    }
    
    /**
     * 同步动作枚举
     */
    public enum SyncAction {
        UPLOAD,                  // 上传到云端
        DOWNLOAD,                // 从云端下载
        COMPARE_AND_SYNC,        // 比较后同步
        CONFLICT_AUTO_RENAME,    // 冲突-自动重命名
        CONFLICT_OVERWRITE_CLOUD,// 冲突-覆盖云端
        CONFLICT_KEEP_CLOUD,     // 冲突-保留云端
        SKIP,                    // 跳过
        ERROR                    // 错误
    }
}
