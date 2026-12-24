package com.synccloud.filesync.dto;

import com.synccloud.filesync.media.MediaObjectResolver;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

@Data
@Builder
public class NovelChapterContentDTO {
    private Long id;
    private Long articleId;
    private String sourceId;
    private String sourceSite;
    private Integer chapterNo;
    private String title;
    private String contentText;
    private String contentHtml;
    private String contentMarkdown;
    private String contentHash;
    private String sourceUrl;
    private Long wordCount;
    private Long contentBytes;
    private Double pornRate;
    private String audioUrl;
    /** 图片章节：按 object key 解析后的图片地址（content_html 清空后阅读页仍能出图）。 */
    private List<MediaObjectResolver.ResolvedImage> images;
    /** READY / PENDING：正文是本次请求按需补齐时，前端据此把目录里的「未缓存」角标就地清掉。 */
    private String contentState;
    /** G36: browser 表示本章经 CloakBrowser 渲染回退，前端切换长等待文案。 */
    private String fallback;
    private boolean contentRulesApplied;
    private String contentRulesVersion;
    private List<String> contentRulesWarnings;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
