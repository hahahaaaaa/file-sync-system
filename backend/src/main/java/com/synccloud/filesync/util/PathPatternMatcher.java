package com.synccloud.filesync.util;

import java.util.regex.Pattern;
import java.util.List;
import java.util.ArrayList;

/**
 * 路径通配符匹配工具，支持星号问号等通配符模式
 */
public class PathPatternMatcher {

    /**
     * 将通配符模式转换为正则表达式
     */
    public static Pattern toRegex(String pattern) {
        if (pattern == null || pattern.isEmpty()) {
            return null;
        }
        StringBuilder regex = new StringBuilder();
        regex.append("(?i)"); // case insensitive
        int i = 0;
        while (i < pattern.length()) {
            char c = pattern.charAt(i);
            if (c == '*') {
                if (i + 1 < pattern.length() && pattern.charAt(i + 1) == '*') {
                    // ** 匹配任意路径段
                    if (i + 2 < pattern.length() && pattern.charAt(i + 2) == '/') {
                        regex.append("(.*/)?");
                        i += 3;
                    } else if (i == 0 || i == pattern.length() - 2) {
                        regex.append(".*");
                        i += 2;
                    } else {
                        regex.append(".*");
                        i += 2;
                    }
                } else {
                    // * 匹配单路径段内任意字符
                    regex.append("[^/]*");
                    i++;
                }
            } else if (c == '?') {
                regex.append("[^/]");
                i++;
            } else if (c == '[') {
                int close = pattern.indexOf(']', i);
                if (close > i) {
                    regex.append(pattern, i, close + 1);
                    i = close + 1;
                } else {
                    regex.append("\\[");
                    i++;
                }
            } else if (".+^${}()|\\\\".indexOf(c) >= 0) {
                regex.append("\\").append(c);
                i++;
            } else {
                regex.append(c);
                i++;
            }
        }
        return Pattern.compile(regex.toString());
    }

    /**
     * 检查路径是否匹配单个模式
     */
    public static boolean matches(String path, String pattern) {
        Pattern p = toRegex(pattern);
        if (p == null) return true;
        // 匹配完整路径或仅文件名
        String fileName = path.contains("/") ? path.substring(path.lastIndexOf('/') + 1)
                : path.contains("\\") ? path.substring(path.lastIndexOf('\\') + 1) : path;
        return p.matcher(path).matches() || p.matcher(fileName).matches();
    }

    /**
     * 检查路径是否匹配任一包含模式
     */
    public static boolean matchesAnyInclude(String path, List<String> patterns) {
        if (patterns == null || patterns.isEmpty()) return true;
        for (String p : patterns) {
            if (matches(path, p)) return true;
        }
        return false;
    }

    /**
     * 检查路径是否匹配任一排除模式
     */
    public static boolean matchesAnyExclude(String path, List<String> patterns) {
        if (patterns == null || patterns.isEmpty()) return false;
        for (String p : patterns) {
            if (matches(path, p)) return true;
        }
        return false;
    }

    /**
     * 解析逗号分隔的模式字符串为列表
     */
    public static List<String> parsePatterns(String patternsStr) {
        if (patternsStr == null || patternsStr.isBlank()) return new ArrayList<>();
        List<String> result = new ArrayList<>();
        for (String p : patternsStr.split(",")) {
            p = p.trim();
            if (!p.isEmpty()) {
                result.add(p);
            }
        }
        return result;
    }
}
