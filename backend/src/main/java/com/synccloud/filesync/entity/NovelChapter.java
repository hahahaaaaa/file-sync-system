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
@Table(name = "novel_chapter", uniqueConstraints = {
        @UniqueConstraint(name = "uk_novel_chapter_article_source", columnNames = {"article_id", "source_id"})
}, indexes = {
        @Index(name = "idx_novel_chapter_article_no", columnList = "article_id,chapter_no"),
        @Index(name = "idx_novel_chapter_article_hash", columnList = "article_id,content_hash")
})
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class NovelChapter {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "article_id", nullable = false)
    private Long articleId;

    @Column(name = "source_id", length = 128)
    private String sourceId;

    @Column(name = "chapter_no", nullable = false)
    private Integer chapterNo;

    @Column(nullable = false, length = 512)
    private String title;

    @Column(name = "content_text", columnDefinition = "TEXT")
    private String contentText;

    @Column(name = "content_html", columnDefinition = "TEXT")
    private String contentHtml;

    @Column(name = "content_markdown", columnDefinition = "TEXT")
    private String contentMarkdown;

    @Column(name = "content_hash", length = 128)
    private String contentHash;

    @Column(name = "source_url", columnDefinition = "TEXT")
    private String sourceUrl;

    @Column(name = "word_count")
    private Long wordCount;

    @Column(name = "content_bytes")
    private Long contentBytes;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
