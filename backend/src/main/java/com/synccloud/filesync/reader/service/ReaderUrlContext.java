package com.synccloud.filesync.reader.service;

import java.net.URI;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * legado 书源的 URL 参数上下文工具。
 *
 * <p>对齐 reader-server 原项目 {@code io.legado.app.model.analyzeRule.AnalyzeUrl}：
 * 书源规则常把请求参数写成 {@code https://host/path,{ "headers": {...} }}，逗号后的 JSON
 * 是 legado 的 UrlOption（method / headers / body / js）。原项目 {@code WebBook.getChapterList}
 * 以 {@code book.bookUrl} 作 baseUrl、{@code book.tocUrl} 作请求 URL，两者都保留各自的
 * UrlOption；本项目的无状态四阶段接口必须显式把 bookUrl 的 UrlOption 继承给 tocUrl 与
 * chapterUrl，否则七猫这类需要 app-version 请求头的书源会「目录为空」。</p>
 *
 * <p>{@code paramPattern} 与内核一致：只在逗号后紧跟 {@code {} 时才切分，
 * 避免误伤 query 里本身带逗号的地址。</p>
 */
public final class ReaderUrlContext {

    private static final Pattern OPTIONS = Pattern.compile("\\s*,\\s*(?=\\{)");

    private ReaderUrlContext() {
    }

    /** 返回逗号后的 UrlOption 片段（含逗号），没有则返回空串。 */
    public static String optionsOf(String url) {
        if (url == null || url.isBlank()) return "";
        Matcher matcher = OPTIONS.matcher(url);
        return matcher.find() ? url.substring(matcher.start()) : "";
    }

    /** 去掉 UrlOption，只留地址本体；顺带清理规则拼接遗留的孤立尾逗号。 */
    public static String stripOptions(String url) {
        if (url == null || url.isBlank()) return url == null ? null : "";
        Matcher matcher = OPTIONS.matcher(url);
        String base = matcher.find() ? url.substring(0, matcher.start()) : url;
        base = base.trim();
        while (base.endsWith(",")) base = base.substring(0, base.length() - 1).trim();
        return base;
    }

    /**
     * 把 source（通常是搜索结果 bookUrl）的 UrlOption 继承给 target（tocUrl / chapterUrl）。
     * target 自己已带 UrlOption 时以 target 为准；source 没有则原样返回 target。
     */
    public static String inherit(String target, String source) {
        if (target == null || target.isBlank()) return target;
        String sourceOptions = optionsOf(source);
        if (sourceOptions.isEmpty() || !optionsOf(target).isEmpty()) return target;
        String base = stripOptions(target);
        String json = sourceOptions.trim();
        if (json.startsWith(",")) json = json.substring(1).trim();
        if (json.isEmpty()) return target;
        return base + "," + json;
    }

    /**
     * 相对地址按 base 补全，同时保留 UrlOption。base 自身可能带 UrlOption 或 #fragment，
     * 补全前先剥掉，避免 URI.resolve 把参数拼进路径。
     */
    public static String absolute(String url, String base) {
        if (url == null || url.isBlank()) return url;
        String options = optionsOf(url);
        String path = stripOptions(url);
        if (!path.startsWith("http://") && !path.startsWith("https://")) {
            String cleanBase = base == null ? "" : stripOptions(base);
            if (!cleanBase.isBlank()) {
                try {
                    path = URI.create(cleanBase).resolve(path).toString();
                } catch (Exception ignored) {
                    // 书源地址非法时保持原值，由内核给出明确错误
                }
            }
        }
        return path + options;
    }

    /** 取 host 用于书源归属判断，带 UrlOption 的地址也能解析。 */
    public static String hostOf(String url) {
        try {
            return URI.create(stripOptions(url)).getHost();
        } catch (Exception e) {
            return null;
        }
    }
}
