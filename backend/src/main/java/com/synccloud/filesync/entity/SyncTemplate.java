package com.synccloud.filesync.entity;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import lombok.Builder;

import java.time.LocalDateTime;

/**
 * 同步模板实体
 */
@Data
@Entity
@Table(name = "sync_template")
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SyncTemplate {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String templateName;

    private String description;

    @Column(nullable = false)
    private String localPath;

    @Column(nullable = false)
    private String cloudPath;

    private Long cloudAccountId;

    private String cloudAccountType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private SyncTask.SyncDirection syncDirection;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private SyncTask.SyncFrequency syncFrequency;

    private String cronExpression;

    private boolean deleteSyncEnabled;

    private boolean keepCloudOnLocalDelete;

    @Column(columnDefinition = "TEXT")
    private String fileTypeFilter;

    @Column(columnDefinition = "TEXT")
    private String customExtensions;

    @Column(columnDefinition = "TEXT")
    private String excludeFileTypeFilter;

    @Column(columnDefinition = "TEXT")
    private String excludeCustomExtensions;

    @Column(columnDefinition = "TEXT")
    private String includePatterns;

    @Column(columnDefinition = "TEXT")
    private String excludePatterns;

    @Builder.Default
    private Integer downloadThreads = 2;

    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "varchar(32)")
    @Builder.Default
    private SyncTask.DownloadMode downloadMode = SyncTask.DownloadMode.RECURSIVE_FILES;

    @Column(columnDefinition = "boolean default false")
    @Builder.Default
    private Boolean realTimeSync = false;

    @Column(columnDefinition = "boolean default false")
    @Builder.Default
    private Boolean hashCompareEnabled = false;

    private Long maxFileSize;

    private Long minFileSize;

    private Long uploadSpeedLimit;

    @Column(columnDefinition = "TEXT")
    private String specificFiles;

    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "varchar(32)")
    @Builder.Default
    private SyncTask.ConflictStrategy conflictStrategy = SyncTask.ConflictStrategy.AUTO_RENAME;

    // 115分类筛选配置
    @Column(columnDefinition = "boolean default false")
    @Builder.Default
    private Boolean categoryFilterEnabled = false;

    private String categoryCode;

    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "varchar(32)")
    private SyncTask.CategoryFilterType categoryFilterType;

    private Long categoryLimitValue;

    @Builder.Default
    private String categorySortField = "user_utime";

    @Column(columnDefinition = "boolean default false")
    @Builder.Default
    private Boolean categorySortAsc = false;

    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
    }
}
