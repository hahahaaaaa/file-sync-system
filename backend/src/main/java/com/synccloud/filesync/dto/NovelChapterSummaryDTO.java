package com.synccloud.filesync.dto;

import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class NovelChapterSummaryDTO {
    private Long id;
    private Long articleId;
    private String sourceId;
    private Integer chapterNo;
    private String title;
    private String contentHash;
    private String sourceUrl;
}
