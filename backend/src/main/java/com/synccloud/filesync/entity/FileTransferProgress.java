package com.synccloud.filesync.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import lombok.Builder;

import java.time.LocalDateTime;

/**
 * 文件传输进度快照（支持断点续传）
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class FileTransferProgress {
    private Long id;
    
    /**
     * 关联的同步任务ID
     */
    private Long syncTaskId;
    
    /**
     * 上传ID（OSS multipart upload ID）
     */
    private String uploadId;
    
    /**
     * 文件路径
     */
    private String filePath;
    
    /**
     * 文件名
     */
    private String fileName;
    
    /**
     * 文件SHA1
     */
    private String fileSha1;
    
    /**
     * 文件总大小（字节）
     */
    private Long totalSize;
    
    /**
     * 已传输大小（字节）
     */
    private Long transferredSize;
    
    /**
     * 分块大小（字节）
     */
    private Long chunkSize;
    
    /**
     * 总分块数
     */
    private Integer totalParts;
    
    /**
     * 已上传的分块编号列表（逗号分隔）
     */
    private String uploadedParts;
    
    /**
     * OSS Bucket
     */
    private String bucket;
    
    /**
     * OSS Object Key
     */
    private String objectKey;
    
    /**
     * OSS Endpoint
     */
    private String endpoint;
    
    /**
     * 传输状态
     */
    private TransferStatus status;
    
    /**
     * 传输类型
     */
    private TransferType transferType;
    
    /**
     * 错误信息
     */
    private String errorMessage;
    
    /**
     * 创建时间
     */
    private LocalDateTime createdTime;
    
    /**
     * 更新时间
     */
    private LocalDateTime updatedTime;
    
    /**
     * 完成时间
     */
    private LocalDateTime completedTime;
    
    /**
     * 传输状态枚举
     */
    public enum TransferStatus {
        PENDING,      // 待传输
        UPLOADING,    // 上传中
        DOWNLOADING,  // 下载中
        PAUSED,       // 已暂停
        COMPLETED,    // 已完成
        FAILED,       // 失败
        CANCELLED     // 已取消
    }
    
    /**
     * 传输类型枚举
     */
    public enum TransferType {
        UPLOAD,       // 上传
        DOWNLOAD      // 下载
    }
    
    /**
     * 获取进度百分比
     */
    @JsonIgnore
    public double getProgressPercent() {
        if (totalSize == null || totalSize == 0) {
            return 0.0;
        }
        return (transferredSize * 100.0) / totalSize;
    }
    
    /**
     * 获取已上传的分块编号集合
     */
    @JsonIgnore
    public java.util.Set<Integer> getUploadedPartsSet() {
        if (uploadedParts == null || uploadedParts.isEmpty()) {
            return new java.util.HashSet<>();
        }
        java.util.Set<Integer> parts = new java.util.HashSet<>();
        for (String part : uploadedParts.split(",")) {
            try {
                parts.add(Integer.parseInt(part.trim()));
            } catch (NumberFormatException e) {
                // 忽略无效的分块编号
            }
        }
        return parts;
    }
    
    /**
     * 添加已上传的分块编号
     */
    public void addUploadedPart(int partNumber) {
        java.util.Set<Integer> parts = getUploadedPartsSet();
        parts.add(partNumber);
        uploadedParts = String.join(",", 
            parts.stream()
                .sorted()
                .map(String::valueOf)
                .collect(java.util.stream.Collectors.toList()));
    }
    
    /**
     * 检查是否所有分块都已上传
     */
    public boolean isAllPartsUploaded() {
        if (totalParts == null || totalParts == 0) {
            return false;
        }
        return getUploadedPartsSet().size() >= totalParts;
    }
}
