package com.synccloud.filesync.dto;

import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import lombok.Builder;

/**
 * 排重进度DTO
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DuplicateProgressDTO {
    
    private Long taskId;
    private int scannedFiles;
    private int totalFiles;
    private int duplicateGroups;
    private int duplicateFiles;
    private double progressPercent;
    private String status;
    private String currentPhase;
    private String currentDirectory;
}
