package com.synccloud.filesync.backup;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.backup.dto.RestorePreview;
import com.synccloud.filesync.backup.dto.RestoreSelection;
import com.synccloud.filesync.reader.service.BookSourceImportService;
import com.synccloud.filesync.service.CrawlerRuleService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 备份恢复计划器：把「备份包 + 用户勾选」翻译成实际写入动作。
 *
 * <p>两条硬约束：
 * <ul>
 *   <li>预览阶段<b>只读</b>，不写任何数据；</li>
 *   <li>未勾选的类别默认 {@code SKIP}，单条失败只记 {@code warnings}，不中断整包。</li>
 * </ul>
 * 优先级：条目级动作 &gt; 规则组级模式 &gt; 类别级模式（D5）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BackupRestorePlanner {

    private static final List<String> RULE_GROUPS = List.of("REPLACE", "TOC", "PATTERN");

    private final JdbcTemplate jdbcTemplate;
    private final BookSourceImportService bookSourceImportService;
    private final CrawlerRuleService crawlerRuleService;
    private final ObjectMapper objectMapper;

    // ------------------------------------------------------------------ 预览

    public RestorePreview preview(JsonNode root, int packageVersion, String format) {
        List<String> warnings = new ArrayList<>();
        Map<String, RestorePreview.CategoryDiff> diffs = new LinkedHashMap<>();

        JsonNode bookSources = root.path("bookSources");
        diffs.put(RestoreSelection.CAT_BOOK_SOURCES,
                diffCollection(bookSourceEntries(bookSources), localBookSources(), warnings, "书源"));

        JsonNode rssSources = root.path("rssSources");
        diffs.put(RestoreSelection.CAT_RSS_SOURCES,
                diffCollection(rssEntries(rssSources), localRssSources(), warnings, "RSS 订阅"));

        JsonNode shelf = root.path("shelf");
        diffs.put(RestoreSelection.CAT_SHELF,
                diffCollection(shelfEntries(shelf), localShelf(), warnings, "在线书架"));

        String currentProfile = currentBrowserProfileId();
        String packageProfile = root.path("engineConfig").path("browserProfileId").asText(null);
        diffs.put(RestoreSelection.CAT_ENGINE_CONFIG,
                RestorePreview.CategoryDiff.value(currentProfile, packageProfile));

        JsonNode rules = root.path("crawlerRules");
        Map<String, List<Map<String, String>>> ruleItems = new LinkedHashMap<>();
        if (rules.isObject() && !rules.isEmpty()) {
            Map<String, RestorePreview.CategoryDiff> groups = new LinkedHashMap<>();
            for (String group : RULE_GROUPS) {
                JsonNode groupNode = rules.path(group);
                groups.put(group, diffCollection(ruleEntries(groupNode),
                        localRules(group), warnings, "采集规则 " + group));
                List<Map<String, String>> items = new ArrayList<>();
                for (Map<String, Object> rule : toRuleList(groupNode.path("rules"))) {
                    Map<String, String> item = new LinkedHashMap<>();
                    item.put("id", ruleId(rule));
                    item.put("name", String.valueOf(rule.getOrDefault("name", ruleId(rule))));
                    items.add(item);
                }
                ruleItems.put(group, items);
            }
            diffs.put(RestoreSelection.CAT_CRAWLER_RULES, RestorePreview.CategoryDiff.grouped(groups));
        } else {
            warnings.add("包内无采集规则（v2 旧包或未配置规则），该类已跳过");
            diffs.put(RestoreSelection.CAT_CRAWLER_RULES,
                    RestorePreview.CategoryDiff.counts(0, 0, 0, 0, 0));
        }

        return new RestorePreview(packageVersion, format, diffs, ruleItems, warnings);
    }

    // ------------------------------------------------------------------ 应用

    /**
     * @return 各类别实际写入条数：bookSources / rssSources / shelf / engineConfig(0|1) / crawlerRules
     */
    public Map<String, Integer> apply(JsonNode root, RestoreSelection selection, List<String> warnings) {
        RestoreSelection safe = selection == null ? new RestoreSelection(Map.of()) : selection;
        Map<String, Integer> applied = new LinkedHashMap<>();
        applied.put(RestoreSelection.CAT_BOOK_SOURCES,
                applyBookSources(root.path("bookSources"), safe.of(RestoreSelection.CAT_BOOK_SOURCES), warnings));
        applied.put(RestoreSelection.CAT_RSS_SOURCES,
                applyRssSources(root.path("rssSources"), safe.of(RestoreSelection.CAT_RSS_SOURCES), warnings));
        applied.put(RestoreSelection.CAT_SHELF,
                applyShelf(root.path("shelf"), safe.of(RestoreSelection.CAT_SHELF), warnings));
        applied.put(RestoreSelection.CAT_ENGINE_CONFIG,
                applyEngineConfig(root.path("engineConfig"), safe.of(RestoreSelection.CAT_ENGINE_CONFIG), warnings));
        applied.put(RestoreSelection.CAT_CRAWLER_RULES,
                applyCrawlerRules(root.path("crawlerRules"), safe.of(RestoreSelection.CAT_CRAWLER_RULES), warnings));
        return applied;
    }

    private int applyBookSources(JsonNode node, RestoreSelection.Category category, List<String> warnings) {
        String mode = category.modeOrDefault();
        if (RestoreSelection.MODE_SKIP.equals(mode) || !node.isArray() || node.isEmpty()) {
            return 0;
        }
        try {
            if (RestoreSelection.MODE_OVERRIDE.equals(mode)) {
                jdbcTemplate.update("DELETE FROM crawler_book_source");
            }
            return bookSourceImportService.importJson(node.toString()).total();
        } catch (Exception e) {
            warnings.add("书源恢复失败: " + e.getMessage());
            return 0;
        }
    }

    private int applyRssSources(JsonNode node, RestoreSelection.Category category, List<String> warnings) {
        String mode = category.modeOrDefault();
        if (RestoreSelection.MODE_SKIP.equals(mode) || !node.isArray() || node.isEmpty()) {
            return 0;
        }
        if (RestoreSelection.MODE_OVERRIDE.equals(mode)) {
            try {
                jdbcTemplate.update("DELETE FROM rss_source");
            } catch (Exception e) {
                warnings.add("RSS 订阅清空失败: " + e.getMessage());
                return 0;
            }
        }
        int count = 0;
        for (JsonNode item : node) {
            String url = firstText(item, "sourceUrl", "url", "source_url");
            if (url.isBlank()) continue;
            String name = firstText(item, "name", "sourceName", "source_name");
            if (name.isBlank()) name = url;
            String sourceJson = item.hasNonNull("sourceJson") ? item.get("sourceJson").asText() : item.toString();
            boolean enabled = !item.has("enabled") || item.path("enabled").asBoolean(true);
            try {
                List<Long> found = jdbcTemplate.queryForList(
                        "SELECT id FROM rss_source WHERE source_url = ?", Long.class, url);
                if (found.isEmpty()) {
                    jdbcTemplate.update("INSERT INTO rss_source (source_url, name, source_json, enabled, "
                                    + "created_at, updated_at) VALUES (?, ?, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                            url, name, sourceJson, enabled);
                } else {
                    jdbcTemplate.update("UPDATE rss_source SET name = ?, source_json = ?, enabled = ?, "
                            + "updated_at = CURRENT_TIMESTAMP WHERE id = ?", name, sourceJson, enabled, found.get(0));
                }
                count++;
            } catch (Exception e) {
                warnings.add("RSS 源 " + url + " 恢复失败: " + e.getMessage());
            }
        }
        return count;
    }

    private int applyShelf(JsonNode node, RestoreSelection.Category category, List<String> warnings) {
        String mode = category.modeOrDefault();
        if (RestoreSelection.MODE_SKIP.equals(mode) || !node.isArray() || node.isEmpty()) {
            return 0;
        }
        if (RestoreSelection.MODE_OVERRIDE.equals(mode)) {
            try {
                jdbcTemplate.update("DELETE FROM novel_online_shelf");
            } catch (Exception e) {
                warnings.add("在线书架清空失败: " + e.getMessage());
                return 0;
            }
        }
        int count = 0;
        for (JsonNode item : node) {
            String bookUrl = firstText(item, "bookUrl", "book_url");
            long sourceId = item.path("bookSourceId").asLong(item.path("book_source_id").asLong(0));
            if (bookUrl.isBlank() || sourceId <= 0) continue;
            try {
                List<Long> found = jdbcTemplate.queryForList(
                        "SELECT id FROM novel_online_shelf WHERE book_url = ? AND book_source_id = ?",
                        Long.class, bookUrl, sourceId);
                Long articleId = item.path("articleId").isNumber() ? item.path("articleId").asLong()
                        : (item.path("article_id").isNumber() ? item.path("article_id").asLong() : null);
                String group = firstText(item, "groupName", "group_name");
                int sortOrder = item.path("sortOrder").asInt(item.path("sort_order").asInt(0));
                String cover = firstText(item, "customCoverUrl", "custom_cover_url");
                boolean useReplace = item.path("useReplaceRule")
                        .asBoolean(item.path("use_replace_rule").asBoolean(false));
                if (found.isEmpty()) {
                    jdbcTemplate.update("INSERT INTO novel_online_shelf (book_url, book_source_id, article_id, "
                                    + "group_name, sort_order, custom_cover_url, use_replace_rule, created_at, updated_at) "
                                    + "VALUES (?, ?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                            bookUrl, sourceId, articleId, group, sortOrder, cover, useReplace);
                } else {
                    jdbcTemplate.update("UPDATE novel_online_shelf SET article_id = ?, group_name = ?, sort_order = ?, "
                                    + "custom_cover_url = ?, use_replace_rule = ?, updated_at = CURRENT_TIMESTAMP WHERE id = ?",
                            articleId, group, sortOrder, cover, useReplace, found.get(0));
                }
                count++;
            } catch (Exception e) {
                warnings.add("书架 " + bookUrl + " 恢复失败: " + e.getMessage());
            }
        }
        return count;
    }

    private int applyEngineConfig(JsonNode node, RestoreSelection.Category category, List<String> warnings) {
        String mode = category.modeOrDefault();
        if (RestoreSelection.MODE_SKIP.equals(mode)) {
            return 0;
        }
        if (node == null || !node.isObject() || !node.has("browserProfileId")) {
            warnings.add("包内无引擎配置，该类已跳过");
            return 0;
        }
        String profile = node.path("browserProfileId").isNull() ? null : node.path("browserProfileId").asText(null);
        try {
            if (RestoreSelection.MODE_MERGE.equals(mode)) {
                // 合并 = 仅补齐缺失项：已有配置时不动
                List<String> existing = jdbcTemplate.queryForList(
                        "SELECT browser_profile_id FROM reader_engine_config WHERE id = 1", String.class);
                if (!existing.isEmpty() && existing.get(0) != null && !existing.get(0).isBlank()) {
                    return 0;
                }
            }
            int updated = jdbcTemplate.update("UPDATE reader_engine_config SET browser_profile_id = ?, "
                    + "updated_at = CURRENT_TIMESTAMP WHERE id = 1", profile);
            if (updated == 0) {
                jdbcTemplate.update("INSERT INTO reader_engine_config (id, browser_profile_id, updated_at) "
                        + "VALUES (1, ?, CURRENT_TIMESTAMP)", profile);
            }
            return 1;
        } catch (Exception e) {
            warnings.add("引擎配置恢复失败: " + e.getMessage());
            return 0;
        }
    }

    private int applyCrawlerRules(JsonNode rules, RestoreSelection.Category category, List<String> warnings) {
        String categoryMode = category.modeOrDefault();
        if (RestoreSelection.MODE_SKIP.equals(categoryMode)) {
            return 0;
        }
        if (rules == null || !rules.isObject() || rules.isEmpty()) {
            warnings.add("包内无采集规则，该类已跳过");
            return 0;
        }
        int applied = 0;
        for (String group : RULE_GROUPS) {
            String mode = category.modeOfGroup(group, categoryMode);
            if (RestoreSelection.MODE_SKIP.equals(mode)) {
                continue;
            }
            JsonNode groupNode = rules.path(group);
            if (!groupNode.isObject()) {
                continue;
            }
            List<Map<String, Object>> packageRules = toRuleList(groupNode.path("rules"));
            if (packageRules.isEmpty()) {
                continue;
            }
            try {
                List<Map<String, Object>> localRules = crawlerRuleService.listRules(group);
                List<Map<String, Object>> result = RestoreSelection.MODE_OVERRIDE.equals(mode)
                        ? rebuildRules(group, packageRules, localRules, category, warnings)
                        : mergeRules(group, packageRules, localRules, category);
                // 备份恢复在这里已经算好「最终规则集」（覆盖/合并两种语义都在 result 里），
                // 因此必须用 replace 模式整份写回，不能走页面导入的 append。
                crawlerRuleService.importRules(group, result, "replace");
                applied += result.size();
            } catch (Exception e) {
                warnings.add("采集规则 " + group + " 恢复失败: " + e.getMessage());
            }
        }
        return applied;
    }

    /** 覆盖语义：以包内集合为基准重建；KEEP = 保留本地同 id 规则，SKIP = 不写入该条。 */
    private List<Map<String, Object>> rebuildRules(String group, List<Map<String, Object>> packageRules,
                                                   List<Map<String, Object>> localRules,
                                                   RestoreSelection.Category category,
                                                   List<String> warnings) {
        Map<String, Map<String, Object>> localById = indexRules(localRules);
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> rule : packageRules) {
            String id = ruleId(rule);
            String action = category.actionOf(group, id);
            if (RestoreSelection.ACTION_SKIP.equals(action)) {
                continue;
            }
            if (RestoreSelection.ACTION_KEEP.equals(action)) {
                Map<String, Object> local = localById.get(id);
                if (local != null) {
                    result.add(local);
                } else {
                    warnings.add("采集规则 " + group + " 条目 " + id + " 选择保留本地，但本地不存在，已跳过");
                }
                continue;
            }
            result.add(rule);
        }
        return result;
    }

    /** 合并语义：本地为主，包内同 id 用 OVERRIDE 覆盖、KEEP 跳过、SKIP 忽略；新条目追加。 */
    private List<Map<String, Object>> mergeRules(String group, List<Map<String, Object>> packageRules,
                                                 List<Map<String, Object>> localRules,
                                                 RestoreSelection.Category category) {
        List<Map<String, Object>> result = new ArrayList<>();
        Map<String, Integer> indexById = new LinkedHashMap<>();
        for (Map<String, Object> local : localRules) {
            indexById.put(ruleId(local), result.size());
            result.add(local);
        }
        for (Map<String, Object> rule : packageRules) {
            String id = ruleId(rule);
            String action = category.actionOf(group, id);
            if (RestoreSelection.ACTION_SKIP.equals(action) || RestoreSelection.ACTION_KEEP.equals(action)) {
                continue;
            }
            Integer index = indexById.get(id);
            if (index == null) {
                indexById.put(id, result.size());
                result.add(rule);
            } else {
                result.set(index, rule);
            }
        }
        return result;
    }

    // ------------------------------------------------------------------ 预览辅助

    private RestorePreview.CategoryDiff diffCollection(Map<String, String> packageItems,
                                                       Map<String, String> localItems,
                                                       List<String> warnings,
                                                       String label) {
        if (packageItems.isEmpty()) {
            return RestorePreview.CategoryDiff.counts(0, 0, 0, localItems.size(), 0);
        }
        int duplicate = 0;
        int newToLocal = 0;
        int conflicts = 0;
        for (Map.Entry<String, String> entry : packageItems.entrySet()) {
            String local = localItems.get(entry.getKey());
            if (local == null) {
                newToLocal++;
            } else {
                duplicate++;
                if (!Objects.equals(local, entry.getValue())) {
                    conflicts++;
                }
            }
        }
        Set<String> localOnly = new LinkedHashSet<>(localItems.keySet());
        localOnly.removeAll(packageItems.keySet());
        if (newToLocal > 0) {
            log.debug("{} 预览：包内新增 {} 条", label, newToLocal);
        }
        return RestorePreview.CategoryDiff.counts(packageItems.size(), duplicate, newToLocal, localOnly.size(), conflicts);
    }

    private Map<String, String> bookSourceEntries(JsonNode node) {
        Map<String, String> entries = new LinkedHashMap<>();
        if (node == null || !node.isArray()) return entries;
        for (JsonNode item : node) {
            String key = firstText(item, "bookSourceUrl", "bookSourceName", "name", "url");
            if (key.isBlank()) {
                continue;
            }
            entries.put(key, normalizeJson(item));
        }
        return entries;
    }

    private Map<String, String> localBookSources() {
        Map<String, String> entries = new LinkedHashMap<>();
        for (String rule : jdbcTemplate.queryForList(
                "SELECT rule_json FROM crawler_book_source ORDER BY id", String.class)) {
            if (rule == null || rule.isBlank()) continue;
            try {
                JsonNode node = objectMapper.readTree(rule);
                String key = firstText(node, "bookSourceUrl", "bookSourceName", "name", "url");
                if (!key.isBlank()) {
                    entries.put(key, normalizeJson(node));
                }
            } catch (Exception ignored) {
                // 单条损坏不影响预览
            }
        }
        return entries;
    }

    private Map<String, String> rssEntries(JsonNode node) {
        Map<String, String> entries = new LinkedHashMap<>();
        if (node == null || !node.isArray()) return entries;
        for (JsonNode item : node) {
            String key = firstText(item, "sourceUrl", "url", "source_url");
            if (!key.isBlank()) {
                entries.put(key, normalizeJson(item));
            }
        }
        return entries;
    }

    private Map<String, String> localRssSources() {
        Map<String, String> entries = new LinkedHashMap<>();
        for (Map<String, Object> row : jdbcTemplate.queryForList(
                "SELECT source_url, name, source_json, enabled FROM rss_source ORDER BY id")) {
            String key = str(row.get("source_url"));
            if (key.isBlank()) continue;
            entries.put(key, key + "|" + str(row.get("name")) + "|" + str(row.get("source_json"))
                    + "|" + truthy(row.get("enabled")));
        }
        return entries;
    }

    private Map<String, String> shelfEntries(JsonNode node) {
        Map<String, String> entries = new LinkedHashMap<>();
        if (node == null || !node.isArray()) return entries;
        for (JsonNode item : node) {
            String bookUrl = firstText(item, "bookUrl", "book_url");
            long sourceId = item.path("bookSourceId").asLong(item.path("book_source_id").asLong(0));
            if (bookUrl.isBlank() || sourceId <= 0) continue;
            entries.put(bookUrl + "|" + sourceId, normalizeJson(item));
        }
        return entries;
    }

    private Map<String, String> localShelf() {
        Map<String, String> entries = new LinkedHashMap<>();
        for (Map<String, Object> row : jdbcTemplate.queryForList(
                "SELECT book_url, book_source_id, article_id, group_name, sort_order, custom_cover_url, "
                        + "use_replace_rule FROM novel_online_shelf ORDER BY id")) {
            String key = str(row.get("book_url")) + "|" + number(row.get("book_source_id"));
            entries.put(key, key + "|" + str(row.get("article_id")) + "|" + str(row.get("group_name"))
                    + "|" + str(row.get("sort_order")) + "|" + str(row.get("custom_cover_url"))
                    + "|" + truthy(row.get("use_replace_rule")));
        }
        return entries;
    }

    private Map<String, String> ruleEntries(JsonNode groupNode) {
        Map<String, String> entries = new LinkedHashMap<>();
        for (Map<String, Object> rule : toRuleList(groupNode.path("rules"))) {
            entries.put(ruleId(rule), String.valueOf(rule));
        }
        return entries;
    }

    private Map<String, String> localRules(String group) {
        Map<String, String> entries = new LinkedHashMap<>();
        try {
            for (Map<String, Object> rule : crawlerRuleService.listRules(group)) {
                entries.put(ruleId(rule), String.valueOf(rule));
            }
        } catch (Exception e) {
            log.warn("读取本地采集规则失败 group={}: {}", group, e.getMessage());
        }
        return entries;
    }

    private List<Map<String, Object>> toRuleList(JsonNode node) {
        List<Map<String, Object>> rules = new ArrayList<>();
        if (node == null || !node.isArray()) {
            return rules;
        }
        for (JsonNode item : node) {
            try {
                @SuppressWarnings("unchecked")
                Map<String, Object> rule = objectMapper.convertValue(item, Map.class);
                rules.add(rule);
            } catch (Exception e) {
                log.warn("规则条目无法解析，已跳过: {}", e.getMessage());
            }
        }
        return rules;
    }

    private Map<String, Map<String, Object>> indexRules(List<Map<String, Object>> rules) {
        Map<String, Map<String, Object>> index = new LinkedHashMap<>();
        for (Map<String, Object> rule : rules) {
            index.put(ruleId(rule), rule);
        }
        return index;
    }

    private String ruleId(Map<String, Object> rule) {
        Object id = rule.get("id");
        if (id == null) {
            // 无 id 视为新条目：用内容哈希做稳定键，避免多条无 id 规则互相覆盖
            return "auto-" + Integer.toHexString(String.valueOf(rule).hashCode());
        }
        return String.valueOf(id);
    }

    private String currentBrowserProfileId() {
        List<String> values = jdbcTemplate.queryForList(
                "SELECT browser_profile_id FROM reader_engine_config WHERE id = 1", String.class);
        return values.isEmpty() ? null : values.get(0);
    }

    private String normalizeJson(JsonNode node) {
        try {
            Map<?, ?> map = objectMapper.convertValue(node, Map.class);
            return String.valueOf(new java.util.TreeMap<>(map));
        } catch (Exception e) {
            return node.toString();
        }
    }

    private static String firstText(JsonNode node, String... keys) {
        if (node == null) return "";
        for (String key : keys) {
            JsonNode value = node.get(key);
            if (value != null && !value.isNull() && !value.asText().isBlank()) {
                return value.asText();
            }
        }
        return "";
    }

    private static String str(Object value) {
        return value == null ? "" : value.toString();
    }

    private static long number(Object value) {
        if (value == null) return 0L;
        if (value instanceof Number n) return n.longValue();
        try {
            return Long.parseLong(value.toString());
        } catch (Exception e) {
            return 0L;
        }
    }

    private static boolean truthy(Object value) {
        if (value == null) return false;
        if (value instanceof Boolean b) return b;
        if (value instanceof Number n) return n.intValue() != 0;
        String text = value.toString();
        return "true".equalsIgnoreCase(text) || "1".equals(text) || "t".equalsIgnoreCase(text);
    }
}
