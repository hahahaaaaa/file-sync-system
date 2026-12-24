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
    private Double pornRate;
    /** CRAWL / LAZY：在线阅读按需入库的书为 LAZY。 */
    private String fetchMode;
    /** LAZY 书最近一次拉目录的时间；阅读器据此决定是否实时刷新目录。 */
    private LocalDateTime catalogFetchedAt;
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
