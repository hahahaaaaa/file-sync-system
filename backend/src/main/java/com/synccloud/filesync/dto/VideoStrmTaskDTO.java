package com.synccloud.filesync.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.time.LocalDateTime;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class VideoStrmTaskDTO {
    private Long id;
    private String taskName;
    private Long cloudAccountId;
    private String cloudAccountDisplayName;
    private String cloudAccountProvider;
    private String rootPath;
    private String outputBasePath;
    private Boolean recursive;
    private Integer concurrency;
    private String cronExpression;
    private Boolean enabled;
    private Boolean deleteCloudWhenStrmMissing;
    private Boolean deleteStrmWhenCloudMissing;
    private Boolean deleteLinkEnabled;
    private Boolean realTimeWatchEnabled;
    private Integer urlExpiryHours;
    private Boolean probeEnabled;
    private Integer probeIntervalMinutes;
    private LocalDateTime probeLastRunAt;
    private Boolean embyRefreshEnabled;
    private Long embyAccountId;
    private String embyServerUrl;
    private String embyApiKey;
    private String embyRefreshMode;
    private String embyLibraryIds;
    private String generateMode;
    private String refreshMode;
    private String refreshCronExpression;
    private Integer playbackFailedSeconds;
    private Boolean webhookEnabled;
    private Boolean redirectEnabled;
    private String redirectBaseUrl;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
