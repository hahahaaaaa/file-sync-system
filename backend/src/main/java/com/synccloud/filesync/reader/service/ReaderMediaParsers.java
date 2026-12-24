package com.synccloud.filesync.reader.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import java.net.URI;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * G30/G31：音频 URL 与图片 URL 的正文解析工具。
 *
 * 内核 BookChapter.resourceUrl 只有声明、全仓无赋值（见实施清单 G30），
 * 多 URL 音频源必须在适配层从「章节详情页 → 音频 URL」正文里补解析；
 * 图片源的正文是 HTML 片段，需提取 img 列表交给 ReaderImageMode 渲染，
 * 并把原始 HTML 保留进 novel_chapter.content_html 供图片代理做白名单校验。
 */
public final class ReaderMediaParsers {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_IMAGES = 200;

    private static final Pattern AUDIO_URL = Pattern.compile(
            "https?://[^\\s\"'<>]+?\\.(?:mp3|m4a|aac|wav|ogg|flac|wma|opus|ape)(?:\\?[^\\s\"'<>]*)?",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern PLAIN_URL = Pattern.compile("^https?://[^\\s\"'<>]+$", Pattern.CASE_INSENSITIVE);
    private static final Pattern IMAGE_LINE = Pattern.compile(
            "^https?://[^\\s\"'<>]+?\\.(?:jpg|jpeg|png|gif|webp|bmp|avif)(?:\\?[^\\s\"'<>]*)?$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern AUDIO_JSON_KEY = Pattern.compile(
            "(url|audio|src|play|media|resource|mp3|link)", Pattern.CASE_INSENSITIVE);

    private static final String[] IMG_ATTRS = {
            "src", "data-src", "data-original", "data-lazy-src", "data-url", "data-echo"
    };

    private ReaderMediaParsers() {
    }

    /**
     * 从章节正文里解析音频真实 URL。优先级：
     * ① 整段就是一个 URL；② HTML 的 audio/source 标签；③ 正文里的音频后缀直链；
     * ④ JSON 响应里的 url/playUrl 等字段。找不到返回 null。
     */
    public static String extractAudioUrl(String content) {
        if (content == null || content.isBlank()) return null;
        String trimmed = content.trim();
        if (PLAIN_URL.matcher(trimmed).matches()) return trimmed;

        if (looksLikeJson(trimmed)) {
            String fromJson = findUrlInJson(trimmed);
            if (fromJson != null) return fromJson;
        }

        if (looksLikeHtml(trimmed)) {
            Document doc = Jsoup.parseBodyFragment(trimmed);
            for (String attr : new String[]{"src", "data-src", "data-url", "href"}) {
                for (Element el : doc.select("[" + attr + "]")) {
                    String candidate = resolveCandidate(el.attr(attr));
                    if (candidate != null && looksLikeAudio(candidate)) return candidate;
                }
            }
        }

        Matcher matcher = AUDIO_URL.matcher(trimmed);
        if (matcher.find()) return matcher.group();
        return null;
    }

    /** 从章节正文（HTML 或逐行 URL）提取图片 URL，去重并保持出现顺序。 */
    public static List<String> extractImageUrls(String content) {
        Set<String> result = new LinkedHashSet<>();
        if (content == null || content.isBlank()) return List.of();
        String trimmed = content.trim();

        if (looksLikeHtml(trimmed)) {
            Document doc = Jsoup.parseBodyFragment(trimmed);
            for (Element img : doc.select("img")) {
                for (String attr : IMG_ATTRS) {
                    String value = img.attr(attr);
                    if (!value.isBlank() && !value.startsWith("data:")) {
                        result.add(value.trim());
                        break;
                    }
                }
            }
        }
        if (result.isEmpty()) {
            for (String line : trimmed.split("\\R")) {
                String candidate = line.trim().replaceAll("^[\"']|[\"']$", "");
                if (IMAGE_LINE.matcher(candidate).matches()) result.add(candidate);
            }
        }
        if (result.size() > MAX_IMAGES) {
            List<String> limited = new ArrayList<>(result);
            return List.copyOf(limited.subList(0, MAX_IMAGES));
        }
        return List.copyOf(result);
    }

    /** 把 HTML 正文压成纯文本，用于图片章节的 content_text 与字数统计。 */
    public static String stripHtml(String content) {
        if (content == null || content.isBlank()) return "";
        if (!looksLikeHtml(content)) return content.trim();
        return Jsoup.parseBodyFragment(content).text().trim();
    }

    public static boolean looksLikeHtml(String value) {
        if (value == null) return false;
        return value.contains("<img") || value.contains("<audio") || value.contains("<source")
                || value.contains("<p") || value.contains("<div") || value.contains("<br")
                || value.contains("</");
    }

    /** 纯 URL 判断（含任意后缀，音频源常带签名参数、无扩展名）。 */
    public static boolean isPlainUrl(String value) {
        return value != null && PLAIN_URL.matcher(value.trim()).matches();
    }

    private static boolean looksLikeJson(String value) {
        return value.startsWith("{") && value.endsWith("}");
    }

    private static boolean looksLikeAudio(String url) {
        if (!isSafeHttp(url)) return false;
        return AUDIO_URL.matcher(url).find() || url.contains(".mp3") || url.contains("audio")
                || url.contains("play") || url.contains("media");
    }

    private static String resolveCandidate(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (!isSafeHttp(value)) return null;
        return value;
    }

    private static boolean isSafeHttp(String value) {
        if (value == null || value.isBlank() || !PLAIN_URL.matcher(value).matches()) return false;
        try {
            String scheme = URI.create(value).getScheme();
            return "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme);
        } catch (Exception e) {
            return false;
        }
    }

    /** 在 JSON 响应里找一个像音频地址的字段值，避免为每种音频源写一套规则。 */
    private static String findUrlInJson(String json) {
        try {
            JsonNode root = MAPPER.readTree(json);
            return scanJson(root, 0);
        } catch (Exception e) {
            return null;
        }
    }

    private static String scanJson(JsonNode node, int depth) {
        if (node == null || depth > 6) return null;
        if (node.isTextual()) return isSafeHttp(node.asText()) ? node.asText() : null;
        if (node.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                if (AUDIO_JSON_KEY.matcher(field.getKey()).find()) {
                    String found = scanJson(field.getValue(), depth + 1);
                    if (found != null) return found;
                }
            }
            // 次级：其它字段里也扫一遍，兼容 {"data":{"playUrl":...}} 之外的结构
            fields = node.fields();
            while (fields.hasNext()) {
                String found = scanJson(fields.next().getValue(), depth + 1);
                if (found != null) return found;
            }
        } else if (node.isArray()) {
            for (JsonNode child : node) {
                String found = scanJson(child, depth + 1);
                if (found != null) return found;
            }
        }
        return null;
    }
}
