package com.synccloud.filesync.entity;

import com.synccloud.filesync.storage.StorageAccount;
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
@Table(name = "cloud_account")
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CloudAccount implements StorageAccount {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String name;

    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "varchar(32)")
    private StorageProvider provider;

    private Boolean enabled;

    private String endpoint;

    private String region;

    private String bucket;

    private String prefix;

    private String accessKeyId;

    @Column(length = 2048)
    private String accessKeySecret;

    private String accessKeySecretEnv;

    @Column(length = 2048)
    private String sessionToken;

    private String sessionTokenEnv;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    @PrePersist
    public void onCreate() {
        createdAt = LocalDateTime.now();
        updatedAt = createdAt;
        if (enabled == null) enabled = true;
        if (prefix == null) prefix = "";
    }

    @PreUpdate
    public void onUpdate() {
        updatedAt = LocalDateTime.now();
        if (enabled == null) enabled = true;
        if (prefix == null) prefix = "";
    }
}

