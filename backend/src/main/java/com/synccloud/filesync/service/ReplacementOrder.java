package com.synccloud.filesync.service;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

final class ReplacementOrder {
    private ReplacementOrder() {}

    static String stage(Map<String, Object> rule) {
        if (!isRegex(rule)) return "LITERAL";
        return "FALLBACK".equals(rule.get("regexStage")) ? "FALLBACK" : "SPECIFIC";
    }

    static boolean applies(Map<String, Object> rule, String site) {
        return isEnabled(rule) && isContentScope(rule) && matchesSite(rule, site);
    }

    static Comparator<Map<String, Object>> comparator() {
        Comparator<Map<String, Object>> order = Comparator.comparingInt(ReplacementOrder::ruleOrder);
        return Comparator.<Map<String, Object>>comparingInt(r -> switch (stage(r)) {
                    case "LITERAL" -> 0;
                    case "SPECIFIC" -> 1;
                    default -> 2;
                }).thenComparingInt(r -> {
                    String pattern = stringValue(r.get("pattern"));
                    return isRegex(r) ? 0 : -pattern.codePointCount(0, pattern.length());
                }).thenComparing(order)
                .thenComparingLong(r -> r.get("id") instanceof Number n ? n.longValue() : 0);
    }

    static boolean isEnabled(Map<String, Object> rule) {
        Object value = firstPresent(rule, "isEnabled", "enabled", "enable");
        return value == null || Boolean.parseBoolean(String.valueOf(value));
    }

    static boolean isContentScope(Map<String, Object> rule) {
        Object scopeContent = rule.get("scopeContent");
        if (scopeContent != null) {
            return Boolean.parseBoolean(String.valueOf(scopeContent));
        }
        String scope = stringValue(rule.get("scope")).toLowerCase();
        return scope.isBlank() || scope.contains("content") || scope.contains("正文");
    }

    static boolean matchesSite(Map<String, Object> rule, String siteCode) {
        String site = normalize(siteCode);
        Object raw = firstPresent(rule, "siteCode", "site", "sites", "siteCodes");
        if (raw == null || site.isBlank()) {
            return true;
        }
        if (raw instanceof List<?> list) {
            return list.stream().map(String::valueOf).map(ReplacementOrder::normalize).anyMatch(value -> value.equals(site) || value.equals("*") || value.equals("all"));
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

    static boolean isRegex(Map<String, Object> rule) {
        Object value = rule.get("isRegex");
        return value == null || Boolean.parseBoolean(String.valueOf(value));
    }

    static int ruleOrder(Map<String, Object> rule) {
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

    static Object firstPresent(Map<String, Object> rule, String... keys) {
        for (String key : keys) {
            if (rule.containsKey(key)) {
                return rule.get(key);
            }
        }
        return null;
    }

    static String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    static String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase();
    }
}
