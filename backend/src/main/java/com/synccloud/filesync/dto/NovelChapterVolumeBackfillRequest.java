package com.synccloud.filesync.dto;

import lombok.Data;

import java.util.List;

/**
 * 分卷元数据回填请求（worker → 后端）。
 *
 * <p>增量采集对「已有正文」的章节会直接跳过，所以存量书永远拿不到 V43 新增的卷字段。
 * worker 在解析目录后把「章节 sourceId + 卷信息」整批发上来，后端只更新元数据、
 * 不动正文，一次 UPDATE 即可。</p>
 */
@Data
public class NovelChapterVolumeBackfillRequest {
    /** 站点 code（uaa / pixiv / …）。 */
    private String siteCode;
    /** 作品在源站的 id。 */
    private String sourceId;
    /** 逐章卷信息；只认 sourceId 匹配到的行。 */
    private List<Item> chapters;

    @Data
    public static class Item {
        /** 章节在源站的 id（novel_chapter.source_id）。 */
        private String sourceId;
        /**
         * 按目录顺序的章号（1..N）。存量书的历史 chapter_no 是从源站 sort 直接取的，
         * 分卷书会出现重号与跳号（《赘婿的荣耀》实测 65 个「第1章」、69 个空号），
         * 这里一并拉直；为空表示不改章号。
         */
        private Integer chapterNo;
        /** 完整目录的源内位置。游客和旧 worker 不上报，不参与重排。 */
        private Integer sourceSeq;
        /** 卷节点 id；为空表示该章无卷信息（不覆盖已有值）。 */
        private String volumeSourceId;
        /** 卷序号（1 起）。 */
        private Integer volumeNo;
        /** 卷名。 */
        private String volumeTitle;
    }
}
