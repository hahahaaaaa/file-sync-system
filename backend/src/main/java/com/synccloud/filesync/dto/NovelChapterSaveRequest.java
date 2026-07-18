package com.synccloud.filesync.dto;

import lombok.Data;

@Data
public class NovelChapterSaveRequest {
    private String sourceId;
    private Integer chapterNo;
    private String title;
    private String contentText;
    private String contentHtml;
    private String contentMarkdown;
    private String contentHash;
    private String sourceUrl;
}
