package com.synccloud.filesync.dto;

import lombok.Data;

@Data
public class NovelRecrawlRequest {
    private String browserProfileId;
    private Boolean cdpRecoveryEnabled;
    private Integer cdpRecoveryMaxAttempts;
    private Integer cdpRecoveryRestartWaitSeconds;
    private Integer cdpRecoveryBackoffSeconds;
}
