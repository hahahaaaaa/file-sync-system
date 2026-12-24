package com.synccloud.filesync.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 追更全局配置（单例行，id=1）：默认周期、批次上限、重试 / 并发 / 超限行为。
 */
@Data
@Entity
@Table(name = "follow_global_config")
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class FollowGlobalConfig {
    public static final Long SINGLETON_ID = 1L;
    public static final String OVER_LIMIT_SKIP = "SKIP_THIS_ROUND";
    public static final String OVER_LIMIT_PAUSE = "PAUSE_MONITOR";

    @Id
    private Long id;

    @Column(name = "default_cron", nullable = false, length = 64)
    @Builder.Default
    private String defaultCron = "0 0/60 * * * ?";

    @Column(name = "batch_max_duration_minutes", nullable = false)
    @Builder.Default
    private Integer batchMaxDurationMinutes = 30;

    @Column(name = "max_wait_minutes", nullable = false)
    @Builder.Default
    private Integer maxWaitMinutes = 45;

    @Column(name = "retry_max", nullable = false)
    @Builder.Default
    private Integer retryMax = 3;

    /** 退避秒数序列，逗号分隔，默认 30,120,600。 */
    @Column(name = "retry_backoff_seconds", nullable = false, length = 64)
    @Builder.Default
    private String retryBackoffSeconds = "30,120,600";

    @Column(name = "concurrency_limit", nullable = false)
    @Builder.Default
    private Integer concurrencyLimit = 1;

    @Column(name = "over_limit_action", nullable = false, length = 24)
    @Builder.Default
    private String overLimitAction = OVER_LIMIT_SKIP;

    @Column(name = "single_check_timeout_seconds", nullable = false)
    @Builder.Default
    private Integer singleCheckTimeoutSeconds = 120;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PreUpdate
    void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
