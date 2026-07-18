package com.synccloud.filesync.entity;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import lombok.Builder;

import java.time.LocalDateTime;

/**
 * 同步任务配置实体
 */
@Data
@Entity
@Table(name = "sync_task")
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SyncTask {
    
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    
    @Column(nullable = false)
    private String taskName;
    
    @Column(nullable = false)
    private String localPath;
    
    @Column(nullable = false)
    private String cloudPath;

    private Long cloudAccountId;
    
    private String cloudAccountType; // CLOUD115, BAIDU_PAN, OBJECT_STORAGE

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, columnDefinition = "varchar(32)")
    @Builder.Default
    private ExecutionMode executionMode = ExecutionMode.SERVER;
    
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private SyncDirection syncDirection;
    
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private SyncFrequency syncFrequency;
    
    private String cronExpression;
    
    private boolean deleteSyncEnabled;
    
    private boolean keepCloudOnLocalDelete;
    
    private boolean enabled;
    
    @Column(columnDefinition = "TEXT")
    private String fileTypeFilter;
    
    @Column(columnDefinition = "TEXT")
    private String customExtensions;

    @Column(columnDefinition = "TEXT")
    private String excludeFileTypeFilter;

    @Column(columnDefinition = "TEXT")
    private String excludeCustomExtensions;
    
    // 多线程下载配置
    @Builder.Default
    private Integer downloadThreads = 2;  // 默认2线程
    
    // 下载方式
    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "varchar(32)")
    @Builder.Default
    private DownloadMode downloadMode = DownloadMode.RECURSIVE_FILES;
    
    // 实时同步：监控本地文件变化，立即触发同步
    @Column(columnDefinition = "boolean default false")
    @Builder.Default
    private Boolean realTimeSync = false;

    // 启用后，同名同大小文件还会继续比对 SHA1；默认只按文件名和大小判断一致。
    @Column(columnDefinition = "boolean default false")
    @Builder.Default
    private Boolean hashCompareEnabled = false;
    
    // 文件大小限制（MB），null表示不限制
    private Long maxFileSize;
    
    // 最小文件大小限制（KB），null表示不限制，用于忽略空文件或极小文件
    private Long minFileSize;
    
    // 上传速度限制（KB/s），null表示不限制
    private Long uploadSpeedLimit;
    
    // 特定文件列表（用逗号分隔），null表示同步目录所有文件
    @Column(columnDefinition = "TEXT")
    private String specificFiles;

    // 通配符包含模式（如 *.mp4, **/video/**）
    @Column(columnDefinition = "TEXT")
    private String includePatterns;

    // 通配符排除模式（如 *.log, **/temp/**）
    @Column(columnDefinition = "TEXT")
    private String excludePatterns;
    
    // 冲突解决策略
    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "varchar(32)")
    @Builder.Default
    private ConflictStrategy conflictStrategy = ConflictStrategy.AUTO_RENAME;
    
    private LocalDateTime lastSyncTime;
    
    private LocalDateTime nextSyncTime;
    
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, columnDefinition = "varchar(32)")
    private TaskStatus status;
    
    private LocalDateTime createdAt;
    
    private LocalDateTime updatedAt;
    
    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
        updatedAt = LocalDateTime.now();
        if (status == null) {
            status = TaskStatus.PENDING;
        }
        if (executionMode == null) {
            executionMode = ExecutionMode.SERVER;
        }
    }
    
    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
    
    public enum SyncDirection {
        UPLOAD_ONLY,      // 仅上传
        DOWNLOAD_ONLY,    // 仅下载
        BIDIRECTIONAL     // 双向同步
    }

    public enum ExecutionMode {
        SERVER,
        CLIENT
    }
    
    public enum SyncFrequency {
        HOURLY,    // 每小时
        DAILY,     // 每天
        WEEKLY,    // 每周
        CUSTOM     // 自定义cron
    }
    
    public enum TaskStatus {
        PENDING,      // 等待中
        RUNNING,      // 运行中
        PAUSED,       // 已暂停
        COMPLETED,    // 已完成
        FAILED,       // 失败
        CANCELLED     // 已取消
    }
    
    /**
     * 下载方式枚举
     */
    public enum DownloadMode {
        FOLDER_PACK,      // 文件夹打包下载（使用pick_code直接下载整个文件夹）
        RECURSIVE_FILES   // 递归下载文件（遍历每个文件单独下载）
    }
    
    // 115分类筛选配置
    @Column(columnDefinition = "boolean default false")
    @Builder.Default
    private Boolean categoryFilterEnabled = false;

    private String categoryCode; // 1文档 2图片 3音乐 4视频 5压缩 6应用 7书籍

    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "varchar(32)")
    private CategoryFilterType categoryFilterType;

    private Long categoryLimitValue;

    @Builder.Default
    private String categorySortField = "user_utime";

    @Column(columnDefinition = "boolean default false")
    @Builder.Default
    private Boolean categorySortAsc = false;

    /**
     * 冲突解决策略枚举
     */
    public enum ConflictStrategy {
        AUTO_RENAME,      // 自动重命名（默认）- 本地文件重命名为"文件名 (冲突副本 时间).ext"，下载云端最新版
        OVERWRITE_CLOUD,  // 覆盖远程 - 强制上传本地文件
        KEEP_CLOUD        // 保留远程 - 丢弃本地修改，下载云端文件
    }

    /**
     * 分类筛选限制类型枚举
     */
    public enum CategoryFilterType {
        COUNT, // 按数量限制
        SIZE   // 按容量限制（GB）
    }
}
