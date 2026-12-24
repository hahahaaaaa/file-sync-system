package com.synccloud.filesync.dto;

import lombok.Data;

@Data
public class CrawlerTaskProgressRequest {
    private String phase;
    private Integer progressPercent;
    private Integer totalCount;
    private Integer successCount;
    private Integer failedCount;
    private Integer retryCount;
    private String currentUrl;
    private String currentArticleTitle;
    private Integer currentArticleChapterNo;
    private String currentArticleChapterTitle;
    private Integer currentArticleChapterTotal;
    private Integer currentArticleChapterSaved;
    private Integer savedChapterCount;
    /** 新增章数（真正 INSERT 的行数）；老 worker 不报时为 null（需求 #5）。 */
    private Integer insertedChapterCount;
    private Integer estimatedRemainingSeconds;
    private Double chapterRatePerMinute;
    private String workerId;
    private String message;
}
