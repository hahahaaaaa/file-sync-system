package com.synccloud.filesync.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 章节编辑页（小说库 → 编辑目录）使用的章节行。
 * <p>
 * 比列表用的 {@link NovelChapterSummaryDTO} 多了正文长度与排序字段：
 * 编辑页要按 sequence_no 展示、要按正文长度判断是否值得拆分，
 * 但不需要把 content_text 大字段带出来，所以用 {@code length()} 投影。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class NovelChapterAdminDTO {
    private Long id;
    private Integer chapterNo;
    private Integer sequenceNo;
    private Integer sourceChapterNo;
    private String title;
    private String contentState;
    private Long wordCount;
    /** 正文字符数，仅用于编辑页展示「是否可拆分」，不返回正文。 */
    private Integer contentLength;
    private String sourceUrl;
    private String sourceId;
}
