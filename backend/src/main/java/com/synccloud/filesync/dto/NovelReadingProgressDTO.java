package com.synccloud.filesync.dto;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@Builder
public class NovelReadingProgressDTO {
    private Long userId;
    private Long articleId;
    private String articleTitle;
    private String author;
    private String coverUrl;
    private Long chapterId;
    private Integer chapterNo;
    private String chapterTitle;
    private BigDecimal progressPercent;
    private Integer paragraphIndex;
    private Integer paragraphOffset;
    private String contentHash;
    private LocalDateTime lastReadAt;
    private LocalDateTime updatedAt;
    private LocalDateTime finishedAt;
}
