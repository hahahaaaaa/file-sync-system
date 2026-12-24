package com.synccloud.filesync.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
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
 * 作品级追更标记：仅书库已入库作品（小说 / 漫画），一部作品一条记录。
 */
@Data
@Entity
@Table(name = "follow_subscription")
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class FollowSubscription {
    public static final String CONTENT_NOVEL = "novel";
    public static final String CONTENT_COMIC = "comic";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "article_id", nullable = false)
    private Long articleId;

    @Column(name = "content_type", nullable = false, length = 16)
    @Builder.Default
    private String contentType = CONTENT_NOVEL;

    @Column(nullable = false)
    @Builder.Default
    private Boolean enabled = Boolean.TRUE;

    @Column(nullable = false)
    @Builder.Default
    private Boolean paused = Boolean.FALSE;

    /** 单本周期覆盖（cron），为空时用全局默认周期。 */
    @Column(name = "cron_override", length = 64)
    private String cronOverride;

    @Column(name = "last_checked_at")
    private LocalDateTime lastCheckedAt;

    @Column(name = "last_catalog_hash", length = 128)
    private String lastCatalogHash;

    @Column(name = "last_cursor_source_id", length = 128)
    private String lastCursorSourceId;

    @Column(name = "last_updated_at")
    private LocalDateTime lastUpdatedAt;

    @Column(name = "last_failure_reason", length = 1024)
    private String lastFailureReason;

    @Column(name = "retry_count", nullable = false)
    @Builder.Default
    private Integer retryCount = 0;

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
