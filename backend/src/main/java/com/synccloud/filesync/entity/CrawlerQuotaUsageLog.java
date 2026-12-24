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
 * 额度计量流水：每章完成一条，供实时推送与对账（V27）。
 */
@Data
@Entity
@Table(name = "crawler_quota_usage_log")
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CrawlerQuotaUsageLog {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "site_code", nullable = false, length = 32)
    private String siteCode;

    @Column(name = "account_id")
    private Long accountId;

    @Column(name = "task_id")
    private Long taskId;

    @Column(name = "task_source", length = 24)
    private String taskSource;

    @Column(name = "content_type", length = 16)
    private String contentType;

    @Column(nullable = false)
    @Builder.Default
    private Integer delta = 1;

    @Column(name = "used_after")
    private Integer usedAfter;

    @Column(name = "occurred_at")
    private LocalDateTime occurredAt;

    @PrePersist
    void onCreate() {
        if (occurredAt == null) occurredAt = LocalDateTime.now();
    }
}
