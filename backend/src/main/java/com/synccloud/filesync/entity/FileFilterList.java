package com.synccloud.filesync.entity;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import lombok.Builder;

import java.time.LocalDateTime;

/**
 * 黑白名单实体
 */
@Data
@Entity
@Table(name = "file_filter_list")
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class FileFilterList {
    
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    
    @Column(nullable = false)
    private String fileId;
    
    private String pickCode;  // 文件提取码，下载时需要
    
    private String fileName;
    
    private String filePath;
    
    private String baseCode;
    
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ListType listType;

    /**
     * 名单作用域：文件名单（同步/排重）还是采集作品名单。
     *
     * <p>V40 起与采集共用同一张表：采集任务的黑/白名单统一在「全局名单」里维护，
     * 不再每个任务各存一份 {@code options.skipSourceIds}。旧数据一律是 {@link Scope#FILE}。</p>
     */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    @Builder.Default
    private Scope scope = Scope.FILE;

    /** 采集名单的匹配方式；文件名单不使用（恒为 {@link MatchType#ID}）。 */
    @Enumerated(EnumType.STRING)
    @Column(name = "match_type", nullable = false)
    @Builder.Default
    private MatchType matchType = MatchType.ID;

    /** 采集名单的站点 code；为空表示所有站点。文件名单不使用。 */
    private String siteCode;

    /** 采集名单条目是否生效；文件名单恒为 true。 */
    @Column(nullable = false)
    @Builder.Default
    private Boolean enabled = Boolean.TRUE;

    private Long syncTaskId;

    private String reason;

    private LocalDateTime createdAt;
    
    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
    }
    
    public enum ListType {
        WHITELIST,  // 白名单 - 跳过排重检查
        BLACKLIST   // 黑名单 - 排除在同步范围外
    }

    public enum Scope {
        FILE,   // 文件名单（同步 / 排重）
        CRAWL   // 采集作品名单（所有采集任务共用）
    }

    public enum MatchType {
        ID,     // 作品 ID 或完整链接（精确匹配）
        TITLE   // 书名（归一化后精确或包含）
    }
}
