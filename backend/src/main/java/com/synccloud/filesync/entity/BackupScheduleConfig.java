package com.synccloud.filesync.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 备份周期配置（单例行，id=1）。对应 V21 / PRD 需求 1.2。
 * 默认关闭；默认每天 03:00；默认前缀 reader-backups、默认不按账户 / 日期分目录。
 */
@Data
@Entity
@Table(name = "backup_schedule_config")
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class BackupScheduleConfig {
    public static final Long SINGLETON_ID = 1L;

    @Id
    private Long id;

    @Column(nullable = false)
    @Builder.Default
    private Boolean enabled = Boolean.FALSE;

    @Column(name = "schedule_type", nullable = false, length = 16)
    @Builder.Default
    private String scheduleType = "DAILY";

    @Column(name = "cron_expression", nullable = false, length = 64)
    @Builder.Default
    private String cronExpression = "0 0 3 * * ?";

    /** 备份目标账户引用，格式见 BackupAccountRef#encode：oauth:PROVIDER:key / cloud:id。 */
    @Column(name = "account_ref", length = 128)
    private String accountRef;

    @Column(length = 32)
    private String provider;

    @Column(length = 24)
    private String source;

    @Column(nullable = false, length = 255)
    @Builder.Default
    private String prefix = "reader-backups";

    @Column(name = "account_segment_enabled", nullable = false)
    @Builder.Default
    private Boolean accountSegmentEnabled = Boolean.FALSE;

    @Column(name = "date_segment_enabled", nullable = false)
    @Builder.Default
    private Boolean dateSegmentEnabled = Boolean.FALSE;

    /** 保留最近 N 份；0 表示不清理。默认 10。 */
    @Column(name = "retention_count", nullable = false)
    @Builder.Default
    private Integer retentionCount = 10;

    @Column(name = "retry_max", nullable = false)
    @Builder.Default
    private Integer retryMax = 3;

    @Column(name = "retry_backoff_base_ms", nullable = false)
    @Builder.Default
    private Integer retryBackoffBaseMs = 2000;

    @Column(name = "last_run_at")
    private LocalDateTime lastRunAt;

    @Column(name = "last_result", length = 16)
    private String lastResult;

    @Column(name = "last_failure_reason", length = 1024)
    private String lastFailureReason;

    @Column(name = "last_package_size")
    private Long lastPackageSize;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        if (createdAt == null) createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
