package com.synccloud.filesync.dto;

import lombok.Data;

import java.util.List;

@Data
public class NovelChapterSaveRequest {
    private String sourceId;
    private Integer chapterNo;
    /** 来源站点；worker 上报，缺省时后端按 sourceId 形态推断。 */
    private String sourceSite;
    /** 源内目录序号（1 起）；worker 上报，缺省时后端按「已有最大值 +1」兜底。 */
    private Integer sourceSeq;
    /** main / extra / collection；缺省 main。 */
    private String chapterRole;
    /** 分卷：卷节点在源站的 id（UAA type=2）；无分卷为空。 */
    private String volumeSourceId;
    /** 分卷序号，按目录顺序从 1 开始；无分卷为空。 */
    private Integer volumeNo;
    /** 卷名，如「第四十四卷」；无分卷为空。 */
    private String volumeTitle;
    private String title;
    private String contentText;
    private String contentHtml;
    private String contentMarkdown;
    private String contentHash;
    private String sourceUrl;
    /** 肉量百分比（0-100）。 */
    private Double pornRate;
    /** novel / comic；comic 时正文是 images，contentText/HTML 为空。 */
    private String contentType;
    /** 漫画页或小说插图，order 从 1 起，按正文占位符顺序写入 image_object_keys。 */
    private List<NovelChapterImagePayload> images;
}
