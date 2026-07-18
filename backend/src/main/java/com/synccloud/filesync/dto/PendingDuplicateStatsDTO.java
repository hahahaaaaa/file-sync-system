package com.synccloud.filesync.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PendingDuplicateStatsDTO {
    private Long taskId;
    private long pendingGroups;
    private long pendingFiles;
}

