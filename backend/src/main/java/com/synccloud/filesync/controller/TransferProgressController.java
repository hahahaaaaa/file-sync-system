package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.entity.FileTransferProgress;
import com.synccloud.filesync.service.ChunkedTransferService;
import com.synccloud.filesync.service.ResumableUploadService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.stream.Collectors;

/**
 * 文件传输进度控制器
 * 提供查询、管理断点续传的API
 *
 * <p>应用已配置 {@code server.servlet.context-path=/api}，这里不能再写 /api 前缀，
 * 否则实际路径变成 {@code /api/api/transfer/...}（2026-12-02 修复）。</p>
 */
@Slf4j
@RestController
@RequestMapping("/transfer")
@RequiredArgsConstructor
public class TransferProgressController {
    
    private final ChunkedTransferService chunkedTransferService;
    private final ResumableUploadService resumableUploadService;
    
    /**
     * 获取所有可恢复的传输
     */
    @GetMapping("/resumable")
    public ApiResponse<List<TransferProgressDTO>> getResumableTransfers() {
        try {
            List<FileTransferProgress> transfers = chunkedTransferService.getResumableTransfers();
            List<TransferProgressDTO> dtos = transfers.stream()
                    .map(this::toDTO)
                    .collect(Collectors.toList());
            return ApiResponse.success(dtos);
        } catch (Exception e) {
            log.error("获取可恢复传输失败", e);
            return ApiResponse.error("获取失败: " + e.getMessage());
        }
    }
    
    /**
     * 获取指定任务的传输进度
     */
    @GetMapping("/task/{taskId}")
    public ApiResponse<List<TransferProgressDTO>> getTaskTransfers(@PathVariable Long taskId) {
        try {
            List<FileTransferProgress> transfers = chunkedTransferService
                    .getResumableTransfers()
                    .stream()
                    .filter(p -> taskId.equals(p.getSyncTaskId()))
                    .collect(Collectors.toList());
            
            List<TransferProgressDTO> dtos = transfers.stream()
                    .map(this::toDTO)
                    .collect(Collectors.toList());
            return ApiResponse.success(dtos);
        } catch (Exception e) {
            log.error("获取任务传输进度失败", e);
            return ApiResponse.error("获取失败: " + e.getMessage());
        }
    }
    
    /**
     * 暂停传输
     */
    @PostMapping("/{progressId}/pause")
    public ApiResponse<Void> pauseTransfer(@PathVariable Long progressId) {
        try {
            chunkedTransferService.pauseTransfer(progressId);
            return ApiResponse.success(null);
        } catch (Exception e) {
            log.error("暂停传输失败", e);
            return ApiResponse.error("暂停失败: " + e.getMessage());
        }
    }
    
    /**
     * 取消传输
     */
    @PostMapping("/{progressId}/cancel")
    public ApiResponse<Void> cancelTransfer(@PathVariable Long progressId) {
        try {
            chunkedTransferService.cancelTransfer(progressId);
            return ApiResponse.success(null);
        } catch (Exception e) {
            log.error("取消传输失败", e);
            return ApiResponse.error("取消失败: " + e.getMessage());
        }
    }
    
    /**
     * 清理历史传输记录
     */
    @PostMapping("/cleanup")
    public ApiResponse<Void> cleanupHistory(@RequestParam(defaultValue = "7") int keepDays) {
        try {
            resumableUploadService.cleanupHistory(keepDays);
            return ApiResponse.success(null);
        } catch (Exception e) {
            log.error("清理历史记录失败", e);
            return ApiResponse.error("清理失败: " + e.getMessage());
        }
    }
    
    /**
     * 传输进度DTO
     */
    @lombok.Data
    @lombok.Builder
    public static class TransferProgressDTO {
        private Long id;
        private Long syncTaskId;
        private String fileName;
        private String filePath;
        private Long totalSize;
        private Long transferredSize;
        private Double progressPercent;
        private Integer totalParts;
        private Integer uploadedParts;
        private String status;
        private String transferType;
        private String errorMessage;
        private String createdTime;
        private String updatedTime;
        private String completedTime;
    }
    
    /**
     * 将实体转换为DTO
     */
    private TransferProgressDTO toDTO(FileTransferProgress progress) {
        return TransferProgressDTO.builder()
                .id(progress.getId())
                .syncTaskId(progress.getSyncTaskId())
                .fileName(progress.getFileName())
                .filePath(progress.getFilePath())
                .totalSize(progress.getTotalSize())
                .transferredSize(progress.getTransferredSize())
                .progressPercent(progress.getProgressPercent())
                .totalParts(progress.getTotalParts())
                .uploadedParts(progress.getUploadedPartsSet().size())
                .status(progress.getStatus() != null ? progress.getStatus().name() : null)
                .transferType(progress.getTransferType() != null ? progress.getTransferType().name() : null)
                .errorMessage(progress.getErrorMessage())
                .createdTime(progress.getCreatedTime() != null ? progress.getCreatedTime().toString() : null)
                .updatedTime(progress.getUpdatedTime() != null ? progress.getUpdatedTime().toString() : null)
                .completedTime(progress.getCompletedTime() != null ? progress.getCompletedTime().toString() : null)
                .build();
    }
}
