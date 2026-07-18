package com.synccloud.filesync.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Data
public class CrawlerSessionBundleUploadRequest {
    @NotBlank(message = "siteCode不能为空")
    private String siteCode;

    @NotBlank(message = "profileId不能为空")
    private String profileId;

    private List<String> domainScope;

    private Map<String, Object> payload;

    private String userAgent;

    private String acceptLanguage;

    private String timezone;

    private LocalDateTime expiresAt;
}
