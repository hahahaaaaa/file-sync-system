package com.synccloud.filesync.dto;

import lombok.Data;

@Data
public class CrawlerPauseRequest {
    private String reason;
    private String message;
}
