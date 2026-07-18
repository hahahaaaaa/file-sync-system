package com.synccloud.filesync.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Entity
@Table(name = "emby_history", indexes = {
        @Index(name = "idx_emby_history_time", columnList = "operationTime"),
        @Index(name = "idx_emby_history_account_time", columnList = "embyAccountId,operationTime"),
        @Index(name = "idx_emby_history_type", columnList = "operationType"),
        @Index(name = "idx_emby_history_status", columnList = "status,operationTime DESC")
})
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class EmbyHistory {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long embyAccountId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, columnDefinition = "varchar(64)")
    private OperationType operationType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, columnDefinition = "varchar(16)")
    private OperationStatus status;

    private String fileName;

    @Column(columnDefinition = "TEXT")
    private String localPath;

    @Column(length = 2048)
    private String errorMessage;

    private LocalDateTime operationTime;

    private Long durationMs;

    private String provider;

    private Long cloudAccountId;

    private String operator;

    @PrePersist
    protected void onCreate() {
        operationTime = LocalDateTime.now();
        if (provider == null || provider.isBlank()) provider = "EMBY";
        if (cloudAccountId == null) cloudAccountId = embyAccountId;
    }

    public enum OperationType {
        EMBY_REFRESH_LIBRARY,
        EMBY_REFRESH_ITEM,
        EMBY_DELETE_ITEM,
        EMBY_SCRAPE_APPLY
    }

    public enum OperationStatus {
        QUEUED,
        RUNNING,
        SUCCESS,
        FAILED,
        SKIPPED
    }
}
