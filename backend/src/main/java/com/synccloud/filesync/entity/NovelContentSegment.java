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
@Table(name = "novel_content_segment", uniqueConstraints = {
        @UniqueConstraint(name = "uk_novel_segment_article_chapter_no", columnNames = {"article_id", "chapter_id", "segment_no"})
}, indexes = {
        @Index(name = "idx_novel_segment_article_no", columnList = "article_id,segment_no"),
        @Index(name = "idx_novel_segment_chapter_no", columnList = "chapter_id,segment_no")
})
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class NovelContentSegment {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "article_id", nullable = false)
    private Long articleId;

    @Column(name = "chapter_id")
    private Long chapterId;

    @Column(name = "segment_no", nullable = false)
    private Integer segmentNo;

    @Column(name = "segment_type", nullable = false, length = 32)
    private String segmentType;

    @Column(length = 512)
    private String title;

    @Column(name = "content_text", columnDefinition = "TEXT")
    private String contentText;

    @Column(name = "content_html", columnDefinition = "TEXT")
    private String contentHtml;

    @Column(name = "content_markdown", columnDefinition = "TEXT")
    private String contentMarkdown;

    @Column(name = "content_hash", length = 128)
    private String contentHash;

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
        if (segmentType == null || segmentType.isBlank()) {
            segmentType = "ARTICLE";
        }
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
