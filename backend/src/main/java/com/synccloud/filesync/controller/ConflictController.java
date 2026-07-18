package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.entity.FileMetadataCache;
import com.synccloud.filesync.entity.SyncTask;
import com.synccloud.filesync.repository.FileMetadataCacheRepository;
import com.synccloud.filesync.repository.SyncTaskRepository;
import com.synccloud.filesync.service.ConflictDetectionService;
import com.synccloud.filesync.service.ConflictResolutionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.nio.file.Paths;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 冲突管理控制器
 * 提供冲突检测、解决和管理的API
 */
@Slf4j
@RestController
@RequestMapping("/conflicts")
@RequiredArgsConstructor
public class ConflictController {
    
    private final FileMetadataCacheRepository metadataCacheRepository;
    private final SyncTaskRepository taskRepository;
    private final ConflictDetectionService conflictDetectionService;
    private final ConflictResolutionService conflictResolutionService;
    
    /**
     * 获取所有冲突文件
     */
    @GetMapping
    public ApiResponse<List<ConflictFileDTO>> getAllConflicts() {
        try {
            List<FileMetadataCache> conflicts = metadataCacheRepository.findByHasConflictTrue();
            List<ConflictFileDTO> dtos = conflicts.stream()
                    .map(this::toDTO)
                    .collect(Collectors.toList());
            return ApiResponse.success(dtos);
        } catch (Exception e) {
            log.error("获取冲突文件列表失败", e);
            return ApiResponse.error("获取失败: " + e.getMessage());
        }
    }
    
    /**
     * 获取指定任务的冲突文件
     */
    @GetMapping("/task/{taskId}")
    public ApiResponse<List<ConflictFileDTO>> getTaskConflicts(@PathVariable Long taskId) {
        try {
            List<FileMetadataCache> conflicts = metadataCacheRepository
                    .findBySyncTaskIdAndHasConflictTrue(taskId);
            List<ConflictFileDTO> dtos = conflicts.stream()
                    .map(this::toDTO)
                    .collect(Collectors.toList());
            return ApiResponse.success(dtos);
        } catch (Exception e) {
            log.error("获取任务冲突文件失败", e);
            return ApiResponse.error("获取失败: " + e.getMessage());
        }
    }
    
    /**
     * 获取冲突统计
     */
    @GetMapping("/stats")
    public ApiResponse<ConflictStats> getConflictStats() {
        try {
            long totalConflicts = metadataCacheRepository.countByHasConflictTrue();
            
            List<FileMetadataCache> conflicts = metadataCacheRepository.findByHasConflictTrue();
            
            long modifyModify = conflicts.stream()
                    .filter(c -> c.getConflictType() == FileMetadataCache.ConflictType.MODIFY_MODIFY)
                    .count();
            long deleteModify = conflicts.stream()
                    .filter(c -> c.getConflictType() == FileMetadataCache.ConflictType.DELETE_MODIFY)
                    .count();
            long modifyDelete = conflicts.stream()
                    .filter(c -> c.getConflictType() == FileMetadataCache.ConflictType.MODIFY_DELETE)
                    .count();
            
            ConflictStats stats = ConflictStats.builder()
                    .totalConflicts(totalConflicts)
                    .modifyModifyConflicts(modifyModify)
                    .deleteModifyConflicts(deleteModify)
                    .modifyDeleteConflicts(modifyDelete)
                    .build();
            
            return ApiResponse.success(stats);
        } catch (Exception e) {
            log.error("获取冲突统计失败", e);
            return ApiResponse.error("获取失败: " + e.getMessage());
        }
    }
    
    /**
     * 解决单个冲突
     */
    @PostMapping("/{conflictId}/resolve")
    public ApiResponse<ConflictResolutionService.ConflictResolutionResult> resolveConflict(
            @PathVariable Long conflictId,
            @RequestParam(required = false) String strategy,
            @RequestParam(required = false) String targetDirId) {
        try {
            FileMetadataCache conflict = metadataCacheRepository.findById(conflictId)
                    .orElseThrow(() -> new RuntimeException("冲突不存在: " + conflictId));
            
            // 获取任务配置
            SyncTask task = taskRepository.findById(conflict.getSyncTaskId())
                    .orElseThrow(() -> new RuntimeException("任务不存在"));
            
            // 确定使用的策略
            ConflictResolutionService.ConflictStrategy resolveStrategy;
            if (strategy != null) {
                resolveStrategy = ConflictResolutionService.ConflictStrategy.valueOf(strategy);
            } else {
                // 使用任务配置的默认策略
                resolveStrategy = convertStrategy(task.getConflictStrategy());
            }
            
            // 解决冲突（这里简化处理，实际需要获取云端文件信息）
            ConflictResolutionService.ConflictResolutionResult result = 
                    conflictResolutionService.resolveConflict(
                            task.getId(),
                            Paths.get(conflict.getLocalPath()),
                            null, // 需要获取云端文件信息
                            resolveStrategy,
                            targetDirId
                    );
            
            return ApiResponse.success(result);
        } catch (Exception e) {
            log.error("解决冲突失败", e);
            return ApiResponse.error("解决失败: " + e.getMessage());
        }
    }
    
