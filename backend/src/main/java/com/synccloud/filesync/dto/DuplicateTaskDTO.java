package com.synccloud.filesync.dto;

import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import lombok.Builder;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 排重任务DTO
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DuplicateTaskDTO {
    
    private Long id;
    private String taskName;
    private String description;
    
    private List<CloudDirectoryRef> cloudDirectories;
    private String cloudAccountType;
    private String cloudAccountId;
    private String executionMode;
    private String cloudAccountDisplayName;
    private String cloudAccountProvider;
    private List<String> localDirectories;
    private List<String> includeTypes;
    private List<String> includeSuffixes;
    
    private boolean checkByCode;
    private boolean checkBySize;
    private boolean checkByName;
    private String customRegex;

    private boolean fetchFileDetails;

    private boolean scheduleEnabled;
    private String cronExpression;
    
    private String status;
    
    private Integer totalFiles;
    private Integer scannedFiles;
    private Integer duplicateGroups;
    private Integer duplicateFiles;
    
    private LocalDateTime lastRunTime;
    private LocalDateTime nextRunTime;
    private LocalDateTime createdAt;
}
