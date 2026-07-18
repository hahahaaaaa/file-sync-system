package com.synccloud.filesync.dto;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Data
@Builder
public class CrawlerArticleSummaryDTO {
    private boolean exists;
    private String siteCode;
    private String sourceId;
    private String sourceUrl;
    private String title;
    private Long wordCount;
    private String contentHash;
    private boolean hasCoverBase64;
    private List<NovelChapterSummaryDTO> chapters;
    private Map<String, Object> metadata;
    private LocalDateTime updatedAt;
    private LocalDateTime lastCrawledAt;
    private LocalDateTime sourceUpdatedAt;
}
