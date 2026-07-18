package com.synccloud.filesync.entity;

import com.synccloud.filesync.storage.StorageProvider;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Entity
@Table(name = "rate_limit_policy")
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RateLimitPolicy {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "varchar(32)")
    private StorageProvider provider;

    @Column(length = 128)
    private String accountId;

    private Long cloudAccountId;

    private Boolean enabled;

    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "varchar(16)")
    private RateLimitStrategy strategy;

    private Integer waitSeconds;

    private Boolean emailNotify;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    @PrePersist
    public void onCreate() {
        createdAt = LocalDateTime.now();
        updatedAt = createdAt;
        normalizeDefaults();
    }

    @PreUpdate
    public void onUpdate() {
        updatedAt = LocalDateTime.now();
        normalizeDefaults();
    }

    private void normalizeDefaults() {
        if (enabled == null) enabled = true;
        if (strategy == null) strategy = RateLimitStrategy.QUEUE;
        if (waitSeconds == null || waitSeconds <= 0) waitSeconds = 1800;
        if (emailNotify == null) emailNotify = true;
    }
}
