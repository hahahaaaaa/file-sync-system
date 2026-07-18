package com.synccloud.filesync.entity;

import jakarta.persistence.*;
import lombok.Data;
import java.time.LocalDateTime;

@Entity
@Table(name = "qbittorrent_account")
@Data
public class QBittorrentAccount {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false)
    private String serverUrl;

    @Column(nullable = false)
    private String username;

    @Column(nullable = false)
    private String password;

    @Column(nullable = false)
    private Boolean enabled = true;

    private String defaultSavePath;

    private Integer requestDelayMs = 300;

    private Boolean autoProcessExcluded = false;

    private Integer processExcludedIntervalMinutes = 60;

    private LocalDateTime lastProcessExcludedTime;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    @PrePersist
    public void prePersist() {
        if (enabled == null) enabled = true;
        if (requestDelayMs == null) requestDelayMs = 300;
        if (autoProcessExcluded == null) autoProcessExcluded = false;
        if (processExcludedIntervalMinutes == null) processExcludedIntervalMinutes = 60;
        createdAt = LocalDateTime.now();
        updatedAt = LocalDateTime.now();
    }

    @PreUpdate
    public void preUpdate() {
        if (enabled == null) enabled = true;
        if (requestDelayMs == null) requestDelayMs = 300;
        if (autoProcessExcluded == null) autoProcessExcluded = false;
        if (processExcludedIntervalMinutes == null) processExcludedIntervalMinutes = 60;
        updatedAt = LocalDateTime.now();
    }
}
