package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.entity.OfflineOperation;
import com.synccloud.filesync.repository.OfflineOperationRepository;
import com.synccloud.filesync.service.NetworkStatusService;
import com.synccloud.filesync.service.OfflineOperationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.stream.Collectors;

/**
 * 离线模式控制器
 * 提供离线操作管理和网络状态查询的API
 *
 * <p>注意：应用已配置 {@code server.servlet.context-path=/api}，控制器里<b>不能</b>再写 /api 前缀，
 * 否则实际路径会变成 {@code /api/api/offline/...}。历史上这里写成 {@code /api/offline}，
 * 导致 worker 与前端按 {@code /api/offline/network/status} 访问时 404，
 * 再被 GlobalExceptionHandler 兜底成「系统繁忙」500（2026-12-02 修复）。</p>
 */
@Slf4j
@RestController
@RequestMapping("/offline")
@RequiredArgsConstructor
public class OfflineController {
    
    private final OfflineOperationService offlineOperationService;
    private final OfflineOperationRepository operationRepository;
    private final NetworkStatusService networkStatusService;
    
    /**
     * 获取网络状态
     */
    @GetMapping("/network/status")
    public ApiResponse<NetworkStatusService.NetworkStatus> getNetworkStatus() {
        try {
            NetworkStatusService.NetworkStatus status = networkStatusService.getStatus();
            return ApiResponse.success(status);
        } catch (Exception e) {
            log.error("获取网络状态失败", e);
            return ApiResponse.error("获取失败: " + e.getMessage());
        }
    }
    
    /**
     * 手动检查网络状态
     */
    @PostMapping("/network/check")
    public ApiResponse<NetworkStatusService.NetworkStatus> checkNetwork() {
        try {
            networkStatusService.isOnline(true); // 强制检查
            NetworkStatusService.NetworkStatus status = networkStatusService.getStatus();
            return ApiResponse.success(status);
        } catch (Exception e) {
            log.error("检查网络状态失败", e);
            return ApiResponse.error("检查失败: " + e.getMessage());
        }
    }
    
    /**
     * 手动设置网络状态（用于测试）
     */
    @PostMapping("/network/set")
    public ApiResponse<Void> setNetworkStatus(@RequestParam boolean online) {
        try {
            networkStatusService.setOnlineStatus(online);
            return ApiResponse.success(null);
        } catch (Exception e) {
            log.error("设置网络状态失败", e);
            return ApiResponse.error("设置失败: " + e.getMessage());
        }
    }
    
    /**
     * 获取所有待执行的离线操作
     */
    @GetMapping("/operations/pending")
    public ApiResponse<List<OfflineOperationDTO>> getPendingOperations() {
        try {
            List<OfflineOperation> operations = operationRepository.findByStatus(
                OfflineOperation.OperationStatus.PENDING
            );
            
            List<OfflineOperationDTO> dtos = operations.stream()
                    .map(this::toDTO)
                    .collect(Collectors.toList());
            
            return ApiResponse.success(dtos);
        } catch (Exception e) {
            log.error("获取待执行操作失败", e);
            return ApiResponse.error("获取失败: " + e.getMessage());
        }
    }
    
    /**
     * 获取所有离线操作
     */
    @GetMapping("/operations")
    public ApiResponse<List<OfflineOperationDTO>> getAllOperations() {
        try {
            List<OfflineOperation> operations = operationRepository.findAll();
            List<OfflineOperationDTO> dtos = operations.stream()
                    .map(this::toDTO)
                    .collect(Collectors.toList());
            return ApiResponse.success(dtos);
        } catch (Exception e) {
            log.error("获取离线操作失败", e);
            return ApiResponse.error("获取失败: " + e.getMessage());
        }
    }
    
    /**
     * 获取指定任务的离线操作
     */
    @GetMapping("/operations/task/{taskId}")
    public ApiResponse<List<OfflineOperationDTO>> getTaskOperations(@PathVariable Long taskId) {
        try {
            List<OfflineOperation> operations = operationRepository.findByStatusIn(
                java.util.Arrays.asList(
                    OfflineOperation.OperationStatus.PENDING,
                    OfflineOperation.OperationStatus.PROCESSING,
                    OfflineOperation.OperationStatus.FAILED
                )
            ).stream()
            .filter(op -> taskId.equals(op.getSyncTaskId()))
            .collect(Collectors.toList());
            
            List<OfflineOperationDTO> dtos = operations.stream()
                    .map(this::toDTO)
                    .collect(Collectors.toList());
            
            return ApiResponse.success(dtos);
        } catch (Exception e) {
            log.error("获取任务离线操作失败", e);
            return ApiResponse.error("获取失败: " + e.getMessage());
        }
    }
    
