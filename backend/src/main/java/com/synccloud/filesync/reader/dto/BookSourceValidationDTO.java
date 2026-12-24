package com.synccloud.filesync.reader.dto;

import lombok.Data;

import java.util.List;

/** 书源校验：静态规则检查 + 可选在线四阶段探测的结果模型。 */
public final class BookSourceValidationDTO {

    /** 未分组的固定筛选值（避免与「不筛选」的空串混淆）。 */
    public static final String UNGROUPED = "__UNGROUPED__";

    private BookSourceValidationDTO() {
    }

    public record Check(String stage, boolean ok, String message) {
    }

    public record Item(Long id, String name, String group, boolean ok, boolean onlineSkipped,
                       long elapsedMs, List<Check> checks, String message) {
    }

    public record Report(int total, int passed, int failed, int onlineSkipped, boolean online,
                         List<Item> items, String note) {
    }

    /** POST /reader/sources/validate 请求体；ids 为空表示校验全部书源。 */
    @Data
    public static class ValidateRequest {
        private List<Long> ids;
        private String keyword = "测试";
        private boolean online = false;
        /** search = 只跑搜索；full = 搜索/详情/目录/正文四阶段。 */
        private String depth = "search";
    }
}
