package com.synccloud.filesync.dto;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

@Data
@Builder
public class NovelChapterContentDTO {
    private Long id;
    private Long articleId;
    private String sourceId;
    private Integer chapterNo;
    private String title;
    private String contentText;
    private String contentHtml;
    private String contentMarkdown;
    private String contentHash;
    private String sourceUrl;
    private Long wordCount;
    private Long contentBytes;
    private boolean contentRulesApplied;
    private String contentRulesVersion;
    private List<String> contentRulesWarnings;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
