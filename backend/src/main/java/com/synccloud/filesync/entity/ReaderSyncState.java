package com.synccloud.filesync.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Entity
@Table(name = "reader_sync_state",
        uniqueConstraints = @UniqueConstraint(name = "uk_reader_sync_article_url",
                columnNames = {"article_id", "reader_base_url"}))
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ReaderSyncState {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "article_id", nullable = false)
    private Long articleId;

    @Column(name = "reader_base_url", nullable = false, length = 512)
    private String readerBaseUrl;

    @Column(name = "book_source_url", length = 512)
    private String bookSourceUrl;

    @Column(name = "book_source_name", length = 128)
    private String bookSourceName;

    @Column(name = "reader_book_url", length = 512)
    private String readerBookUrl;

    @Column(name = "reader_origin", length = 512)
    private String readerOrigin;

    @Column(name = "reader_origin_name", length = 128)
    private String readerOriginName;

    @Column(name = "last_synced_chapter_no")
    private Integer lastSyncedChapterNo;

    @Column(name = "last_synced_content_hash", length = 128)
    private String lastSyncedContentHash;

    @Column(name = "last_synced_chapter_count")
    private Integer lastSyncedChapterCount;

    @Column(name = "pending_chapter_count")
    private Integer pendingChapterCount;

    @Column(name = "manual_triggered_at")
    private LocalDateTime manualTriggeredAt;

    @Column(name = "last_synced_at")
    private LocalDateTime lastSyncedAt;

    @Column(name = "status", nullable = false, length = 32)
    @Builder.Default
    private String status = "NEVER_SYNCED";

    @Column(name = "retry_count")
    @Builder.Default
    private int retryCount = 0;

    @Column(name = "error_message", length = 1024)
    private String errorMessage;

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
