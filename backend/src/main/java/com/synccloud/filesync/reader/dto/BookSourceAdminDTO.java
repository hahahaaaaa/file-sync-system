package com.synccloud.filesync.reader.dto;

import lombok.Data;

import java.util.List;

/** 书源分组 / 删除操作的请求与结果模型。 */
public final class BookSourceAdminDTO {

    private BookSourceAdminDTO() {
    }

    /** name 为 BookSourceValidationDTO.UNGROUPED 时代表未分组书源。 */
    public record Group(String name, String label, long total, long enabledForReader, long errorCount) {
    }

    public record Skipped(Long id, String name, String reason) {
    }

    public record DeleteReport(int requested, int deleted, int shelfRowsRemoved,
                               List<Skipped> skipped, String note) {
    }

    public record GroupDeleteReport(List<String> names, String mode, int matched, int deleted,
                                    int detached, int shelfRowsRemoved, List<Skipped> skipped,
                                    String note) {
    }

    @Data
    public static class DeleteRequest {
        private List<Long> ids;
        /** true 时清理书架引用并强制删除；false 时跳过被引用书源。 */
        private boolean force = false;
    }

    @Data
    public static class GroupDeleteRequest {
        private List<String> names;
        /** all = 删除分组及其书源；detach = 只清空分组标记、保留书源。 */
        private String mode = "all";
        private boolean force = false;
    }

    /** 单条书源编辑请求；null 表示「保持原值」，空串表示「清空」。不接受 bookSourceUrl 修改。 */
    @Data
    public static class UpdateRequest {
        private String name;
        private String bookSourceGroup;
        private String bookSourceType;
        private Boolean enabled;
        /** 已废弃的灰度开关，保留只为兼容旧请求体；服务端一律忽略，启用状态只认 enabled。 */
        private Boolean enabledForReader;
        private String searchUrl;
        private String exploreUrl;
        private String ruleSearch;
        private String ruleBookInfo;
        private String ruleToc;
        private String ruleContent;
        private String header;
        private String loginUrl;
        private String bookUrlPattern;
        private String concurrentRate;
        /** 原始规则 JSON；引擎实际读这个字段，改它即生效。 */
        private String ruleJson;
    }
}
