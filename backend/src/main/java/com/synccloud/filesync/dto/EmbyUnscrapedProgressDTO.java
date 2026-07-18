package com.synccloud.filesync.dto;

import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import lombok.Builder;
import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class EmbyUnscrapedProgressDTO {
    private String taskId;
    private int scannedCount;
    private int totalEstimate;
    private String currentItemName;
    private String status;
    private double progressPercent;
    private List<EmbyUnscrapedItemVO> results;
}
