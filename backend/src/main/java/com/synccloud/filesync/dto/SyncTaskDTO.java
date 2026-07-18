package com.synccloud.filesync.dto;

import com.synccloud.filesync.entity.SyncTask;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import lombok.Builder;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 同步任务DTO
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SyncTaskDTO {
    
    private Long id;
    
    @NotBlank(message = "任务名称不能为空")
    private String taskName;
    
    @NotBlank(message = "本地路径不能为空")
    private String localPath;
    
    @NotBlank(message = "云端路径不能为空")
    private String cloudPath;

    private Long cloudAccountId;
    private String cloudAccountType;
    private SyncTask.ExecutionMode executionMode;
    
    @NotNull(message = "同步方向不能为空")
    private SyncTask.SyncDirection syncDirection;
    
    @NotNull(message = "同步频率不能为空")
    private SyncTask.SyncFrequency syncFrequency;
    
    private String cronExpression;
    
    private boolean deleteSyncEnabled;
    
    private boolean keepCloudOnLocalDelete;
    
    private boolean enabled;
    
    private List<String> fileTypeFilter;
    
    private List<String> customExtensions;

    private List<String> excludeFileTypeFilter;

    private List<String> excludeCustomExtensions;
    
    @Builder.Default
    private Integer downloadThreads = 2;  // 多线程下载数
    
    @Builder.Default
    private SyncTask.DownloadMode downloadMode = SyncTask.DownloadMode.RECURSIVE_FILES;  // 下载方式
    
    @Builder.Default
    private boolean realTimeSync = false;  // 实时同步开关

    @Builder.Default
    private SyncTask.ConflictStrategy conflictStrategy = SyncTask.ConflictStrategy.AUTO_RENAME;  // 冲突处理策略

    @Builder.Default
    private Boolean hashCompareEnabled = false;  // 是否启用 SHA1 校验，默认按文件名+大小判断
    
    private Long maxFileSize;  // 最大文件大小限制（MB），null表示不限制
    
    private Long minFileSize;  // 最小文件大小限制（KB），null表示不限制
    
    private Long uploadSpeedLimit;  // 上传速度限制（KB/s），null表示不限制
    
    private List<String> specificFiles;  // 特定文件列表，null表示同步目录所有文件

    private List<String> includePatterns;  // 通配符包含模式

    private List<String> excludePatterns;  // 通配符排除模式

    // 115分类筛选配置
    @Builder.Default
    private Boolean categoryFilterEnabled = false;

    private String categoryCode;

    private SyncTask.CategoryFilterType categoryFilterType;

    private Long categoryLimitValue;

    @Builder.Default
    private String categorySortField = "user_utime";

    @Builder.Default
    private Boolean categorySortAsc = false;

    private LocalDateTime lastSyncTime;

    private LocalDateTime nextSyncTime;

    private SyncTask.TaskStatus status;
}
