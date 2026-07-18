package com.synccloud.filesync.entity;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import lombok.Builder;

import java.time.LocalDateTime;

/**
 * 文件版本历史实体
 */
@Data
@Entity
@Table(name = "file_version", indexes = {
    @Index(name = "idx_file_version_file", columnList = "fileId, source"),
    @Index(name = "idx_file_version_time", columnList = "createdAt DESC")
})
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class FileVersion {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String fileId;

    @Column(nullable = false)
    private String fileName;

    private String filePath;

    @Column(nullable = false)
    private Integer version;

    private Long fileSize;

    private String sha1;

    @Column(nullable = false)
    private String source; // LOCAL or CLOUD

    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
    }
}
