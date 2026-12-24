package com.synccloud.filesync.dto;

import lombok.Data;

@Data
public class CrawlerUsageReportRequest {
    private String siteCode;
    private Long taskId;
    private Long accountId;
    private String domainUrl;
    private String outcome;
    private String errorCode;
    private String message;
    private Integer viewIdRotations;
}
