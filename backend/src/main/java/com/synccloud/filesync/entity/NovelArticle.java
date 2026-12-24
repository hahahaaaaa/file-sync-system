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

    /** 内容类型：小说 / 漫画（V26 content_type）。 */
    public static final String CONTENT_NOVEL = "novel";
    public static final String CONTENT_COMIC = "comic";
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

    /** 书的稳定身份：normalize_title + 0x1f + normalize_author；作者为空时为 null（§B3.1）。 */
    @Column(name = "book_key", length = 256)
    private String bookKey;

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

    /** 肉量百分比（0-100），来自 UAA pornRate。 */
    @Column(name = "porn_rate")
    private Double pornRate;

    @Column(name = "content_text", columnDefinition = "TEXT")
    private String contentText;

    /**
     * 整本正文不再保存 HTML / Markdown（V32 删除两列），只保留 content_text；
     * 保留瞬态字段仅为兼容既有调用方，读取恒为 null、写入不落库。
     */
    @Transient
    private String contentHtml;

    @Transient
    private String contentMarkdown;

    /** 内容类型：novel / comic（V26，任务类型枚举不变，用本字段区分）。 */
    @Column(name = "content_type", length = 16)
    @Builder.Default
    private String contentType = "novel";

    /** 封面 object key（图片本体在对象存储，PG 只存 key）。 */
    @Column(name = "cover_object_key", length = 512)
    private String coverObjectKey;

    @Column(name = "content_hash", length = 128)
    private String contentHash;

    @Column(name = "metadata_json", columnDefinition = "TEXT")
    private String metadataJson;

    /** 抓取模式：CRAWL（默认，走采集任务）/ LAZY（在线阅读按需入库）。 */
    @Column(name = "fetch_mode", nullable = false, length = 16)
    @Builder.Default
    private String fetchMode = "CRAWL";

    /** LAZY 书最近一次拉取目录的时间。 */
    @Column(name = "catalog_fetched_at")
    private LocalDateTime catalogFetchedAt;

    @Column(name = "first_seen_at")
    private LocalDateTime firstSeenAt;

    @Column(name = "last_crawled_at")
    private LocalDateTime lastCrawledAt;

    @Column(name = "source_updated_at")
    private LocalDateTime sourceUpdatedAt;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    /** 入库前去掉 PostgreSQL 不接受的控制字符（body 里偶发 \u0000）。 */
    private void sanitizeText() {
        title = TextCleaner.clean(title);
        author = TextCleaner.clean(author);
        intro = TextCleaner.clean(intro);
        category = TextCleaner.clean(category);
        contentText = TextCleaner.clean(contentText);
        forumName = TextCleaner.clean(forumName);
        sourceUrl = TextCleaner.clean(sourceUrl);
        coverUrl = TextCleaner.clean(coverUrl);
    }

    @PrePersist
    protected void onCreate() {
        sanitizeText();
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
        sanitizeText();
        updatedAt = LocalDateTime.now();
    }
}
