package com.synccloud.filesync.dto;

import lombok.Data;

/**
 * 章节手动编辑入参：字段为 null 表示不改。
 * <p>
 * 除了章号/标题，正文（contentText）与来源（sourceUrl / sourceId）也允许人工修正：
 * 老库里常见「正文串章」「来源链接指错」，之前只能重爬，重爬又会覆盖已清洗的正文。
 */
@Data
public class NovelChapterUpdateRequest {
    private Integer chapterNo;
    private String title;
    /** 纯文本正文；传空串表示清空正文（章节会变成未缓存状态）。 */
    private String contentText;
    private String sourceUrl;
    private String sourceId;
}
