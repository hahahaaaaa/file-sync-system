package com.synccloud.filesync.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 站点类型阈值：失败冷却与 478 配额冷却按 adapter 配置。
 */
@Data
@Entity
@Table(name = "crawler_site_type_config")
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CrawlerSiteTypeConfig {
    @Id
    @Column(length = 64)
    private String adapter;

    @Column(name = "failure_threshold", nullable = false)
    @Builder.Default
    private Integer failureThreshold = 3;

    @Column(name = "cooldown_minutes", nullable = false)
    @Builder.Default
    private Integer cooldownMinutes = 10;

    @Column(name = "quota_cooldown_minutes", nullable = false)
    @Builder.Default
    private Integer quotaCooldownMinutes = 30;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
}
