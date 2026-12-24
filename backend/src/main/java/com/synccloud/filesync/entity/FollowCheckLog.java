package com.synccloud.filesync.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 追更检查日志：静默入库，仅任务 / 日志可查；done_source_ids 支持断点续抓。
 */
@Data
@Entity
@Table(name = "follow_check_log")
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class FollowCheckLog {
    public static final String STATUS_SUCCESS = "SUCCESS";
    public static final String STATUS_NO_UPDATE = "NO_UPDATE";
    public static final String STATUS_FAILED = "FAILED";
    public static final String STATUS_SKIPPED = "SKIPPED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "subscription_id", nullable = false)
    private Long subscriptionId;

    @Column(name = "batch_id", length = 64)
    private String batchId;

    @Column(name = "catalog_hash", length = 128)
    private String catalogHash;

    @Column(name = "new_item_count", nullable = false)
    @Builder.Default
    private Integer newItemCount = 0;

    @Column(name = "saved_count", nullable = false)
    @Builder.Default
    private Integer savedCount = 0;

    @Column(nullable = false, length = 24)
    private String status;

    @Column(name = "failure_reason", length = 1024)
    private String failureReason;

    /** 本轮已完成的章节 / 话 sourceId，逗号分隔。 */
    @Column(name = "done_source_ids", columnDefinition = "TEXT")
    private String doneSourceIds;

    @Column(name = "check_started_at")
    private LocalDateTime checkStartedAt;

    @Column(name = "check_finished_at")
    private LocalDateTime checkFinishedAt;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) createdAt = LocalDateTime.now();
    }
}
