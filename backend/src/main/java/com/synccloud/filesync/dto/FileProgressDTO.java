package com.synccloud.filesync.dto;

import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import lombok.Builder;

/**
 * 单个文件的下载/上传进度 DTO
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class FileProgressDTO {

    private String fileName;
    private long fileSize;
    private long transferredBytes;
    private double percent;
    private String status; // PENDING / DOWNLOADING / COMPLETED / FAILED
}
