package com.synccloud.filesync.dto;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class OfflineDownloadCacheRetryResponse {

    private int submittedCount;

    private int failedCount;

    private List<Long> submittedIds;

    private List<Long> failedIds;

    private JsonNode lastResponse;
}
