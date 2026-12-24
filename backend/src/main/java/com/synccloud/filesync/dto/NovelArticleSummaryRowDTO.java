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
    private Double pornRate;
    private LocalDateTime firstSeenAt;
    private LocalDateTime lastCrawledAt;
    /** novel / comic：小说库要能按内容类型筛选（漫画跑同一套书库链路）。 */
    private String contentType;
}
