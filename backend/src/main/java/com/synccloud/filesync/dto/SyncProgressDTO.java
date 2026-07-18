package com.synccloud.filesync.dto;

import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import lombok.Builder;

/**
 * 同步进度DTO
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SyncProgressDTO {
    
    private Long taskId;
    private String taskName;
    private String currentFile;
    private int processedFiles;
    private int totalFiles;
    private double progressPercent;
    private long transferSpeed;
    private long totalBytes;         // 总文件大小（字节）
    private long transferredBytes;   // 已传输字节数
    private String estimatedTime;
    private String status;
    private String phase; // SCANNING, FETCHING_DETAILS, UPLOADING, DOWNLOADING, DELETING
    
    // 文件详情获取进度
    private int fetchedDetails;
    private int totalToFetch;
    private String fetchPhase; // 当前获取阶段说明
    
    // 并行下载进度
    private int activeDownloads;    // 当前正在下载的数量
    private int downloadThreads;    // 配置的线程数

    // 分类轮换删除进度
    private Integer deletedFiles;
    private Long deletedBytes;

    // 单个文件下载/上传进度列表
    private java.util.List<FileProgressDTO> fileProgresses;
}
