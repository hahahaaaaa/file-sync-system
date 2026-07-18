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
@Table(name = "novel_crawl_history")
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class NovelCrawlHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(length = 32, nullable = false)
    private String source;

    @Column(name = "operation_type", length = 64, nullable = false)
    private String operationType;

    @Column(length = 32, nullable = false)
    private String status;

    @Column(name = "task_id")
    private Long taskId;

    @Column(name = "article_id")
    private Long articleId;

    @Column(name = "chapter_id")
    private Long chapterId;

    @Column(name = "site_code", length = 32)
    private String siteCode;

    @Column(name = "source_url", length = 1024)
    private String sourceUrl;

    @Column(length = 512)
    private String title;

    @Column(name = "chapter_title", length = 512)
    private String chapterTitle;

    @Column(name = "chapter_no")
    private Integer chapterNo;

    @Column(name = "chapter_count")
    private Integer chapterCount;

    @Column(name = "word_count")
    private Long wordCount;

    @Column(name = "content_hash", length = 128)
    private String contentHash;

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
            source = "NOVEL_CRAWL";
        }
    }
}
