package com.synccloud.filesync.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 备份执行记录：手动与周期共用，供页面展示最近执行时间 / 结果 / 包体大小 / 失败原因。
 */
@Data
@Entity
@Table(name = "backup_record")
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class BackupRecord {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "account_ref", length = 128)
    private String accountRef;

    @Column(length = 32)
    private String provider;

    @Column(name = "remote_key", length = 1024)
    private String remoteKey;

    @Column(name = "size_bytes")
    private Long sizeBytes;

    @Column(name = "content_hash", length = 128)
    private String contentHash;

    @Column(name = "package_version")
    private Integer packageVersion;

    @Column(length = 32)
    private String category;

    @Column(name = "trigger_type", nullable = false, length = 16)
    @Builder.Default
    private String triggerType = "MANUAL";

    @Column(nullable = false, length = 16)
    private String status;

    @Column(name = "error_message", length = 1024)
    private String errorMessage;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) createdAt = LocalDateTime.now();
    }
}
