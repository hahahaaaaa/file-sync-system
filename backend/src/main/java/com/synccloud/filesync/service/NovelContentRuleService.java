package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.dto.NovelContentRuleResultDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import static com.synccloud.filesync.service.ReplacementOrder.*;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.ArrayList;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class NovelContentRuleService {
    private final CrawlerRuleService crawlerRuleService;
    private final ObjectMapper crawlerObjectMapper;

    public NovelContentRuleResultDTO applyContentRules(String siteCode, String content) {
        var rules = contentRules().stream().filter(rule -> matchesSite(rule, siteCode)).toList();
        List<String> warnings = new ArrayList<>();
        var compiled = compile(rules, warnings);
        int compiledCountWithWarnings = compiled.size() + warnings.size();
        String result = replace(compiled, content == null ? "" : content, warnings);
        return NovelContentRuleResultDTO.builder()
                .content(result)
                .ruleVersion(version(siteCode, rules))
                .appliedCount(compiledCountWithWarnings - warnings.size())
                .warnings(warnings)
                .build();
    }

    // 一次导出只读取一次规则，每个来源站点复用编译结果。
    java.util.function.Function<String, UnaryOperator<String>> exportFilters() {
        var rules = contentRules();
        Map<String, UnaryOperator<String>> cache = new java.util.HashMap<>();
        return site -> cache.computeIfAbsent(site, key -> {
            var compiled = compile(rules.stream().filter(rule -> matchesSite(rule, key)).toList(), null);
            return text -> text == null ? null : replace(compiled, text, null);
        });
    }

    private List<Map<String, Object>> contentRules() {
        return crawlerRuleService.listRules("replace").stream()
                .filter(ReplacementOrder::isEnabled)
                .filter(ReplacementOrder::isContentScope)
                .sorted(comparator())
                .toList();
    }

    private record Replacement(String name, UnaryOperator<String> apply) {}

    private List<Replacement> compile(List<Map<String, Object>> rules, List<String> warnings) {
        List<Replacement> compiled = new ArrayList<>();
        for (Map<String, Object> rule : rules) {
            String pattern = stringValue(rule.get("pattern"));
            if (pattern.isBlank()) {
                continue;
            }
            String replacement = stringValue(rule.get("replacement"));
            try {
                if (isRegex(rule)) {
                    Pattern regex = Pattern.compile(pattern);
                    compiled.add(new Replacement(ruleName(rule), text -> regex.matcher(text).replaceAll(replacement)));
                } else {
                    compiled.add(new Replacement(ruleName(rule), text -> text.replace(pattern, replacement)));
                }
            } catch (IllegalArgumentException e) {
                if (warnings != null) warnings.add(ruleName(rule) + ": " + e.getMessage());
            }
        }
        return compiled;
    }

    private String replace(List<Replacement> rules, String current, List<String> warnings) {
        if (!current.contains("插图")) return replaceBlock(rules, current, warnings);
        var matcher = MARKER.matcher(current);
        StringBuilder output = new StringBuilder();
        int start = 0;
        while (matcher.find()) {
            int left = matcher.start();
            int right = matcher.end();
            if (left > start && current.charAt(left - 1) == '\n') {
                left--;
                if (left > start && current.charAt(left - 1) == '\r') left--;
            }
            if (right < current.length() && current.charAt(right) == '\r') right++;
            if (right < current.length() && current.charAt(right) == '\n') right++;
            output.append(replaceBlock(rules, current.substring(start, left), warnings)).append(current, left, right);
            start = right;
        }
        return output.append(replaceBlock(rules, current.substring(start), warnings)).toString();
    }

    private static final Pattern MARKER = Pattern.compile("(?m)^[\\t 　]*(?:\\[插图]|【插图】)[\\t 　]*$");

    private String replaceBlock(List<Replacement> rules, String current, List<String> warnings) {
        if (current.isEmpty()) return current;
        for (Replacement rule : rules) {
            try {
                current = rule.apply().apply(current);
            } catch (IllegalArgumentException | IndexOutOfBoundsException e) {
                if (warnings != null && !warnings.contains(rule.name() + ": " + e.getMessage())) {
                    warnings.add(rule.name() + ": " + e.getMessage());
                }
            }
        }
        return current;
    }

    private String version(String siteCode, List<Map<String, Object>> rules) {
        try {
            String json = crawlerObjectMapper.writeValueAsString(List.of("STAGED_V1", normalize(siteCode), rules));
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(json.getBytes(StandardCharsets.UTF_8))).substring(0, 16);
        } catch (Exception e) {
            return "unknown";
        }
    }

    private String ruleName(Map<String, Object> rule) {
        String name = stringValue(rule.get("name"));
        return name.isBlank() ? "未命名规则" : name;
    }

}
