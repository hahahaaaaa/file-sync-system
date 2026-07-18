package com.synccloud.filesync.dto;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

@Data
@Builder
public class NovelArticleDetailDTO {
    private Long id;
    private NovelChapterSummaryDTO latestChapter;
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
    private String coverBase64;
    private String coverMimeType;
    private Long coverSizeBytes;
    private String status;
    private Long wordCount;
    private int chapterCount;
    private String contentText;
    private String contentHtml;
    private String contentMarkdown;
    private String metadataJson;
    private List<String> tags;
    private boolean favorite;
    private LocalDateTime favoritedAt;
    private LocalDateTime firstSeenAt;
    private LocalDateTime lastCrawledAt;
    private LocalDateTime sourceUpdatedAt;
}
