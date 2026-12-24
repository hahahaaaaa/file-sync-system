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
import jakarta.persistence.Transient;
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

    /** 创建时解析出的代理来源：TASK / SITE / LEGACY_SITE / DIRECT。 */
    @Column(name = "proxy_source", length = 32)
    private String proxySource;

    /** worker 上报的实际代理来源：TASK / SITE / LEGACY_SITE / DIRECT。 */
    @Column(name = "effective_proxy_source", length = 32)
    private String effectiveProxySource;

    /** worker 上报的实际代理摘要（host:port，不含密码）。 */
    @Column(name = "effective_proxy_summary", length = 255)
    private String effectiveProxySummary;

    @Column(name = "browser_instance_name", length = 160)
    private String browserInstanceName;

    @Column(name = "browser_instance_status", length = 24)
    private String browserInstanceStatus;

    /**
     * 实际抓取模式（只读展示，不落库）：App 接口 / HTTP 直连 / CloakBrowser。
     * 由 CrawlerTaskService 按站点 adapter + 站点参数 useBrowser 计算。
     */
    @Transient
    private String browserMode;

    /**
     * 实际使用的 CloakBrowser profile 名（只读展示，不落库）。
     * 仅在任务真正开过浏览器（browserInstanceStatus != CREATED）时才有值，
     * 避免把创建任务时占位用的 crawler-&lt;site&gt;-task-&lt;id&gt; 当成浏览器显示。
     */
    @Transient
    private String browserProfileName;

    @Column(name = "current_url", columnDefinition = "TEXT")
    private String currentUrl;

    @Column(name = "current_article_title", length = 255)
    private String currentArticleTitle;

    @Column(name = "current_article_chapter_no")
    @Builder.Default
    private Integer currentArticleChapterNo = 0;

    @Column(name = "current_article_chapter_title", length = 255)
    private String currentArticleChapterTitle;

    @Column(name = "current_article_chapter_total")
    @Builder.Default
    private Integer currentArticleChapterTotal = 0;

    @Column(name = "current_article_chapter_saved")
    @Builder.Default
    private Integer currentArticleChapterSaved = 0;

    @Column(name = "saved_chapter_count")
    @Builder.Default
    private Integer savedChapterCount = 0;

    /** 新增章数（真正 INSERT 的行数），与 savedChapterCount「处理量」区分（需求 #5）。 */
    @Column(name = "inserted_chapter_count")
    @Builder.Default
    private Integer insertedChapterCount = 0;

    @Column(name = "estimated_remaining_seconds")
    private Integer estimatedRemainingSeconds;

    @Column(name = "chapter_rate_per_minute")
    private Double chapterRatePerMinute;

    @Column(columnDefinition = "TEXT")
    private String message;

    @Column(name = "error_message", columnDefinition = "TEXT")
    private String errorMessage;

    @Column(name = "worker_id", length = 128)
    private String workerId;

    @Column(name = "used_account_id")
    private Long usedAccountId;

    @Column(name = "used_account_label", length = 64)
    private String usedAccountLabel;

    @Column(name = "used_domain", length = 255)
    private String usedDomain;

    @Column(name = "pause_reason", length = 64)
    private String pauseReason;

    @Column(name = "paused_at")
    private LocalDateTime pausedAt;

    @Column(name = "queue_token", length = 64)
    private String queueToken;

    @Column(name = "cron_expression", length = 128)
    private String cronExpression;

    /** 内容类型：novel / comic（V26）；任务类型枚举保持不变（D11）。 */
    @Column(name = "content_type", length = 16)
    @Builder.Default
    private String contentType = "novel";

    /** 任务来源：UAA_API / MANUAL / FOLLOW / SCHEDULE，用于队列分流与额度计量。 */
    @Column(name = "task_source", length = 24)
    private String taskSource;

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
        PAUSED,
        SUCCESS,
        CANCELLED,
        FAILED
    }

    public enum TaskType {
        CRAWL_LIST,
        CRAWL_DETAIL,
        EXPORT
    }

    public enum ProxyMode {
        /** 直连：HTTP/API 与浏览器都不走任何代理。 */
        NONE,
        /** 跟随站点代理（crawler_site.proxy_id），站点未配置即直连。 */
        SITE_DEFAULT,
        /** 使用任务指定代理，优先级最高。 */
        SELECTED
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
        if (currentArticleChapterNo == null) {
            currentArticleChapterNo = 0;
        }
        if (currentArticleChapterTotal == null) {
            currentArticleChapterTotal = 0;
        }
        if (currentArticleChapterSaved == null) {
            currentArticleChapterSaved = 0;
        }
        if (savedChapterCount == null) {
            savedChapterCount = 0;
        }
        if (insertedChapterCount == null) {
            insertedChapterCount = 0;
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

