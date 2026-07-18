package com.synccloud.filesync.dto;

import com.synccloud.filesync.entity.SyncTask;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import lombok.Builder;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 同步模板DTO
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SyncTemplateDTO {
    private Long id;
    private String templateName;
    private String description;
    private String localPath;
    private String cloudPath;
    private Long cloudAccountId;
    private String cloudAccountType;
    private SyncTask.SyncDirection syncDirection;
    private SyncTask.SyncFrequency syncFrequency;
    private String cronExpression;
    private boolean deleteSyncEnabled;
    private boolean keepCloudOnLocalDelete;
    private List<String> fileTypeFilter;
    private List<String> customExtensions;
    private List<String> excludeFileTypeFilter;
    private List<String> excludeCustomExtensions;
    private List<String> includePatterns;
    private List<String> excludePatterns;
    private Integer downloadThreads;
    private SyncTask.DownloadMode downloadMode;
    private Boolean realTimeSync;
    private Boolean hashCompareEnabled;
    private Long maxFileSize;
    private Long minFileSize;
    private Long uploadSpeedLimit;
    private List<String> specificFiles;
    private SyncTask.ConflictStrategy conflictStrategy;
    private LocalDateTime createdAt;
}
