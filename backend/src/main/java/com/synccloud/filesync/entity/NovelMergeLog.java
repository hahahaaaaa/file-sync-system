package com.synccloud.filesync.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 合并审计日志（§B4.3 阶段 0）。只记录元数据，不含正文，不能用于恢复被删除的内容。
 */
@Data
@Entity
@Table(name = "novel_merge_log", indexes = {
        @Index(name = "idx_novel_merge_log_book_key", columnList = "book_key"),
        @Index(name = "idx_novel_merge_log_canonical", columnList = "canonical_id")
})
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class NovelMergeLog {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "book_key", length = 256)
    private String bookKey;

    @Column(name = "canonical_id", nullable = false)
    private Long canonicalId;

    @Column(name = "merged_id", nullable = false)
    private Long mergedId;

    @Column(name = "merged_site_code", length = 32)
    private String mergedSiteCode;

    @Column(name = "merged_source_id", length = 128)
    private String mergedSourceId;

    /** MERGE / DROP_SYNOPSIS / SKIP_L4。 */
    @Column(nullable = false, length = 32)
    private String action;

    @Column(name = "chapters_moved")
    private Integer chaptersMoved;

    @Column(name = "chapters_replaced")
    private Integer chaptersReplaced;

    @Column(name = "chapters_dropped")
    private Integer chaptersDropped;

    @Column(columnDefinition = "TEXT")
    private String detail;

    @Column(name = "created_at")
    private LocalDateTime createdAt;
}
