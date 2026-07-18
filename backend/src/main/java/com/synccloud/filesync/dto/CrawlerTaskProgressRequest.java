package com.synccloud.filesync.dto;

import lombok.Data;

@Data
public class CrawlerTaskProgressRequest {
    private String phase;
    private Integer progressPercent;
    private Integer totalCount;
    private Integer successCount;
    private Integer failedCount;
    private Integer retryCount;
    private String currentUrl;
    private String workerId;
    private String message;
}
