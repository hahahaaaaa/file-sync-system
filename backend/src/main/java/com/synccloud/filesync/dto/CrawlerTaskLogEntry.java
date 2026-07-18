package com.synccloud.filesync.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CrawlerTaskLogEntry {
    private LocalDateTime time;
    private String level;
    private String phase;
    private String message;
    private String currentUrl;
}
