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
import jakarta.persistence.Transient;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import com.synccloud.filesync.util.TextCleaner;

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

    /**
     * 分段不再保存正文 HTML / Markdown（V32 删除两列），只保留 content_text；
     * 保留瞬态字段仅为兼容既有调用方，读取恒为 null、写入不落库。
     */
    @Transient
    private String contentHtml;

    @Transient
    private String contentMarkdown;

    /** 分段内插图的 object key 列表（JSON 数组），PG 只存 key。 */
    @Column(name = "image_object_keys", columnDefinition = "TEXT")
    private String imageObjectKeys;

    @Column(name = "content_hash", length = 128)
    private String contentHash;

    @Column(name = "word_count")
    private Long wordCount;

    @Column(name = "content_bytes")
    private Long contentBytes;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    /** 入库前去掉 PostgreSQL 不接受的控制字符（body 里偶发 \u0000）。 */
    private void sanitizeText() {
        title = TextCleaner.clean(title);
        contentText = TextCleaner.clean(contentText);
        contentHtml = TextCleaner.clean(contentHtml);
        contentMarkdown = TextCleaner.clean(contentMarkdown);
        contentHash = TextCleaner.clean(contentHash);
    }

    @PrePersist
    protected void onCreate() {
        sanitizeText();
        LocalDateTime now = LocalDateTime.now();
        createdAt = now;
        updatedAt = now;
        if (segmentType == null || segmentType.isBlank()) {
            segmentType = "ARTICLE";
        }
    }

    @PreUpdate
    protected void onUpdate() {
        sanitizeText();
        updatedAt = LocalDateTime.now();
    }
}
