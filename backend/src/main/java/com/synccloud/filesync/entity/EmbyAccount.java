package com.synccloud.filesync.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Entity
@Table(name = "emby_account")
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class EmbyAccount {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false, length = 1024)
    private String serverUrl;

    @Column(length = 2048)
    private String apiKey;

    @Column(length = 256)
    private String apiKeyEnv;

    private Boolean enabled;

    @Column(length = 32)
    private String status; // ONLINE, OFFLINE

    @Column(length = 1024)
    private String errorMessage;

    private LocalDateTime lastProbeTime;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
        updatedAt = LocalDateTime.now();
        if (enabled == null) enabled = true;
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
        if (enabled == null) enabled = true;
    }
}

