package com.synccloud.filesync.dto;

import lombok.Data;

/**
 * 灌水检测请求（小说采集 → 灌水检测 tab）。
 * articleId 与 text 二选一：按书检测时传 articleId，手工粘贴时传 text。
 */
@Data
public class WaterDetectRequest {
    private Long articleId;
    private String text;
    /** 最多扫描多少章（默认 60，按章号均匀抽样，避免整本 400 万字全量扫）。 */
    private Integer maxChapters = 60;
    /** 候选句最短长度（默认 6 个字）。 */
    private Integer minLength = 6;
    /** 返回候选上限（默认 50）。 */
    private Integer top = 50;
    /** 是否跳过已被现有替换规则覆盖的句子（默认 true）。 */
    private Boolean skipCovered = true;
}
