package com.synccloud.filesync.dto;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Data
public class NovelArticleSaveRequest {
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
    private String coverHash;
    private String status;
    private Long wordCount;
    /** 肉量百分比（0-100）。 */
    private Double pornRate;
    private String contentText;
    private String contentHtml;
    private String contentMarkdown;
    private String contentHash;
    private Long crawlerTaskId;
    private Map<String, Object> metadata;
    private LocalDateTime sourceUpdatedAt;
    private List<String> tags;
    private List<NovelChapterSaveRequest> chapters;
}
