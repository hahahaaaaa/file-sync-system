package com.synccloud.filesync.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.entity.CrawlerRule;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.CrawlerRuleRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 采集规则读写（V37 起**统一使用数据库** crawler_rule 表，不再读写本地 JSON 文件）。
 *
 * <p>历史：本服务原先读写 {@code ./data/crawler/rules/exportReplaceRule.json} 等 3 个文件，
 * 容器重建或卷丢失会丢规则，多实例部署还会互相覆盖。现在：</p>
 * <ul>
 *   <li>唯一存储是 {@code crawler_rule} 表；</li>
 *   <li>每条规则以完整 JSON 存在 {@code payload} 列，读出即还原成前端熟悉的 Map 结构；</li>
 *   <li>replace 规则的关键字段（pattern / replacement / isRegex / scope …）同时落列，</li>
 *   <li>旧的 3 个 JSON 文件只在首次启动时由 {@link CrawlerRuleFileImporter} 导入一次。</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CrawlerRuleService {
    private static final TypeReference<Map<String, Object>> RULE_MAP_TYPE = new TypeReference<>() {
    };

    private final ObjectMapper crawlerObjectMapper;
    private final CrawlerRuleRepository ruleRepository;

    public List<Map<String, Object>> displayRules(String type) {
        var rules = listRules(type);
        if (resolveType(type) != RuleType.REPLACE) return rules;
        rules.sort(ReplacementOrder.comparator());
        int position = 0;
        for (var row : rules) {
            row.put("effectiveStage", ReplacementOrder.stage(row));
            row.put("effectiveOrder", position++);
        }
        return rules;
    }

    public List<Map<String, Object>> workerRules(String type, String site, String version) {
        var rules = listRules(type);
        if (resolveType(type) != RuleType.REPLACE || !"STAGED_V1".equals(version)
                || site == null || site.isBlank()) return rules;
        rules.removeIf(row -> !ReplacementOrder.applies(row, site));
        rules.sort(ReplacementOrder.comparator());
        for (var row : rules) {
            row.put("isEnabled", true);
            row.put("effectiveStage", ReplacementOrder.stage(row));
        }
        return rules;
    }

    /** 列出某类型的全部规则（按 order 排序）。 */
    public List<Map<String, Object>> listRules(String type) {
        RuleType ruleType = resolveType(type);
        List<CrawlerRule> rows = ruleRepository.findByRuleTypeOrderBySortOrderAscIdAsc(ruleType.code);
        List<Map<String, Object>> result = new ArrayList<>(rows.size());
        for (CrawlerRule row : rows) {
            result.add(toMap(row));
        }
        return result;
    }

    public Map<String, Object> createRule(String type, Map<String, Object> rule) {
        RuleType ruleType = resolveType(type);
        int nextOrder = ruleRepository.maxSortOrder(ruleType.code) + 1;
        Map<String, Object> normalized = normalizeRule(ruleType, rule, nextOrder);
        CrawlerRule saved = ruleRepository.save(toEntity(ruleType, normalized, null));
        return toMap(saved);
    }

    public Map<String, Object> updateRule(String type, String id, Map<String, Object> rule) {
        RuleType ruleType = resolveType(type);
        Long pk = parsePk(id);
        CrawlerRule existing = ruleRepository.findById(pk)
                .filter(row -> ruleType.code.equals(row.getRuleType()))
                .orElseThrow(() -> new BusinessException("规则不存在: " + id));
        Map<String, Object> input = ruleType == RuleType.REPLACE ? toMap(existing) : new LinkedHashMap<>();
        input.putAll(rule);
        Map<String, Object> merged = normalizeRule(ruleType, input, existing.getSortOrder());
        // id 保持原值；排序以提交值为准（缺省才回退旧值）
        merged.put("id", existing.getId());
        int oldOrder = existing.getSortOrder() == null ? 0 : existing.getSortOrder();
        Integer submitted = asOrder(rule.get("order"));
        if (submitted == null && ruleType == RuleType.TOC) submitted = asOrder(rule.get("serialNumber"));
        int targetOrder = submitted == null ? oldOrder : Math.max(0, submitted);
        if (targetOrder != oldOrder) {
            shiftOrdersForMove(ruleType.code, oldOrder, targetOrder);
            existing.setSortOrder(targetOrder);
        }
        merged.put("order", targetOrder);
        CrawlerRule saved = ruleRepository.save(toEntity(ruleType, merged, existing));
        return toMap(saved);
    }

    /**
     * 批量重排（拖拽/批量编辑用）：把提交的 id 按 order 放到目标位置，其余规则保持相对顺序顺延，
     * 最终重编为 0..n-1，保证不出现重号或空洞。
     */
    @Transactional
    public List<Map<String, Object>> reorderRules(String type, List<Map<String, Object>> items) {
        RuleType ruleType = resolveType(type);
        if (items == null || items.isEmpty()) {
            return listRules(type);
        }
        List<CrawlerRule> rows = ruleRepository.findByRuleTypeOrderBySortOrderAscIdAsc(ruleType.code);
        Map<Long, Integer> targets = new LinkedHashMap<>();
        for (int i = 0; i < items.size(); i++) {
            Map<String, Object> item = items.get(i);
            if (item == null || item.get("id") == null) {
                throw new BusinessException("调序缺少规则 ID");
            }
            Integer order = asOrder(item.get("order"));
            Long id = parsePk(String.valueOf(item.get("id")));
            if (targets.put(id, order == null ? i : Math.max(0, order)) != null) {
                throw new BusinessException("调序包含重复规则");
            }
        }
        if (!rows.stream().map(CrawlerRule::getId).collect(java.util.stream.Collectors.toSet()).containsAll(targets.keySet())) {
            throw new BusinessException("规则已变更，请刷新后重新排序");
        }
        List<CrawlerRule> reordered = new ArrayList<>(rows);
        reordered.sort((a, b) -> {
            int oa = targets.getOrDefault(a.getId(), Integer.MAX_VALUE);
            int ob = targets.getOrDefault(b.getId(), Integer.MAX_VALUE);
            if (oa != ob) {
                return Integer.compare(oa, ob);
            }
            int sa = a.getSortOrder() == null ? 0 : a.getSortOrder();
            int sb = b.getSortOrder() == null ? 0 : b.getSortOrder();
            return sa != sb ? Integer.compare(sa, sb) : Long.compare(a.getId(), b.getId());
        });
        for (int i = 0; i < reordered.size(); i++) {
            reordered.get(i).setSortOrder(i);
        }
        ruleRepository.saveAll(reordered);
        log.info("规则重排完成 type={} count={}", ruleType.code, reordered.size());
        return listRules(type);
    }

    /** 「插入式」移位：把 [to, from) 或 (from, to] 区间内的规则各挪一格，给目标位置让位。 */
    private void shiftOrdersForMove(String ruleType, int from, int to) {
        List<CrawlerRule> rows = ruleRepository.findByRuleTypeOrderBySortOrderAscIdAsc(ruleType);
        for (CrawlerRule row : rows) {
            int cur = row.getSortOrder() == null ? 0 : row.getSortOrder();
            if (from > to && cur >= to && cur < from) {
                row.setSortOrder(cur + 1);
            } else if (from < to && cur > from && cur <= to) {
                row.setSortOrder(cur - 1);
            }
        }
        ruleRepository.saveAll(rows);
    }

    private Integer asOrder(Object raw) {
        if (raw instanceof Number number) {
            return number.intValue();
        }
        if (raw instanceof String text && !text.isBlank()) {
            try {
                return Integer.parseInt(text.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    public void deleteRule(String type, String id) {
        RuleType ruleType = resolveType(type);
        Long pk = parsePk(id);
        CrawlerRule existing = ruleRepository.findById(pk)
                .filter(row -> ruleType.code.equals(row.getRuleType()))
                .orElseThrow(() -> new BusinessException("规则不存在: " + id));
        ruleRepository.delete(existing);
    }

    /**
     * 导入规则。
     *
     * <p>两种模式（前端导入弹窗里选，默认 append）：</p>
     * <ul>
     *   <li>{@code append}（新增）：保留现有规则，只追加文件里的规则；
     *       与现有规则 pattern/key 完全相同的条目跳过，重复导入同一份文件不会产生重复规则。</li>
     *   <li>{@code replace}（覆盖）：先清空该类型规则，再整份写入。</li>
     * </ul>
     */
    @Transactional
    public Map<String, Object> importRules(String type, List<Map<String, Object>> rules, String mode) {
        RuleType ruleType = resolveType(type);
        boolean replace = "replace".equalsIgnoreCase(mode == null ? "" : mode.trim());

        if (replace) {
            ruleRepository.deleteByRuleType(ruleType.code);
            int order = 0;
            int imported = 0;
            if (rules != null) {
                for (Map<String, Object> rule : rules) {
                    Map<String, Object> normalized = normalizeRule(ruleType, rule, order++);
                    savedIgnoringId(ruleType, normalized, (long) order);
                    imported++;
                }
            }
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("mode", "replace");
            result.put("imported", imported);
            result.put("skipped", 0);
            result.put("total", imported);
            return result;
        }

        int order = ruleRepository.maxSortOrder(ruleType.code) + 1;
        int skipped = 0;
        int imported = 0;
        if (rules != null) {
            for (Map<String, Object> rule : rules) {
                Map<String, Object> normalized = normalizeRule(ruleType, rule, order);
                String pattern = Objects.toString(normalized.get("pattern"), "").trim();
                String key = Objects.toString(normalized.get("key"), "").trim();
                if (!pattern.isEmpty() || !key.isEmpty()) {
                    boolean exists = ruleRepository.findDuplicate(ruleType.code, pattern, key).isPresent();
                    if (exists) {
                        skipped++;
                        continue;
                    }
                }
                savedIgnoringId(ruleType, normalized, (long) (order + 1));
                order++;
                imported++;
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("mode", "append");
        result.put("imported", imported);
        result.put("skipped", skipped);
        result.put("total", ruleRepository.countByRuleType(ruleType.code));
        return result;
    }

    /**
     * 写入一条导入的规则：导入文件里的 id 只是文件内编号，不能当作库主键，
     * 因此丢掉 id 让数据库自增，其余字段（含 order）保留。
     */
    private void savedIgnoringId(RuleType ruleType, Map<String, Object> normalized, Long fallbackOrder) {
        normalized.remove("id");
        CrawlerRule entity = toEntity(ruleType, normalized, null);
        if (entity.getSortOrder() == null) {
            entity.setSortOrder(fallbackOrder == null ? 0 : fallbackOrder.intValue());
        }
        ruleRepository.save(entity);
    }

    public String exportJson(String type) {
        try {
            return crawlerObjectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(listRules(type));
        } catch (Exception e) {
            throw new BusinessException("导出规则失败: " + e.getMessage());
        }
    }

    public String exportFilename(String type) {
        return resolveType(type).filename();
    }

    // ------------------------------------------------------------------
    // Map <-> Entity
    // ------------------------------------------------------------------

    private Map<String, Object> toMap(CrawlerRule row) {
        Map<String, Object> rule = new LinkedHashMap<>();
        if (row.getPayload() != null && !row.getPayload().isBlank()) {
            try {
                Map<String, Object> stored = crawlerObjectMapper.readValue(row.getPayload(), RULE_MAP_TYPE);
                if (stored != null) {
                    rule.putAll(stored);
                }
            } catch (Exception e) {
                log.warn("规则 payload 解析失败 id={}: {}（将按列还原）", row.getId(), e.getMessage());
            }
        }
        // 主键与排序以列为准，避免历史 payload 里的旧 id 造成前端编辑/删除打错行
        if (RuleType.REPLACE.code.equals(row.getRuleType())) {
            rule.putIfAbsent("pattern", row.getPattern());
            rule.putIfAbsent("replacement", row.getReplacement());
            rule.putIfAbsent("isRegex", row.getIsRegex());
            rule.putIfAbsent("isEnabled", rule.getOrDefault("enabled", rule.getOrDefault("enable", row.getEnabled())));
            if (row.getScopeContent() != null) rule.putIfAbsent("scopeContent", row.getScopeContent());
        }
        rule.put("id", row.getId());
        rule.put("order", row.getSortOrder());
        if (RuleType.TOC.code.equals(row.getRuleType())) rule.put("serialNumber", row.getSortOrder());
        if (RuleType.PATTERN.code.equals(row.getRuleType())) {
            rule.put("key", row.getRuleKey());
        }
        return rule;
    }

    /**
     * 把归一化后的规则 Map 转成实体。
     *
     * @param existing 更新时传入原实体以保留 createdAt；新增传 null
     */
    private CrawlerRule toEntity(RuleType ruleType, Map<String, Object> rule, CrawlerRule existing) {
        String payload;
        try {
            payload = crawlerObjectMapper.writeValueAsString(rule);
        } catch (Exception e) {
            throw new BusinessException("序列化规则失败: " + e.getMessage());
        }
        LocalDateTime now = LocalDateTime.now();
        CrawlerRule.CrawlerRuleBuilder builder = CrawlerRule.builder()
                .id(existing == null ? null : existing.getId())
                .ruleType(ruleType.code)
                .ruleGroup(Objects.toString(rule.get("group"), null))
                .name(Objects.toString(rule.get("name"), null))
                .enabled(readBool(rule, "isEnabled", "enabled", true))
                .isRegex(readBool(rule, "isRegex", null, false))
                .pattern(Objects.toString(rule.get("pattern"), null))
                .replacement(Objects.toString(rule.get("replacement"), null))
                .scope(Objects.toString(rule.get("scope"), null))
                .scopeContent(readBoolOrNull(rule, "scopeContent"))
                .scopeTitle(readBoolOrNull(rule, "scopeTitle"))
                .timeoutMs(readInt(rule, "timeoutMillisecond"))
                .ruleKey(RuleType.PATTERN.code.equals(ruleType.code)
                        ? Objects.toString(rule.get("key"), null) : null)
                .sortOrder(readIntOrDefault(rule, "order", existing == null ? 0 : existing.getSortOrder()))
                .payload(payload)
                .createdAt(existing == null ? now : existing.getCreatedAt())
                .updatedAt(now);
        return builder.build();
    }

    private Boolean readBool(Map<String, Object> rule, String primaryKey, String altKey, boolean fallback) {
        Object value = rule.get(primaryKey);
        if (value == null && altKey != null) {
            value = rule.get(altKey);
        }
        if (value == null) {
            return fallback;
        }
        return Boolean.parseBoolean(String.valueOf(value));
    }

    private Boolean readBoolOrNull(Map<String, Object> rule, String key) {
        Object value = rule.get(key);
        return value == null ? null : Boolean.parseBoolean(String.valueOf(value));
    }

    private Integer readInt(Map<String, Object> rule, String key) {
        Object value = rule.get(key);
        if (value == null) {
            return null;
        }
        try {
            return Integer.valueOf(String.valueOf(value).trim());
        } catch (Exception ignored) {
            return null;
        }
    }

    private Integer readIntOrDefault(Map<String, Object> rule, String key, Integer fallback) {
        Integer value = readInt(rule, key);
        return value == null ? fallback : value;
    }

    private Long parsePk(String id) {
        try {
            return Long.parseLong(String.valueOf(id).trim());
        } catch (Exception e) {
            throw new BusinessException("规则不存在: " + id);
        }
    }

    // ------------------------------------------------------------------
    // 归一化（保持与文件时代一致的字段结构，前端无需改动）
    // ------------------------------------------------------------------

    public Map<String, Object> normalizeRule(RuleType type, Map<String, Object> source, int order) {
        Map<String, Object> rule = new LinkedHashMap<>();
        if (source != null) {
            source.forEach(rule::put);
        }
        rule.putIfAbsent("id", System.currentTimeMillis() + order);
        rule.putIfAbsent("name", "未命名规则");
        if (type == RuleType.REPLACE) {
            rule.putIfAbsent("group", "自定义");
            rule.remove("effectiveOrder");
            rule.remove("effectiveStage");
            rule.putIfAbsent("isEnabled", rule.getOrDefault("enabled", rule.getOrDefault("enable", true)));
            rule.remove("enabled");
            rule.remove("enable");
            rule.putIfAbsent("isRegex", true);
            rule.putIfAbsent("pattern", "");
            rule.putIfAbsent("replacement", "");
            rule.putIfAbsent("scope", "");
            rule.putIfAbsent("scopeContent", ReplacementOrder.isContentScope(rule));
            String pattern = Objects.toString(rule.get("pattern"), "");
            if (pattern.isBlank()) throw new BusinessException("正文替换规则不能为空");
            if (ReplacementOrder.isRegex(rule)) {
                rule.putIfAbsent("regexStage", "SPECIFIC");
                if (!List.of("SPECIFIC", "FALLBACK").contains(rule.get("regexStage"))) {
                    throw new BusinessException("未知的正则阶段：" + rule.get("regexStage"));
                }
                try {
                    java.util.regex.Pattern.compile(pattern);
                    String replacement = Objects.toString(rule.get("replacement"), "");
                    if (replacement.contains("$") || replacement.contains("\\")) {
                        // 空分支保证匹配，不改变原有分组编号。交给 Matcher 验证引用和转义。
                        java.util.regex.Pattern.compile("(?:)|" + pattern).matcher("").replaceFirst(replacement);
                    }
                } catch (java.util.regex.PatternSyntaxException e) {
                    throw new BusinessException("正则无效：" + rule.get("name") + "，" + e.getDescription());
                } catch (IllegalArgumentException | IndexOutOfBoundsException e) {
                    throw new BusinessException("替换分组引用或转义无效：" + rule.get("name") + "，" + e.getMessage());
                }
            } else {
                rule.remove("regexStage");
            }
            rule.putIfAbsent("scopeTitle", false);
            rule.putIfAbsent("timeoutMillisecond", 3000);
            rule.putIfAbsent("order", order);
        } else if (type == RuleType.PATTERN) {
            // 解析口径规则：key 是 worker 侧约定的点分键（如 sis001.chapter.statusHeading），
            // pattern 命中后覆盖内置正则；enable=false 表示回到内置默认。
            rule.putIfAbsent("group", "解析口径");
            rule.putIfAbsent("enable", true);
            rule.putIfAbsent("key", "");
            rule.putIfAbsent("pattern", "");
            rule.putIfAbsent("example", "");
            rule.putIfAbsent("remark", "");
            rule.putIfAbsent("order", order);
        } else {
            rule.putIfAbsent("enable", true);
            rule.putIfAbsent("rule", rule.getOrDefault("pattern", ""));
            rule.putIfAbsent("example", "");
            Integer requested = asOrder(rule.get("order"));
            if (requested == null) requested = asOrder(rule.get("serialNumber"));
            int position = Math.max(0, requested == null ? order : requested);
            rule.put("order", position);
            rule.put("serialNumber", position);
        }
        return rule;
    }

    public RuleType resolveType(String type) {
        String normalized = type == null ? "" : type.trim().toLowerCase();
        return switch (normalized) {
            case "replace", "content" -> RuleType.REPLACE;
            case "toc", "chapter" -> RuleType.TOC;
            // SIS001 专属解析口径（书名清洗 + 章节识别），独立成一套规则，可增删改
            case "pattern", "parse", "title", "toc-sis", "toc_sis", "tocsis", "sis" -> RuleType.PATTERN;
            default -> throw new BusinessException("不支持的规则类型: " + type);
        };
    }

    /** 规则类型：code 落库，filename 仅用于导出文件名（保持与旧文件一致）。 */
    public enum RuleType {
        REPLACE("replace", "exportReplaceRule.json"),
        TOC("toc", "exportTxtTocRule.json"),
        PATTERN("pattern", "exportPatternRule.json");

        public final String code;
        private final String filename;

        RuleType(String code, String filename) {
            this.code = code;
            this.filename = filename;
        }

        public String filename() {
            return filename;
        }
    }
}
