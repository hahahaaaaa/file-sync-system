package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.dto.NovelContentRuleResultDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class NovelContentRuleService {
    private final CrawlerRuleService crawlerRuleService;
    private final ObjectMapper crawlerObjectMapper;

    public NovelContentRuleResultDTO applyContentRules(String siteCode, String content) {
        String current = content == null ? "" : content;
        List<String> warnings = new java.util.ArrayList<>();
        List<Map<String, Object>> rules = crawlerRuleService.listRules("replace").stream()
                .filter(this::isEnabled)
                .filter(this::isContentScope)
                .filter(rule -> matchesSite(rule, siteCode))
                .sorted(Comparator.comparingInt(this::ruleOrder))
                .toList();
        int applied = 0;
        for (Map<String, Object> rule : rules) {
            String pattern = stringValue(rule.get("pattern"));
            if (pattern.isBlank()) {
                continue;
            }
            String replacement = stringValue(rule.get("replacement"));
            try {
                if (isRegex(rule)) {
                    current = Pattern.compile(pattern).matcher(current).replaceAll(replacement);
                } else {
                    current = current.replace(pattern, replacement);
                }
                applied++;
            } catch (IllegalArgumentException e) {
                warnings.add(ruleName(rule) + ": " + e.getMessage());
            }
        }
        return NovelContentRuleResultDTO.builder()
                .content(current)
                .ruleVersion(version(rules))
                .appliedCount(applied)
                .warnings(warnings)
                .build();
    }

    private boolean isEnabled(Map<String, Object> rule) {
        Object value = firstPresent(rule, "enabled", "isEnabled", "enable");
        return value == null || Boolean.parseBoolean(String.valueOf(value));
    }

    private boolean isContentScope(Map<String, Object> rule) {
        Object scopeContent = rule.get("scopeContent");
        if (scopeContent != null) {
            return Boolean.parseBoolean(String.valueOf(scopeContent));
        }
        String scope = stringValue(rule.get("scope")).toLowerCase();
        return scope.isBlank() || scope.contains("content") || scope.contains("正文");
    }

    private boolean matchesSite(Map<String, Object> rule, String siteCode) {
        String site = normalize(siteCode);
        Object raw = firstPresent(rule, "siteCode", "site", "sites", "siteCodes");
        if (raw == null || site.isBlank()) {
            return true;
        }
        if (raw instanceof List<?> list) {
            return list.stream().map(String::valueOf).map(this::normalize).anyMatch(value -> value.equals(site) || value.equals("*") || value.equals("all"));
        }
        String value = normalize(String.valueOf(raw));
        if (value.isBlank() || value.equals("*") || value.equals("all")) {
            return true;
        }
        for (String part : value.split(",")) {
            String normalized = normalize(part);
            if (normalized.equals(site)) {
                return true;
            }
        }
        return false;
    }

    private boolean isRegex(Map<String, Object> rule) {
        Object value = rule.get("isRegex");
        return value == null || Boolean.parseBoolean(String.valueOf(value));
    }

    private int ruleOrder(Map<String, Object> rule) {
        Object value = firstPresent(rule, "order", "serialNumber");
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(value));
        } catch (Exception ignored) {
            return 0;
        }
    }

    private String version(List<Map<String, Object>> rules) {
        try {
            String json = crawlerObjectMapper.writeValueAsString(rules);
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(json.getBytes(StandardCharsets.UTF_8))).substring(0, 16);
        } catch (Exception e) {
            return "unknown";
        }
    }

    private Object firstPresent(Map<String, Object> rule, String... keys) {
        for (String key : keys) {
            if (rule.containsKey(key)) {
                return rule.get(key);
            }
        }
        return null;
    }

    private String ruleName(Map<String, Object> rule) {
        String name = stringValue(rule.get("name"));
        return name.isBlank() ? "未命名规则" : name;
    }

    private String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase();
    }
}
