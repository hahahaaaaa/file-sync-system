package com.synccloud.filesync.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Slf4j
@Service
@RequiredArgsConstructor
public class CrawlerRuleService {
    private static final TypeReference<List<Map<String, Object>>> RULE_LIST_TYPE = new TypeReference<>() {
    };

    private final ObjectMapper crawlerObjectMapper;

    @Value("${crawler.rules.directory:./data/crawler/rules}")
    private String rulesDirectory;

    public List<Map<String, Object>> listRules(String type) {
        return readRules(resolveType(type));
    }

    public Map<String, Object> createRule(String type, Map<String, Object> rule) {
        RuleType ruleType = resolveType(type);
        List<Map<String, Object>> rules = readRules(ruleType);
        Map<String, Object> normalized = normalizeRule(ruleType, rule, rules.size());
        rules.add(normalized);
        writeRules(ruleType, rules);
        return normalized;
    }

    public Map<String, Object> updateRule(String type, String id, Map<String, Object> rule) {
        RuleType ruleType = resolveType(type);
        List<Map<String, Object>> rules = readRules(ruleType);
        for (int i = 0; i < rules.size(); i++) {
            if (idEquals(rules.get(i).get("id"), id)) {
                Map<String, Object> normalized = normalizeRule(ruleType, rule, i);
                normalized.put("id", rules.get(i).get("id"));
                rules.set(i, normalized);
                writeRules(ruleType, rules);
                return normalized;
            }
        }
        throw new BusinessException("规则不存在: " + id);
    }

    public void deleteRule(String type, String id) {
        RuleType ruleType = resolveType(type);
        List<Map<String, Object>> rules = readRules(ruleType);
        boolean removed = rules.removeIf(rule -> idEquals(rule.get("id"), id));
        if (!removed) {
            throw new BusinessException("规则不存在: " + id);
        }
        writeRules(ruleType, rules);
    }

    public List<Map<String, Object>> importRules(String type, List<Map<String, Object>> rules) {
        RuleType ruleType = resolveType(type);
        List<Map<String, Object>> normalized = new ArrayList<>();
        if (rules != null) {
            for (Map<String, Object> rule : rules) {
                normalized.add(normalizeRule(ruleType, rule, normalized.size()));
            }
        }
        writeRules(ruleType, normalized);
        return normalized;
    }

    public String exportJson(String type) {
        try {
            return crawlerObjectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(listRules(type));
        } catch (Exception e) {
            throw new BusinessException("导出规则失败: " + e.getMessage());
        }
    }

    public String exportFilename(String type) {
        return resolveType(type).filename;
    }

    private List<Map<String, Object>> readRules(RuleType type) {
        Path path = ensureRuleFile(type);
        try {
            String json = Files.readString(path, StandardCharsets.UTF_8);
            if (json.isBlank()) {
                return new ArrayList<>();
            }
            List<Map<String, Object>> rules = crawlerObjectMapper.readValue(json, RULE_LIST_TYPE);
            return rules == null ? new ArrayList<>() : new ArrayList<>(rules);
        } catch (Exception e) {
            throw new BusinessException("读取规则失败: " + e.getMessage());
        }
    }

    private void writeRules(RuleType type, List<Map<String, Object>> rules) {
        Path path = ensureRuleFile(type);
        try {
            crawlerObjectMapper.writerWithDefaultPrettyPrinter().writeValue(path.toFile(), rules);
        } catch (Exception e) {
            throw new BusinessException("保存规则失败: " + e.getMessage());
        }
    }

    private Path ensureRuleFile(RuleType type) {
        Path path = Path.of(rulesDirectory, type.filename);
        if (Files.isRegularFile(path)) {
            return path;
        }
        try {
            Files.createDirectories(path.getParent());
            ClassPathResource resource = new ClassPathResource("crawler-rules/" + type.filename);
            if (resource.exists()) {
                Files.writeString(path, resource.getContentAsString(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
            } else {
                Files.writeString(path, "[]", StandardCharsets.UTF_8);
            }
            return path;
        } catch (IOException e) {
            throw new BusinessException("初始化规则文件失败: " + e.getMessage());
        }
    }

    private Map<String, Object> normalizeRule(RuleType type, Map<String, Object> source, int order) {
        Map<String, Object> rule = new LinkedHashMap<>();
        if (source != null) {
            source.forEach(rule::put);
        }
        rule.putIfAbsent("id", System.currentTimeMillis() + order);
        rule.putIfAbsent("name", "未命名规则");
        if (type == RuleType.REPLACE) {
            rule.putIfAbsent("group", "自定义");
            rule.putIfAbsent("isEnabled", true);
            rule.putIfAbsent("isRegex", true);
            rule.putIfAbsent("pattern", "");
            rule.putIfAbsent("replacement", "");
            rule.putIfAbsent("scope", "");
            rule.putIfAbsent("scopeContent", true);
            rule.putIfAbsent("scopeTitle", false);
            rule.putIfAbsent("timeoutMillisecond", 3000);
            rule.putIfAbsent("order", order);
        } else {
            rule.putIfAbsent("enable", true);
            rule.putIfAbsent("rule", rule.getOrDefault("pattern", ""));
            rule.putIfAbsent("example", "");
            rule.putIfAbsent("serialNumber", order);
        }
        return rule;
    }

    private boolean idEquals(Object value, String id) {
        return Objects.equals(String.valueOf(value), id);
    }

    private RuleType resolveType(String type) {
        String normalized = type == null ? "" : type.trim().toLowerCase();
        return switch (normalized) {
            case "replace", "content" -> RuleType.REPLACE;
            case "toc", "chapter" -> RuleType.TOC;
            default -> throw new BusinessException("不支持的规则类型: " + type);
        };
    }

    private enum RuleType {
        REPLACE("exportReplaceRule.json"),
        TOC("exportTxtTocRule.json");

        private final String filename;

        RuleType(String filename) {
            this.filename = filename;
        }
    }
}
