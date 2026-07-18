package com.synccloud.filesync.dto;

import java.time.LocalDateTime;

/**
 * 统一历史记录视图投影
 */
public interface UnifiedHistoryView {
    Long getId();
    Long getSyncTaskId();
    String getOperationType();
    String getFileName();
    String getLocalPath();
    String getCloudPath();
    Long getFileSize();
    String getStatus();
    String getErrorMessage();
    LocalDateTime getOperationTime();
    Long getDurationMs();
    String getProvider();
    Long getCloudAccountId();
    // 扩展字段（可选，前端如果不用可以忽略）
    String getSource();
    String getSha1();
}
