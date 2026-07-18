package com.synccloud.filesync.dto;

import lombok.Data;

@Data
public class ClientHistoryRequest {
    private Long taskId;
    private String source;
    private String operationType;
    private String fileName;
    private String localPath;
    private String cloudPath;
    private Long fileSize;
    private String status;
    private String errorMessage;
    private Long durationMs;
    private Long operationTime;
}
