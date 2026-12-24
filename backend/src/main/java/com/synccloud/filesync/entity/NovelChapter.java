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

    /** 展示顺序（§B3.3）：排序用 sequence_no，展示用 chapter_no。 */
    @Column(name = "sequence_no")
    private Integer sequenceNo;

    /** 源站章号；与展示顺序分开保存，避免合并后丢失原始章号。 */
    @Column(name = "source_chapter_no")
    private Integer sourceChapterNo;

    /** 来源站点（uaa/pixiv/…）。与 sourceSeq 一起构成跨源唯一身份；缺失时读取层回退到旧逻辑。 */
    @Column(name = "source_site", length = 32)
    private String sourceSite;

    /** 源内目录序号（1 起）。只由抓取时的目录位置写入，绝不由章号推导。 */
    @Column(name = "source_seq")
    private Integer sourceSeq;

    /** main=正篇 extra=番外/特别篇 collection=多章合集（待切分）。 */
    @Column(name = "chapter_role", length = 16)
    private String chapterRole;

    /** 软合并目标章 id；非空表示本行已被覆盖，读取路径需过滤。 */
    @Column(name = "merged_into_id")
    private Long mergedIntoId;

    /**
     * 分卷信息（V43）。UAA 目录是「卷 → 章节」两层，卷内章号从「第1章」重新开始，
     * 只有带上卷才能正确定位。没有分卷的站点三项为 NULL。
     */
    @Column(name = "volume_source_id", length = 128)
    private String volumeSourceId;

    /** 卷序号，按目录顺序从 1 开始。 */
    @Column(name = "volume_no")
    private Integer volumeNo;

    /** 卷名，如「第四十四卷」。 */
    @Column(name = "volume_title", length = 255)
    private String volumeTitle;

    @Column(nullable = false, length = 512)
    private String title;

    @Column(name = "content_text", columnDefinition = "TEXT")
    private String contentText;

    /**
     * 正文 HTML / Markdown 不再入库（V31 删除 content_html、content_markdown 两列）。
     *
     * <p>保留为瞬态字段只是为了让「保存 → 组装响应」这条链路和既有调用方不用大改：
     * 写入时不会持久化，读取时永远为 null，阅读器按 {@link #contentText} / 分段表渲染。
     * 漫画与插图靠 {@link #imageObjectKeys}，不依赖这两个字段。</p>
     */
    @Transient
    private String contentHtml;

    @Transient
    private String contentMarkdown;

    /** 内容类型：novel / comic（V26，任务类型枚举不变，用本字段区分）。 */
    @Column(name = "content_type", length = 16)
    @Builder.Default
    private String contentType = "novel";

    /** 漫画 / 插图 object key 列表（JSON 数组），PG 只存 key，不存图片本体（D13）。 */
    @Column(name = "image_object_keys", columnDefinition = "TEXT")
    private String imageObjectKeys;

    /** 漫画话 id（与 source_id 并存，便于按话回溯）。 */
    @Column(name = "comic_chapter_id", length = 64)
    private String comicChapterId;

    @Column(name = "content_hash", length = 128)
    private String contentHash;

    @Column(name = "source_url", columnDefinition = "TEXT")
    private String sourceUrl;

    @Column(name = "word_count")
    private Long wordCount;

    /** 肉量百分比（0-100），来自 UAA pornRate。 */
    @Column(name = "porn_rate")
    private Double pornRate;

    @Column(name = "content_bytes")
    private Long contentBytes;

    /** 正文状态：READY（有正文）/ PENDING（仅目录，等阅读时按需补）。 */
    @Column(name = "content_state", nullable = false, length = 16)
    @Builder.Default
    private String contentState = "READY";

    /** G13/G30: 音频书源正文写此列，content_text 留空（V13 迁移新增）。 */
    @Column(name = "audio_url", length = 1024)
    private String audioUrl;

    /** G36: 本次阅读是否走了浏览器渲染回退，仅用于 DTO 透传，不落库。 */
    @Transient
    private String fallback;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    /** 入库前去掉 PostgreSQL 不接受的控制字符（body 里偶发 \u0000）。 */
    private void sanitizeText() {
        title = TextCleaner.clean(title);
        contentText = TextCleaner.clean(contentText);
        contentHtml = TextCleaner.clean(contentHtml);
        contentMarkdown = TextCleaner.clean(contentMarkdown);
        contentHash = TextCleaner.clean(contentHash);
        sourceUrl = TextCleaner.clean(sourceUrl);
        audioUrl = TextCleaner.clean(audioUrl);
    }

    @PrePersist
    protected void onCreate() {
        sanitizeText();
        LocalDateTime now = LocalDateTime.now();
        createdAt = now;
        updatedAt = now;
        if (chapterRole == null || chapterRole.isBlank()) {
            chapterRole = "main";
        }
        // 排序键优先用源内序号：chapter_no 是两源各自的展示章号，直接拿来排序会导致交错。
        if (sequenceNo == null) {
            sequenceNo = sourceSeq != null ? sourceSeq : chapterNo;
        }
        // source_chapter_no 只记录「源站声明的章号」，不再用 chapterNo 兜底（否则永远是拷贝）。
    }

    @PreUpdate
    protected void onUpdate() {
        sanitizeText();
        updatedAt = LocalDateTime.now();
    }
}
