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

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 站点账户：UAA 会员模式使用，一个站点可配置多个账号。
 * 密码加密存储，worker 通过内部接口按站点取用。
 */
@Data
@Entity
@org.hibernate.annotations.DynamicUpdate // 会员信息、额度等并发刷新不能用旧快照覆盖 478 待验证标记。
@Table(name = "crawler_site_account", indexes = {
        @Index(name = "idx_crawler_site_account_site_priority", columnList = "site_code, priority, id")
})
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CrawlerSiteAccount {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "site_code", nullable = false, length = 32)
    private String siteCode;

    @Column(length = 64)
    private String label;

    @Column(name = "login_name", length = 128)
    private String loginName;

    @Column(name = "encrypted_password", length = 512)
    private String encryptedPassword;

    @Column(name = "member_chapters")
    private Boolean memberChapters;

    @Column(nullable = false)
    @Builder.Default
    private Integer priority = 100;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    @Builder.Default
    private Status status = Status.ACTIVE;

    @Column(name = "failure_count", nullable = false)
    @Builder.Default
    private Integer failureCount = 0;

    @Column(name = "cooldown_until")
    private LocalDateTime cooldownUntil;

    @Column(name = "last_used_at")
    private LocalDateTime lastUsedAt;

    @Column(name = "last_error_code", length = 32)
    private String lastErrorCode;

    /** 兼容旧数据：迁移进域名池后只读，不再由接口写入。 */
    @Column(name = "base_url", length = 255)
    private String baseUrl;

    /** 兼容旧数据：迁移进域名池后只读，不再由接口写入。 */
    @Column(name = "backup_url", length = 255)
    private String backupUrl;

    @Column(name = "last_verified_at")
    private LocalDateTime lastVerifiedAt;

    @Column(name = "last_result", length = 255)
    private String lastResult;

    @Column(name = "last_error", length = 1024)
    private String lastError;

    /** 每日章节上限；NULL 或 0 表示不限（不限不计数）。 */
    @Column(name = "daily_chapter_limit")
    private Integer dailyChapterLimit;

    @Column(name = "daily_used_chapters", nullable = false)
    @Builder.Default
    private Integer dailyUsedChapters = 0;

    /** 计数所属自然日（crawler.quota.zone）；跨天后第一次 reserve 自动重置。 */
    @Column(name = "daily_usage_date")
    private LocalDate dailyUsageDate;

    /** 额度配置版本：每次改上限 / 冷却分钟自增，用于绕过运行时快照（V27）。 */
    @Column(name = "quota_config_version")
    @Builder.Default
    private Long quotaConfigVersion = 0L;

    /** 会员是否有效（UAA user/info 的 isVip，V35）。 */
    @Column(name = "vip_active")
    private Boolean vipActive;

    /** 会员到期时间（UAA user/info 的 authTime，UTC 已换算为本地时区，V35）。 */
    @Column(name = "vip_expire_at")
    private LocalDateTime vipExpireAt;

    /** 会员档位（UAA vipLevel，仅展示，两接口口径不同不要当套餐用）。 */
    @Column(name = "vip_level")
    private Integer vipLevel;

    /** 身份名（UAA roleNames，如「VIP会员」）。 */
    @Column(name = "vip_role_names", length = 128)
    private String vipRoleNames;

    /** 会员信息最近一次查询时间；null 表示从未查询（V35）。 */
    @Column(name = "vip_checked_at")
    private LocalDateTime vipCheckedAt;

    /**
     * 该账户是否因 478 图形验证码闸门被暂停自动采集（需求 3.1 注）。
     * UAA 的 478 冷却无法自动恢复，必须在账户池里人工提交一次图形验证码；
     * 置 true 后 worker 不再选它，页面「图形验证」列提示待提交。
     */
    @Column(name = "captcha_required")
    private Boolean captchaRequired;

    /** 最近一次撞上 478 的时间（422/478 上报时写入）。 */
    @Column(name = "captcha_required_at")
    private LocalDateTime captchaRequiredAt;

    /** 最近一次人工提交图形验证码的时间；提交成功即清 captchaRequired。 */
    @Column(name = "captcha_verified_at")
    private LocalDateTime captchaVerifiedAt;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    public enum Status {
        ACTIVE,
        COOLING,
        DISABLED
    }

    @PrePersist
    protected void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        createdAt = now;
        updatedAt = now;
        if (label == null || label.isBlank()) {
            label = "默认账号";
        }
        if (priority == null) {
            priority = 100;
        }
        if (status == null) {
            status = Status.ACTIVE;
        }
        if (failureCount == null) {
            failureCount = 0;
        }
        if (dailyUsedChapters == null) {
            dailyUsedChapters = 0;
        }
        if (memberChapters == null) {
            memberChapters = Boolean.TRUE;
        }
        if (captchaRequired == null) {
            captchaRequired = Boolean.FALSE;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
