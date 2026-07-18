package com.synccloud.filesync.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class VideoStrmRunSummaryDTO {
    private long durationMs;
    private int scannedCount;
    private int generatedCount;
    private int refreshedCount;
    private int movedCount;
    private int deletedStrmCount;
    private int deletedCloudCount;
    private int failedCount;
    private int skippedCount;
}

