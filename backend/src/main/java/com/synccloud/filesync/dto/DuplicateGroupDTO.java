package com.synccloud.filesync.dto;

import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import lombok.Builder;

import java.util.List;

/**
 * 重复文件组DTO
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DuplicateGroupDTO {
    
    private Long id;
    private String groupKey;
    private String duplicateType;
    private String baseCode;
    private Long fileSize;
    private int fileCount;
    private String status;
    private String recommendedKeepFileId;
    private boolean hasBlacklistedFile;
    private List<DuplicateFileDTO> files;
}