    /**
     * 手动触发操作重放
     */
    @PostMapping("/operations/replay")
    public ApiResponse<Void> replayOperations() {
        try {
            if (!networkStatusService.isOnline(true)) {
                return ApiResponse.error("网络离线，无法重放操作");
            }
            
            offlineOperationService.replayOperations();
            return ApiResponse.success(null);
        } catch (Exception e) {
            log.error("重放操作失败", e);
            return ApiResponse.error("重放失败: " + e.getMessage());
        }
    }
    
    /**
     * 获取重放进度
     */
    @GetMapping("/operations/replay/progress")
    public ApiResponse<OfflineOperationService.ReplayProgress> getReplayProgress() {
        try {
            OfflineOperationService.ReplayProgress progress = offlineOperationService.getReplayProgress();
            return ApiResponse.success(progress);
        } catch (Exception e) {
            log.error("获取重放进度失败", e);
            return ApiResponse.error("获取失败: " + e.getMessage());
        }
    }
    
    /**
     * 取消指定操作
     */
    @PostMapping("/operations/{id}/cancel")
    public ApiResponse<Void> cancelOperation(@PathVariable Long id) {
        try {
            offlineOperationService.cancelOperation(id);
            return ApiResponse.success(null);
        } catch (Exception e) {
            log.error("取消操作失败", e);
            return ApiResponse.error("取消失败: " + e.getMessage());
        }
    }
    
    /**
     * 清理已完成的操作
     */
    @PostMapping("/operations/cleanup")
    public ApiResponse<Void> cleanupOperations(@RequestParam(defaultValue = "7") int keepDays) {
        try {
            offlineOperationService.cleanupCompletedOperations(keepDays);
            return ApiResponse.success(null);
        } catch (Exception e) {
            log.error("清理操作失败", e);
            return ApiResponse.error("清理失败: " + e.getMessage());
        }
    }
    
    /**
     * 离线操作DTO
     */
    @lombok.Data
    @lombok.Builder
    public static class OfflineOperationDTO {
        private Long id;
        private Long syncTaskId;
        private String operationType;
        private String fileName;
        private String localPath;
        private String cloudPath;
        private Long fileSize;
        private String fileSha1;
        private String oldFileName;
        private String status;
        private Integer retryCount;
        private Integer maxRetries;
        private Integer priority;
        private String errorMessage;
        private String createdTime;
        private String updatedTime;
        private String scheduledTime;
        private String completedTime;
    }
    
    /**
     * 将实体转换为DTO
     */
    private OfflineOperationDTO toDTO(OfflineOperation operation) {
        return OfflineOperationDTO.builder()
                .id(operation.getId())
                .syncTaskId(operation.getSyncTaskId())
                .operationType(operation.getOperationType() != null ? operation.getOperationType().name() : null)
                .fileName(operation.getFileName())
                .localPath(operation.getLocalPath())
                .cloudPath(operation.getCloudPath())
                .fileSize(operation.getFileSize())
                .fileSha1(operation.getFileSha1())
                .oldFileName(operation.getOldFileName())
                .status(operation.getStatus() != null ? operation.getStatus().name() : null)
                .retryCount(operation.getRetryCount())
                .maxRetries(operation.getMaxRetries())
                .priority(operation.getPriority())
                .errorMessage(operation.getErrorMessage())
                .createdTime(operation.getCreatedTime() != null ? operation.getCreatedTime().toString() : null)
                .updatedTime(operation.getUpdatedTime() != null ? operation.getUpdatedTime().toString() : null)
                .scheduledTime(operation.getScheduledTime() != null ? operation.getScheduledTime().toString() : null)
                .completedTime(operation.getCompletedTime() != null ? operation.getCompletedTime().toString() : null)
                .build();
    }
}
