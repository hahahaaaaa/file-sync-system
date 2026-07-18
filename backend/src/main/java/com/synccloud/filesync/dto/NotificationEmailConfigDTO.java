package com.synccloud.filesync.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.time.LocalTime;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class NotificationEmailConfigDTO {
    private Long id;
    private Boolean enabled;

    private String smtpHost;
    private Integer smtpPort;
    private String smtpUsername;
    private String smtpPassword;
    private String smtpPasswordEnv;
    private Boolean sslEnabled;
    private Boolean startTlsEnabled;
    private String fromAddress;
    private String toAddress;

    private Boolean taskFailureNotifyEnabled;

    private LocalTime notifyStartTime;
    private LocalTime notifyEndTime;
    private Integer notifyIntervalMinutes;
    private LocalDateTime lastNotifyTime;

    private Boolean passwordConfigured;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
