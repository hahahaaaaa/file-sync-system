package com.synccloud.filesync.dto;

import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import lombok.Builder;

/**
 * 重复文件DTO
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DuplicateFileDTO {
    
    private Long id;
    private String fileId;
    private String pickCode;
    private String fileName;
    private String filePath;
    private Long fileSize;
    private String baseCode;
    private String source;
    private String localPath;
    private String uploadTime;
    private boolean recommended;
    private boolean selected;
    private boolean blacklisted;
    private String action;
}
