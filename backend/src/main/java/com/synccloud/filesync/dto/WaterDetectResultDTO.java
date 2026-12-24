package com.synccloud.filesync.dto;

import lombok.Builder;
import lombok.Data;

import java.util.List;

/** 灌水检测结果：候选句子 + 扫描统计。 */
@Data
@Builder
public class WaterDetectResultDTO {
    private Long articleId;
    private String articleTitle;
    private int scannedChapters;
    private long scannedChars;
    private int candidateCount;
    private long estimatedRemovedChars;
    private List<Candidate> candidates;

    @Data
    @Builder
    public static class Candidate {
        /** 原句（含原始全角/半角写法），用于展示与生成规则。 */
        private String text;
        /** 归一化后的句子，用于去重。 */
        private String normalized;
        /** 全书出现次数。 */
        private int occurrences;
        /** 出现在多少章里。 */
        private int chapterCount;
        /** 可疑度评分（0-100）。 */
        private int score;
        /** 命中原因，逗号分隔。 */
        private String reason;
        /** 建议规则名。 */
        private String suggestedName;
        /** 是否已被现有替换规则覆盖。 */
        private boolean covered;
    }
}
