package com.synccloud.filesync.dto;

import lombok.AllArgsConstructor;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@AllArgsConstructor
public class NovelArticleSummaryRowDTO {
    private Long id;
    private String siteCode;
    private String sourceId;
    private String sourceUrl;
    private String forumId;
    private String forumName;
    private String title;
    private String author;
    private String category;
    private String intro;
    private String coverUrl;
    private String status;
    private Long wordCount;
    private LocalDateTime firstSeenAt;
    private LocalDateTime lastCrawledAt;
}
