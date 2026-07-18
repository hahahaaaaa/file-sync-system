package com.synccloud.filesync.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 115 云下载提交失败后的链接缓存。
 */
@Data
@Entity
@Table(name = "offline_download_cache", indexes = {
        @Index(name = "idx_offline_download_cache_status", columnList = "status"),
        @Index(name = "idx_offline_download_cache_updated", columnList = "updatedTime DESC"),
        @Index(name = "idx_offline_download_cache_wp_path", columnList = "wpPathId")
})
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class OfflineDownloadCache {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(columnDefinition = "TEXT", nullable = false)
    private String url;

    @Column(length = 128)
    private String wpPathId;

    @Column(length = 1024)
    private String savePath;

    private Long cloudAccountId;

    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "varchar(32)")
    private CacheStatus status;

    private Integer retryCount;

    @Column(length = 2048)
    private String lastError;

    @Column(columnDefinition = "TEXT")
    private String lastResponse;

    private LocalDateTime createdTime;

    private LocalDateTime updatedTime;

    private LocalDateTime lastAttemptTime;

    private LocalDateTime submittedTime;

    @PrePersist
    protected void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        createdTime = now;
        updatedTime = now;
        if (status == null) {
            status = CacheStatus.PENDING;
        }
        if (retryCount == null) {
            retryCount = 0;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        updatedTime = LocalDateTime.now();
    }

    public enum CacheStatus {
        PENDING,
        FAILED,
        SUBMITTED,
        CANCELLED
    }
}
