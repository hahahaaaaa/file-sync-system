package com.synccloud.filesync.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Entity
@Table(name = "conflict_history")
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ConflictHistory {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long syncTaskId;

    private String fileName;

    @Column(length = 2048)
    private String localPath;

    @Column(length = 2048)
    private String cloudPath;

    @Column(length = 128)
    private String cloudFileId;

    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "varchar(32)")
    private FileMetadataCache.ConflictType conflictType;

    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "varchar(32)")
    private ConflictStrategy strategy;

    private Boolean success;

    @Column(length = 2048)
    private String message;

    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
    }

    public enum ConflictStrategy {
        AUTO_RENAME,
        OVERWRITE_CLOUD,
        KEEP_CLOUD
    }
}

