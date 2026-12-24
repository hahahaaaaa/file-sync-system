package com.synccloud.filesync.backup.dto;

import java.time.LocalDateTime;

/**
 * 备份执行记录视图。
 */
public record BackupRunView(
        Long id,
        String triggerType,
        String status,
        String accountRef,
        String provider,
        String remoteKey,
        Long sizeBytes,
        String errorMessage,
        LocalDateTime createdAt) {
}
