package com.synccloud.filesync.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Cloud115AccountIssueStatusDTO {
    private boolean blocked;
    private String reason;
    private String errorCode;
    private String captchaUrl;
    private LocalDateTime detectedAt;
    private List<String> pausedTasks;
    private List<String> resumedTasks;
}

