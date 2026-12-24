package com.synccloud.filesync.dto;

import lombok.Data;

/** 内部额度退回请求。 */
@Data
public class CrawlerQuotaReleaseRequest {
    private Long accountId;
    private String attemptId;
}
