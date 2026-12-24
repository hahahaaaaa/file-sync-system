package com.synccloud.filesync.backup.dto;

import java.util.List;
import java.util.Map;

/**
 * 恢复差异预览：只读，不写任何数据。五类分别给出包内条数与去重 / 新增 / 仅本地统计。
 */
public record RestorePreview(
        int packageVersion,
        String format,
        Map<String, CategoryDiff> diffs,
        /** 采集规则条目清单：{REPLACE|TOC|PATTERN -> [{id, name}]}，供条目级勾选。 */
        Map<String, java.util.List<Map<String, String>>> ruleItems,
        List<String> warnings) {

    /**
     * 单类差异。计数字段用于集合类；{@code currentValue/packageValue/changed} 用于引擎配置；
     * {@code groups} 用于采集规则按 REPLACE / TOC / PATTERN 分组的差异。
     */
    public record CategoryDiff(
            Integer inPackage,
            Integer duplicate,
            Integer newToLocal,
            Integer localOnly,
            Integer conflicts,
            String currentValue,
            String packageValue,
            Boolean changed,
            Map<String, CategoryDiff> groups) {

        public static CategoryDiff counts(int inPackage, int duplicate, int newToLocal, int localOnly, int conflicts) {
            return new CategoryDiff(inPackage, duplicate, newToLocal, localOnly, conflicts,
                    null, null, null, null);
        }

        public static CategoryDiff value(String currentValue, String packageValue) {
            boolean changed = !java.util.Objects.equals(currentValue, packageValue);
            return new CategoryDiff(null, null, null, null, null, currentValue, packageValue, changed, null);
        }

        public static CategoryDiff grouped(Map<String, CategoryDiff> groups) {
            int total = groups.values().stream().mapToInt(g -> g.inPackage() == null ? 0 : g.inPackage()).sum();
            return new CategoryDiff(total, null, null, null, null, null, null, null, groups);
        }
    }
}
