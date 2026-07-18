package com.synccloud.filesync.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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
@Table(name = "reader_connection_config")
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ReaderConnectionConfig {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private boolean enabled;

    @Column(nullable = false, length = 512)
    private String readerBaseUrl;

    @Column(length = 64)
    @Builder.Default
    private String apiPrefix = "/reader3";

    @Column(length = 512)
    private String backendPublicBaseUrl;

    @Column(length = 128)
    @Builder.Default
    private String bookSourceName = "File Sync System 小说书源";

    @Column(length = 32)
    @Builder.Default
    private String bookSourceStatus = "NOT_IMPORTED";

    @Column(length = 32)
    @Builder.Default
    private String authMode = "NONE";

    @Column(length = 128)
    private String username;

    @Column(length = 512)
    private String encryptedPassword;

    @Column(length = 512)
    private String customHeader;

    @Builder.Default
    private boolean autoPushNewNovel = true;

    @Builder.Default
    private boolean autoPushChapterUpdate = true;

    @Builder.Default
    private boolean autoImportBookSource = true;

    @Builder.Default
    private int autoRetryMax = 3;

    @Column(length = 512)
    private String lastTestResult;

    @Column
    private LocalDateTime lastTestedAt;

    @Column
    private String bookSourceVersion;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
        updatedAt = LocalDateTime.now();
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
