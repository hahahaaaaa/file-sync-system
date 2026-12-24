package com.synccloud.filesync.dto;

import lombok.Data;

/** 内部额度预留请求（worker 采集/在线阅读共用）。 */
@Data
public class CrawlerQuotaReserveRequest {
    private Long accountId;
    private String attemptId;
    private String siteCode;
    private Long taskId;
}
