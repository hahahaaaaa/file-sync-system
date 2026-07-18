package com.synccloud.filesync.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.time.LocalTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AlertConfigDTO {
    private String type;
    private Long id;
    private String name;
    private Boolean enabled;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    
    private String webhookUrl;
    private String secret;
    private String robotType;
    private LocalTime notifyStartTime;
    private LocalTime notifyEndTime;
    private Integer notifyIntervalMinutes;
    private LocalDateTime lastNotifyTime;
    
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
    
    private String hosts;
    private String apiKey;
    private String username;
    private String password;
    private Boolean verifyCerts;
    private Integer timeout;
    private Integer maxRetries;
    private Boolean retryOnTimeout;
    private String indexPrefix;
    private Integer bufferSize;
    private Integer flushIntervalSeconds;

    public static final String TYPE_EMAIL = "EMAIL";
    public static final String TYPE_ROBOT = "ROBOT";
    public static final String TYPE_ELASTICSEARCH = "ELASTICSEARCH";
}
