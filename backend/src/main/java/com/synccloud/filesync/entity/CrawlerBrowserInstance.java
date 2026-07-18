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
@Table(name = "crawler_browser_instance", indexes = {
        @Index(name = "idx_crawler_browser_instance_task", columnList = "task_id", unique = true),
        @Index(name = "idx_crawler_browser_instance_status", columnList = "status")
})
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CrawlerBrowserInstance {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "task_id", nullable = false)
    private Long taskId;

    @Column(name = "site_code", nullable = false, length = 32)
    private String siteCode;

    @Column(name = "session_profile_id", length = 128)
    private String sessionProfileId;

    @Column(name = "manager_profile_id", length = 128)
    private String managerProfileId;

    @Column(name = "manager_profile_name", nullable = false, length = 160)
    private String managerProfileName;

    @Column(name = "proxy_id")
    private Long proxyId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    @Builder.Default
    private Status status = Status.CREATED;

    @Column(name = "last_cdp_url", columnDefinition = "TEXT")
    private String lastCdpUrl;

    @Column(name = "last_error", columnDefinition = "TEXT")
    private String lastError;

    @Column(name = "recovery_count")
    @Builder.Default
    private Integer recoveryCount = 0;

    @Column(name = "last_recovered_at")
    private LocalDateTime lastRecoveredAt;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    public enum Status {
        CREATED,
        RECOVERING,
        RUNNING,
        STOPPED,
        DELETING,
        DELETED,
        FAILED
    }

    @PrePersist
    protected void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        createdAt = now;
        updatedAt = now;
        if (status == null) {
            status = Status.CREATED;
        }
        if (recoveryCount == null) {
            recoveryCount = 0;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
