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

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@Entity
@Table(name = "novel_reading_progress", uniqueConstraints = {
        @UniqueConstraint(name = "uk_novel_reading_progress_user_article", columnNames = {"user_id", "article_id"})
}, indexes = {
        @Index(name = "idx_novel_reading_progress_user_time", columnList = "user_id,last_read_at"),
        @Index(name = "idx_novel_reading_progress_article", columnList = "article_id")
})
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class NovelReadingProgress {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "article_id", nullable = false)
    private Long articleId;

    @Column(name = "chapter_id", nullable = false)
    private Long chapterId;

    @Column(name = "chapter_no")
    private Integer chapterNo;

    @Column(name = "progress_percent", precision = 5, scale = 2)
    private BigDecimal progressPercent;

    @Column(name = "paragraph_index")
    private Integer paragraphIndex;

    @Column(name = "paragraph_offset")
    private Integer paragraphOffset;

    @Column(name = "content_hash", length = 128)
    private String contentHash;

    @Column(name = "last_read_at")
    private LocalDateTime lastReadAt;

    @Column(name = "finished_at")
    private LocalDateTime finishedAt;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        createdAt = now;
        updatedAt = now;
        if (lastReadAt == null) {
            lastReadAt = now;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
