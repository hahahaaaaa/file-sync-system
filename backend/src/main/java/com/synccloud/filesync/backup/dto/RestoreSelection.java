package com.synccloud.filesync.backup.dto;

import java.util.List;
import java.util.Map;

/**
 * 恢复选择（D4 类级 + D5 条目级两级粒度）。
 *
 * <p>优先级：<b>条目 > 规则组 > 类别</b>；未出现的类别默认 {@code SKIP}（不执行任何写入）。
 * 类别 mode 取值：{@code OVERRIDE} / {@code MERGE} / {@code SKIP}。
 */
public record RestoreSelection(Map<String, Category> categories) {

    public static final String MODE_OVERRIDE = "OVERRIDE";
    public static final String MODE_MERGE = "MERGE";
    public static final String MODE_SKIP = "SKIP";

    public static final String ACTION_KEEP = "KEEP";
    public static final String ACTION_OVERRIDE = "OVERRIDE";
    public static final String ACTION_SKIP = "SKIP";

    public static final String CAT_BOOK_SOURCES = "bookSources";
    public static final String CAT_RSS_SOURCES = "rssSources";
    public static final String CAT_SHELF = "shelf";
    public static final String CAT_ENGINE_CONFIG = "engineConfig";
    public static final String CAT_CRAWLER_RULES = "crawlerRules";

    /**
     * @param mode          类别级语义
     * @param groupModes    规则组级语义（仅 crawlerRules 使用）：{@code {REPLACE|TOC|PATTERN -> OVERRIDE|MERGE|SKIP}}
     * @param groupOverrides 显式走独立模式的规则组（兼容前端按组勾选的表达方式）
     * @param itemActions   条目级动作：{@code {group -> {ruleId -> KEEP|OVERRIDE|SKIP}}}
     */
    public record Category(
            String mode,
            Map<String, String> groupModes,
            List<String> groupOverrides,
            Map<String, Map<String, String>> itemActions) {

        public String modeOrDefault() {
            return mode == null || mode.isBlank() ? MODE_SKIP : mode.trim().toUpperCase();
        }

        public String actionOf(String group, String ruleId) {
            if (itemActions == null || group == null || ruleId == null) {
                return null;
            }
            Map<String, String> groupActions = itemActions.get(group);
            if (groupActions == null) {
                return null;
            }
            String action = groupActions.get(ruleId);
            return action == null || action.isBlank() ? null : action.trim().toUpperCase();
        }

        public String modeOfGroup(String group, String fallback) {
            if (groupModes != null && groupModes.get(group) != null && !groupModes.get(group).isBlank()) {
                return groupModes.get(group).trim().toUpperCase();
            }
            if (groupOverrides != null && groupOverrides.contains(group)) {
                return MODE_OVERRIDE;
            }
            return fallback;
        }
    }

    public Category of(String category) {
        if (categories == null) {
            return new Category(MODE_SKIP, null, null, null);
        }
        Category value = categories.get(category);
        return value == null ? new Category(MODE_SKIP, null, null, null) : value;
    }

    public static RestoreSelection allMerge() {
        return new RestoreSelection(Map.of(
                CAT_BOOK_SOURCES, new Category(MODE_MERGE, null, null, null),
                CAT_RSS_SOURCES, new Category(MODE_MERGE, null, null, null),
                CAT_SHELF, new Category(MODE_MERGE, null, null, null),
                CAT_ENGINE_CONFIG, new Category(MODE_MERGE, null, null, null),
                CAT_CRAWLER_RULES, new Category(MODE_MERGE, null, null, null)));
    }
}
