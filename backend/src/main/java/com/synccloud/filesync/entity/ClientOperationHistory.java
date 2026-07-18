package com.synccloud.filesync.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Entity
@Table(name = "client_operation_history", indexes = {
        @Index(name = "idx_client_history_client_time", columnList = "clientId,operationTime DESC"),
        @Index(name = "idx_client_history_task_time", columnList = "taskId,operationTime DESC")
})
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ClientOperationHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(length = 64)
    private String clientId;

    private Long taskId;

    @Column(length = 64)
    private String source;

    @Column(length = 64)
    private String operationType;

    private String fileName;

    @Column(length = 2048)
    private String localPath;

    @Column(length = 2048)
    private String cloudPath;

    private Long fileSize;

    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "varchar(32)")
    private Status status;

    @Column(length = 2048)
    private String errorMessage;

    private Long durationMs;

    private LocalDateTime operationTime;

    public enum Status {
        SUCCESS,
        FAILED,
        SKIPPED
    }

    @PrePersist
    public void onCreate() {
        if (operationTime == null) {
            operationTime = LocalDateTime.now();
        }
        if (status == null) {
            status = Status.SUCCESS;
        }
    }
}
