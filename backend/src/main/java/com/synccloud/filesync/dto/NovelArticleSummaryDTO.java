package com.synccloud.filesync.dto;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

@Data
@Builder
public class NovelArticleSummaryDTO {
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
    private Double pornRate;
    private List<String> tags;
    private NovelChapterSummaryDTO latestChapter;
    private boolean favorite;
    private LocalDateTime favoritedAt;
    private LocalDateTime firstSeenAt;
    private LocalDateTime lastCrawledAt;
    /** novel / comic；null 视为小说（存量数据）。 */
    private String contentType;
}