    /**
     * 批量解决冲突
     */
    @PostMapping("/resolve/batch")
    public ApiResponse<BatchResolveResult> resolveConflictsBatch(
            @RequestParam Long taskId,
            @RequestParam String strategy) {
        try {
            List<FileMetadataCache> conflicts = metadataCacheRepository
                    .findBySyncTaskIdAndHasConflictTrue(taskId);
            
            ConflictResolutionService.ConflictStrategy resolveStrategy = 
                    ConflictResolutionService.ConflictStrategy.valueOf(strategy);
            
            int success = 0;
            int failed = 0;
            
            for (FileMetadataCache conflict : conflicts) {
                try {
                    conflictResolutionService.resolveConflict(
                            taskId,
                            Paths.get(conflict.getLocalPath()),
                            null,
                            resolveStrategy,
                            null
                    );
                    success++;
                } catch (Exception e) {
                    log.error("解决冲突失败: {}", conflict.getFileName(), e);
                    failed++;
                }
            }
            
            BatchResolveResult result = BatchResolveResult.builder()
                    .total(conflicts.size())
                    .success(success)
                    .failed(failed)
                    .build();
            
            return ApiResponse.success(result);
        } catch (Exception e) {
            log.error("批量解决冲突失败", e);
            return ApiResponse.error("解决失败: " + e.getMessage());
        }
    }
    
    /**
     * 更新任务的冲突策略
     */
    @PostMapping("/task/{taskId}/strategy")
    public ApiResponse<Void> updateConflictStrategy(
            @PathVariable Long taskId,
            @RequestParam String strategy) {
        try {
            SyncTask task = taskRepository.findById(taskId)
                    .orElseThrow(() -> new RuntimeException("任务不存在: " + taskId));
            
            task.setConflictStrategy(SyncTask.ConflictStrategy.valueOf(strategy));
            taskRepository.save(task);
            
            log.info("任务 {} 的冲突策略已更新为: {}", taskId, strategy);
            return ApiResponse.success(null);
        } catch (Exception e) {
            log.error("更新冲突策略失败", e);
            return ApiResponse.error("更新失败: " + e.getMessage());
        }
    }
    
    /**
     * 转换策略枚举
     */
    private ConflictResolutionService.ConflictStrategy convertStrategy(SyncTask.ConflictStrategy taskStrategy) {
        if (taskStrategy == null) {
            return ConflictResolutionService.ConflictStrategy.AUTO_RENAME;
        }
        
        switch (taskStrategy) {
            case AUTO_RENAME:
                return ConflictResolutionService.ConflictStrategy.AUTO_RENAME;
            case OVERWRITE_CLOUD:
                return ConflictResolutionService.ConflictStrategy.OVERWRITE_CLOUD;
            case KEEP_CLOUD:
                return ConflictResolutionService.ConflictStrategy.KEEP_CLOUD;
            default:
                return ConflictResolutionService.ConflictStrategy.AUTO_RENAME;
        }
    }
    
    /**
     * 将实体转换为DTO
     */
    private ConflictFileDTO toDTO(FileMetadataCache cache) {
        return ConflictFileDTO.builder()
                .id(cache.getId())
                .syncTaskId(cache.getSyncTaskId())
                .fileName(cache.getFileName())
                .localPath(cache.getLocalPath())
                .cloudPath(cache.getCloudPath())
                .fileSize(cache.getFileSize())
                .conflictType(cache.getConflictType() != null ? cache.getConflictType().name() : null)
                .localModifiedTime(cache.getLocalModifiedTime() != null ? cache.getLocalModifiedTime().toString() : null)
                .cloudModifiedTime(cache.getCloudModifiedTime() != null ? cache.getCloudModifiedTime().toString() : null)
                .lastSyncTime(cache.getLastSyncTime() != null ? cache.getLastSyncTime().toString() : null)
                .conflictDetectedTime(cache.getConflictDetectedTime() != null ? cache.getConflictDetectedTime().toString() : null)
                .build();
    }
    
    /**
     * 冲突文件DTO
     */
    @lombok.Data
    @lombok.Builder
    public static class ConflictFileDTO {
        private Long id;
        private Long syncTaskId;
        private String fileName;
        private String localPath;
        private String cloudPath;
        private Long fileSize;
        private String conflictType;
        private String localModifiedTime;
        private String cloudModifiedTime;
        private String lastSyncTime;
        private String conflictDetectedTime;
    }
    
    /**
     * 冲突统计DTO
     */
    @lombok.Data
    @lombok.Builder
    public static class ConflictStats {
        private long totalConflicts;
        private long modifyModifyConflicts;
        private long deleteModifyConflicts;
        private long modifyDeleteConflicts;
    }
    
    /**
     * 批量解决结果DTO
     */
    @lombok.Data
    @lombok.Builder
    public static class BatchResolveResult {
        private int total;
        private int success;
        private int failed;
    }
}
