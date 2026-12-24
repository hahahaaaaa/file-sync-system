package com.synccloud.filesync.backup.dto;

import java.time.LocalDateTime;

/**
 * 备份周期配置视图（页面读写）。
 */
public record BackupScheduleView(
        Boolean enabled,
        String scheduleType,
        String cronExpression,
        String accountRef,
        String provider,
        String source,
        String jobName,
        String prefix,
        Boolean accountSegmentEnabled,
        Boolean dateSegmentEnabled,
        Integer retentionCount,
        Integer retryMax,
        Integer retryBackoffBaseMs,
        LocalDateTime lastRunAt,
        String lastResult,
        String lastFailureReason,
        Long lastPackageSize,
        LocalDateTime nextRunAt) {
}
