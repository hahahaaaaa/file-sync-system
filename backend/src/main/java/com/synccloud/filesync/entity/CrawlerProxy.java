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
@Table(name = "crawler_proxy", indexes = {
        @Index(name = "idx_crawler_proxy_scope_enabled", columnList = "site_scope,enabled")
})
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CrawlerProxy {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 80)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private ProxyType type;

    @Column(nullable = false, length = 255)
    private String host;

    @Column(nullable = false)
    private Integer port;

    @Column(length = 128)
    private String username;

    @Column(columnDefinition = "TEXT")
    private String encryptedPassword;

    @Column(name = "site_scope", nullable = false, length = 32)
    @Builder.Default
    private String siteScope = "all";

    @Column(nullable = false)
    @Builder.Default
    private Boolean enabled = true;

    @Column(name = "failure_count")
    @Builder.Default
    private Integer failureCount = 0;

    @Column(name = "last_test_at")
    private LocalDateTime lastTestAt;

    @Column(name = "last_test_result", length = 32)
    private String lastTestResult;

    @Column(name = "last_error", columnDefinition = "TEXT")
    private String lastError;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    public enum ProxyType {
        HTTP,
        HTTPS,
        SOCKS5
    }

    @PrePersist
    protected void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        createdAt = now;
        updatedAt = now;
        if (type == null) {
            type = ProxyType.HTTP;
        }
        if (siteScope == null || siteScope.isBlank()) {
            siteScope = "all";
        }
        if (enabled == null) {
            enabled = true;
        }
        if (failureCount == null) {
            failureCount = 0;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
