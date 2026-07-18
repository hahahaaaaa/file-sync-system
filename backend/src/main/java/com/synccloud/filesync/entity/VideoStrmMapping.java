package com.synccloud.filesync.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Entity
@Table(name = "video_strm_mapping",
        indexes = {
                @Index(name = "idx_video_strm_mapping_task_file", columnList = "taskId,fileId", unique = true),
                @Index(name = "idx_video_strm_mapping_task_pick", columnList = "taskId,pickCode"),
                @Index(name = "idx_video_strm_mapping_strm_path", columnList = "strmPath")
        })
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class VideoStrmMapping {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long taskId;

    @Column(nullable = false)
    private String fileId;

    private String pickCode;

    private String sha1;

    private String videoName;

    private String videoCid;

    @Column(columnDefinition = "TEXT")
    private String videoRelativePath;

    @Column(nullable = false, length = 768)
    private String strmPath;

    private String lastPlayUrlHash;

    private LocalDateTime lastGeneratedAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, columnDefinition = "varchar(16)")
    @Builder.Default
    private Status status = Status.ACTIVE;

    @Column(columnDefinition = "TEXT")
    private String lastError;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
        updatedAt = LocalDateTime.now();
        if (status == null) status = Status.ACTIVE;
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    public enum Status {
        ACTIVE,
        DELETED,
        FAILED
    }
}
