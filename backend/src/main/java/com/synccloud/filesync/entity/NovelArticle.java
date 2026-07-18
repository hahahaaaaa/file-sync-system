package com.synccloud.filesync.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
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
@Table(name = "novel_article", uniqueConstraints = {
        @UniqueConstraint(name = "uk_novel_article_site_source_id", columnNames = {"site_code", "source_id"}),
        @UniqueConstraint(name = "uk_novel_article_site_source_url", columnNames = {"site_code", "source_url"})
}, indexes = {
        @Index(name = "idx_novel_article_site_crawled", columnList = "site_code,last_crawled_at"),
        @Index(name = "idx_novel_article_author", columnList = "author"),
        @Index(name = "idx_novel_article_category", columnList = "category"),
        @Index(name = "idx_novel_article_forum", columnList = "forum_id")
})
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class NovelArticle {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "site_code", nullable = false, length = 32)
    private String siteCode;

    @Column(name = "source_id", nullable = false, length = 128)
    private String sourceId;

    @Column(name = "source_url", nullable = false, length = 1024)
    private String sourceUrl;

    @Column(name = "forum_id", length = 32)
    private String forumId;

    @Column(name = "forum_name", length = 128)
    private String forumName;

    @Column(nullable = false, length = 512)
    private String title;

    @Column(length = 255)
    private String author;

    @Column(length = 128)
    private String category;

    @Column(columnDefinition = "TEXT")
    private String intro;

    @Column(name = "cover_url", columnDefinition = "TEXT")
    private String coverUrl;

    @Column(name = "cover_base64", columnDefinition = "TEXT")
    private String coverBase64;

    @Column(name = "cover_mime_type", length = 32)
    private String coverMimeType;

    @Column(name = "cover_size_bytes")
    private Long coverSizeBytes;

    @Column(name = "cover_hash", length = 128)
    private String coverHash;

    @Column(length = 64)
    private String status;

    @Column(name = "word_count")
    private Long wordCount;

    @Column(name = "content_text", columnDefinition = "TEXT")
    private String contentText;

    @Column(name = "content_html", columnDefinition = "TEXT")
    private String contentHtml;

    @Column(name = "content_markdown", columnDefinition = "TEXT")
    private String contentMarkdown;

    @Column(name = "content_hash", length = 128)
    private String contentHash;

    @Column(name = "metadata_json", columnDefinition = "TEXT")
    private String metadataJson;

    @Column(name = "first_seen_at")
    private LocalDateTime firstSeenAt;

    @Column(name = "last_crawled_at")
    private LocalDateTime lastCrawledAt;

    @Column(name = "source_updated_at")
    private LocalDateTime sourceUpdatedAt;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        createdAt = now;
        updatedAt = now;
        if (firstSeenAt == null) {
            firstSeenAt = now;
        }
        if (lastCrawledAt == null) {
            lastCrawledAt = now;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
