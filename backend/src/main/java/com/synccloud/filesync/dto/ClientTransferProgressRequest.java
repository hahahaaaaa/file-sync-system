package com.synccloud.filesync.dto;

import lombok.Data;

@Data
public class ClientTransferProgressRequest {
    private String transferId;
    private Long taskId;
    private String transferType;
    private String status;
    private String fileName;
    private String localPath;
    private String remotePath;
    private Long totalBytes;
    private Long transferredBytes;
    private Long speedBytesPerSec;
    private String errorMessage;
    private Long completedAt;
}
