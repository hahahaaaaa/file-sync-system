package com.synccloud.filesync.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Entity
@Table(name = "video_strm_history",
        indexes = {
                @Index(name = "idx_video_strm_history_task_time", columnList = "taskId,operationTime"),
                @Index(name = "idx_video_strm_history_type", columnList = "operationType"),
                @Index(name = "idx_video_strm_time", columnList = "operationTime DESC")
        })
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class VideoStrmHistory {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long taskId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, columnDefinition = "varchar(32)")
    private OperationType operationType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, columnDefinition = "varchar(16)")
    private OperationStatus status;

    private String fileName;

    @Column(columnDefinition = "TEXT")
    private String localPath;

    @Column(columnDefinition = "TEXT")
    private String cloudPath;

    private Long fileSize;

    @Column(columnDefinition = "TEXT")
    private String errorMessage;

    private LocalDateTime operationTime;

    private Long durationMs;

    private String provider;

    private Long cloudAccountId;

    private String sha1;

    private String operator;

    @PrePersist
    protected void onCreate() {
        operationTime = LocalDateTime.now();
    }

    public enum OperationType {
        SCAN,
        GENERATE,
        REFRESH_URL,
        PROBE,
        ACCOUNT_ISSUE_PAUSE,
        DELETE_STRM,
        DELETE_CLOUD,
        MOVE_STRM,
        RENAME_STRM,
        EMBY_REFRESH
    }

    public enum OperationStatus {
        SUCCESS,
        FAILED,
        SKIPPED
    }
}
