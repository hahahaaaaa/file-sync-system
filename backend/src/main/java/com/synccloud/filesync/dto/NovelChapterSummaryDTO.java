package com.synccloud.filesync.dto;

import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class NovelChapterSummaryDTO {
    private Long id;
    private Long articleId;
    private String sourceId;
    private Integer chapterNo;
    private String title;
    private String contentHash;
    private String sourceUrl;
    private Double pornRate;
    /** READY / PENDING：在线阅读按需入库时前端据此显示「未缓存」角标。 */
    private String contentState;
    /** 来源站点：合并后的书里目录按来源分组展示（需求 #10）。 */
    private String sourceSite;
    /** 分卷：卷节点 id / 卷序号（1 起）/ 卷名；无分卷时为空，目录整本平铺（V43）。 */
    private String volumeSourceId;
    private Integer volumeNo;
    private String volumeTitle;
}
