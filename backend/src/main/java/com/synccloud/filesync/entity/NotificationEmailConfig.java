package com.synccloud.filesync.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.time.LocalTime;

@Data
@Entity
@Table(name = "notification_email_config")
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class NotificationEmailConfig {
    @Id
    private Long id;

    private Boolean enabled;

    @Column(length = 256)
    private String smtpHost;

    private Integer smtpPort;

    @Column(length = 512)
    private String smtpUsername;

    @Column(length = 2048)
    private String smtpPassword;

    @Column(length = 256)
    private String smtpPasswordEnv;

    private Boolean sslEnabled;

    private Boolean startTlsEnabled;

    @Column(length = 512)
    private String fromAddress;

    @Column(length = 512)
    private String toAddress;

    private Boolean taskFailureNotifyEnabled;

    private LocalTime notifyStartTime;

    private LocalTime notifyEndTime;

    private Integer notifyIntervalMinutes;

    private LocalDateTime lastNotifyTime;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
        updatedAt = LocalDateTime.now();
        if (enabled == null) enabled = false;
        if (sslEnabled == null) sslEnabled = true;
        if (startTlsEnabled == null) startTlsEnabled = false;
        if (smtpPort == null) smtpPort = 465;
        if (taskFailureNotifyEnabled == null) taskFailureNotifyEnabled = true;
        if (notifyIntervalMinutes == null) notifyIntervalMinutes = 30;
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
        if (enabled == null) enabled = false;
        if (sslEnabled == null) sslEnabled = true;
        if (startTlsEnabled == null) startTlsEnabled = false;
        if (smtpPort == null) smtpPort = 465;
        if (taskFailureNotifyEnabled == null) taskFailureNotifyEnabled = true;
        if (notifyIntervalMinutes == null) notifyIntervalMinutes = 30;
    }
}
