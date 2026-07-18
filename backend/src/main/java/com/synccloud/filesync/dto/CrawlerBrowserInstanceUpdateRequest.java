package com.synccloud.filesync.dto;

import lombok.Data;

import java.time.LocalDateTime;

@Data
public class CrawlerBrowserInstanceUpdateRequest {
    private String managerProfileId;
    private String status;
    private String lastCdpUrl;
    private String lastError;
    private Integer recoveryCount;
    private LocalDateTime lastRecoveredAt;
}
