package com.synccloud.filesync.dto;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Data
@Builder
public class CrawlerSessionBundleInternalDTO {
    private Long id;
    private String siteCode;
    private String profileId;
    private List<String> domainScope;
    private Map<String, Object> payload;
    private String userAgent;
    private String acceptLanguage;
    private String timezone;
    private LocalDateTime expiresAt;
    private LocalDateTime lastSyncedAt;
}
