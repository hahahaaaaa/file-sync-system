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

@Data
@Entity
@Table(name = "crawler_site")
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CrawlerSite {
    @Id
    @Column(length = 32)
    private String code;

    @Column(nullable = false, length = 64)
    private String name;

    @Column(nullable = false, length = 255)
    private String baseUrl;

    /** worker 注册表 key：uaa / sis001 / pixiv / 新类型。 */
    @Column(nullable = false, length = 128)
    private String adapter;

    @Column(nullable = false)
    @Builder.Default
    private Boolean enabled = true;

    /** 站点参数 JSON（列名沿用 selector_config_json，语义为 options）。 */
    @Column(name = "selector_config_json", columnDefinition = "TEXT")
    private String options;

    /** 站点默认 CloakBrowser profile；空表示 {code}-main。 */
    @Column(name = "profile_id", length = 128)
    private String profileId;

    /** 站点默认代理；为空时回退到 crawler_proxy.site_scope 兼容逻辑。 */
    @Column(name = "proxy_id")
    private Long proxyId;

    /** 跨站排重优先级，数值越小越优先（默认 100）。 */
    @Column(name = "dedupe_priority")
    @Builder.Default
    private Integer dedupePriority = 100;

    @Column(length = 255)
    private String remark;

    @Column(name = "last_verified_at")
    private LocalDateTime lastVerifiedAt;

    @Column(name = "last_result", length = 255)
    private String lastResult;

    @Column(name = "last_error", length = 1024)
    private String lastError;

    @Column(name = "deleted_at")
    private LocalDateTime deletedAt;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        createdAt = now;
        updatedAt = now;
        if (enabled == null) {
            enabled = true;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
