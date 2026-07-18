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

@Data
@Entity
@Table(name = "reader_sync_history")
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ReaderSyncHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(length = 32, nullable = false)
    private String source;

    @Column(name = "operation_type", length = 64, nullable = false)
    private String operationType;

    @Column(length = 32, nullable = false)
    private String status;

    @Column(name = "article_id")
    private Long articleId;

    @Column(name = "reader_base_url", length = 512)
    private String readerBaseUrl;

    @Column(name = "reader_book_url", length = 512)
    private String readerBookUrl;

    @Column(length = 512)
    private String title;

    @Column(name = "changed_chapter_count")
    private Integer changedChapterCount;

    @Column(name = "changed_chapter_range", length = 256)
    private String changedChapterRange;

    @Column(name = "trigger_type", length = 32)
    private String triggerType;

    @Column(name = "request_id", length = 128)
    private String requestId;

    @Column(name = "error_message", length = 2048)
    private String errorMessage;

    @Column(name = "operation_time", nullable = false)
    private LocalDateTime operationTime;

    @PrePersist
    protected void onCreate() {
        if (operationTime == null) {
            operationTime = LocalDateTime.now();
        }
        if (source == null) {
            source = "READER_SYNC";
        }
    }
}
