package com.synccloud.filesync.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Entity
@Table(name = "crawler_task", indexes = {
        @Index(name = "idx_crawler_task_site_status", columnList = "site_code,status"),
        @Index(name = "idx_crawler_task_created_at", columnList = "created_at")
})
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CrawlerTask {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "site_code", nullable = false, length = 32)
    private String siteCode;

    @Enumerated(EnumType.STRING)
    @Column(name = "task_type", nullable = false, length = 32)
    private TaskType taskType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    @Builder.Default
    private Status status = Status.PENDING;

    @Column(nullable = false, length = 48)
    @Builder.Default
    private String phase = "queued";

    @Column(name = "progress_percent")
    @Builder.Default
    private Integer progressPercent = 0;

    @Column(name = "total_count")
    @Builder.Default
    private Integer totalCount = 0;

    @Column(name = "success_count")
    @Builder.Default
    private Integer successCount = 0;

    @Column(name = "failed_count")
    @Builder.Default
    private Integer failedCount = 0;

    @Column(name = "retry_count")
    @Builder.Default
    private Integer retryCount = 0;

    @Column(name = "request_json", columnDefinition = "TEXT")
    private String requestJson;

    @Column(name = "session_profile_id", length = 128)
    private String sessionProfileId;

    @Enumerated(EnumType.STRING)
    @Column(name = "proxy_mode", length = 24)
    @Builder.Default
    private ProxyMode proxyMode = ProxyMode.SITE_DEFAULT;

    @Column(name = "proxy_id")
    private Long proxyId;

    @Column(name = "proxy_name", length = 80)
    private String proxyName;

    @Column(name = "proxy_summary", length = 255)
    private String proxySummary;

    @Column(name = "browser_instance_name", length = 160)
    private String browserInstanceName;

    @Column(name = "browser_instance_status", length = 24)
    private String browserInstanceStatus;

    @Column(name = "current_url", columnDefinition = "TEXT")
    private String currentUrl;

    @Column(columnDefinition = "TEXT")
    private String message;

    @Column(name = "error_message", columnDefinition = "TEXT")
    private String errorMessage;

    @Column(name = "worker_id", length = 128)
    private String workerId;

    @Column(name = "queue_token", length = 64)
    private String queueToken;

    @Column(name = "cron_expression", length = 128)
    private String cronExpression;

    @Column(name = "schedule_enabled")
    @Builder.Default
    private Boolean scheduleEnabled = false;

    @Column(name = "next_run_time")
    private LocalDateTime nextRunTime;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    private LocalDateTime startedAt;

    private LocalDateTime finishedAt;

    public enum Status {
        PENDING,
        RUNNING,
        SUCCESS,
        FAILED
    }

    public enum TaskType {
        CRAWL_LIST,
        CRAWL_DETAIL,
        EXPORT
    }

    public enum ProxyMode {
        NONE,
        SITE_DEFAULT,
        SELECTED,
        ENV_FALLBACK
    }

    @PrePersist
    protected void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        createdAt = now;
        updatedAt = now;
        if (status == null) {
            status = Status.PENDING;
        }
        if (taskType == null) {
            taskType = TaskType.CRAWL_LIST;
        }
        if (phase == null || phase.isBlank()) {
            phase = "queued";
        }
        if (progressPercent == null) {
            progressPercent = 0;
        }
        if (totalCount == null) {
            totalCount = 0;
        }
        if (successCount == null) {
            successCount = 0;
        }
        if (failedCount == null) {
            failedCount = 0;
        }
        if (retryCount == null) {
            retryCount = 0;
        }
        if (proxyMode == null) {
            proxyMode = ProxyMode.SITE_DEFAULT;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
