package com.synccloud.filesync.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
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
@Table(name = "client_transfer_progress", indexes = {
        @Index(name = "idx_client_transfer_client_updated", columnList = "clientId,updatedAt DESC"),
        @Index(name = "idx_client_transfer_task", columnList = "taskId")
})
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ClientTransferProgress {

    @Id
    @Column(length = 64)
    private String transferId;

    @Column(length = 64)
    private String clientId;

    private Long taskId;

    @Column(length = 32)
    private String transferType;

    @Column(length = 32)
    private String status;

    private String fileName;

    @Column(length = 2048)
    private String localPath;

    @Column(length = 2048)
    private String remotePath;

    private Long totalBytes;

    private Long transferredBytes;

    private Long speedBytesPerSec;

    @Column(length = 2048)
    private String errorMessage;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    private LocalDateTime completedAt;

    @PrePersist
    public void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
    }

    @PreUpdate
    public void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
