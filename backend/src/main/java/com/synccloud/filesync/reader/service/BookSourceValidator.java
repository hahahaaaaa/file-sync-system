package com.synccloud.filesync.reader.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.reader.dto.BookSourceValidationDTO.Check;
import com.synccloud.filesync.reader.spi.BookSourceRecord;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 书源静态校验（纯函数，不访问数据库与网络，便于单测）。
 *
 * 判据来自 G10 书源结构化列：能定位站点、能搜索、能拿目录、能拿正文，
 * 且原始 rule_json 可回放。缺失详情规则只给提示，不算失败——不少站点直接用搜索结果字段。
 */
public final class BookSourceValidator {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Set<String> TYPES = Set.of("text", "audio", "image", "download");

    private BookSourceValidator() {
    }

    public static List<Check> check(BookSourceRecord r) {
        List<Check> checks = new ArrayList<>();
        if (r == null) {
            return List.of(new Check("书源记录", false, "书源不存在"));
        }

        checks.add(checkUrl(r.getBookSourceUrl()));
        checks.add(new Check("书源名称", notBlank(r.getName()),
                notBlank(r.getName()) ? "已配置" : "缺少 bookSourceName"));

        boolean hasSearchEntry = notBlank(r.getSearchUrl()) || notBlank(r.getExploreUrl())
                || notBlank(r.getRuleSearch());
        checks.add(new Check("搜索入口", hasSearchEntry, hasSearchEntry
                ? "已配置" : "searchUrl / exploreUrl / ruleSearch 全部为空"));
        checks.add(new Check("搜索规则", notBlank(r.getRuleSearch()), notBlank(r.getRuleSearch())
                ? "已配置" : "缺少 ruleSearch，无法解析搜索结果"));

        // 详情规则可省略：内核会用搜索结果里的 bookUrl 直接取目录
        checks.add(new Check("详情规则", true, notBlank(r.getRuleBookInfo())
                ? "已配置" : "未提供 ruleBookInfo，将使用搜索结果字段（可省略）"));

        checks.add(new Check("目录规则", notBlank(r.getRuleToc()), notBlank(r.getRuleToc())
                ? "已配置" : "缺少 ruleToc，无法解析章节目录"));
        checks.add(new Check("正文规则", notBlank(r.getRuleContent()), notBlank(r.getRuleContent())
                ? "已配置" : "缺少 ruleContent，无法解析正文"));

        checks.add(checkRuleJson(r.getRuleJson(), r.getBookSourceUrl()));
        checks.add(checkHeader(r.getHeader()));

        String type = r.getBookSourceType() == null ? "text"
                : r.getBookSourceType().toLowerCase(Locale.ROOT);
        checks.add(new Check("书源类型", TYPES.contains(type),
                TYPES.contains(type) ? type : "未知类型 " + r.getBookSourceType()));
        return checks;
    }

    public static boolean allOk(List<Check> checks) {
        return checks != null && !checks.isEmpty() && checks.stream().allMatch(Check::ok);
    }

    private static Check checkUrl(String url) {
        if (!notBlank(url)) return new Check("书源地址", false, "缺少 bookSourceUrl");
        String lower = url.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return new Check("书源地址", false, "仅支持 http/https 书源地址");
        }
        try {
            URI uri = URI.create(url);
            if (uri.getHost() == null || uri.getHost().isBlank()) {
                return new Check("书源地址", false, "书源地址缺少域名");
            }
        } catch (IllegalArgumentException e) {
            // 书源地址可能含 Legado 模板占位符，只校验 scheme 与域名前缀，不强制 URI 解析
            String hostPart = url.substring(lower.indexOf("://") + 3).split("[/?#]", 2)[0];
            if (hostPart.isBlank()) return new Check("书源地址", false, "书源地址缺少域名");
        }
        return new Check("书源地址", true, "已配置");
    }

    private static Check checkRuleJson(String ruleJson, String url) {
        if (!notBlank(ruleJson)) return new Check("规则 JSON", false, "缺少原始 rule_json，无法回放");
        try {
            JsonNode node = MAPPER.readTree(ruleJson);
            if (node == null || !node.isObject()) {
                return new Check("规则 JSON", false, "rule_json 根节点不是对象");
            }
            if (!node.hasNonNull("bookSourceUrl")) {
                return new Check("规则 JSON", false, "rule_json 缺少 bookSourceUrl");
            }
            if (notBlank(url) && !url.equals(node.get("bookSourceUrl").asText())) {
                return new Check("规则 JSON", false, "rule_json 中的 bookSourceUrl 与结构化列不一致");
            }
            return new Check("规则 JSON", true, "可解析且与结构化列一致");
        } catch (Exception e) {
            return new Check("规则 JSON", false, "rule_json 解析失败: " + shortText(e.getMessage()));
        }
    }

    private static Check checkHeader(String header) {
        if (!notBlank(header)) return new Check("请求头", true, "未自定义 header（使用默认）");
        String trimmed = header.trim();
        if (!trimmed.startsWith("{")) {
            return new Check("请求头", true, "已配置（Legado header 字符串格式）");
        }
        try {
            JsonNode node = MAPPER.readTree(header);
            return new Check("请求头", node != null && node.isObject(),
                    node != null && node.isObject() ? "已配置" : "header 不是合法 JSON 对象");
        } catch (Exception e) {
            return new Check("请求头", false, "header 不是合法 JSON 对象: " + shortText(e.getMessage()));
        }
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    private static String shortText(String value) {
        if (value == null) return "";
        return value.length() <= 120 ? value : value.substring(0, 120);
    }
}
