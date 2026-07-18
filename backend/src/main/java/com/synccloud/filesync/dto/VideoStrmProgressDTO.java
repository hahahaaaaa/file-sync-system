package com.synccloud.filesync.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class VideoStrmProgressDTO {
    private Long taskId;
    private String taskName;
    private String currentFile;
    private int processedFiles;
    private int totalFiles;
    private double progressPercent;
    private String status; // RUNNING, PAUSED, COMPLETED, FAILED
    private String phase; // SCANNING, GENERATING, PROBING, REFRESHING_URL
    private Integer scannedFiles;
    private String errorMessage;
    private VideoStrmRunSummaryDTO summary;

    private Integer probeThreads;
    private Integer refreshThreads;
    private Integer probePlayable;
    private Integer probeUnplayable;
    private Integer refreshOk;
    private Integer refreshFailed;
}
