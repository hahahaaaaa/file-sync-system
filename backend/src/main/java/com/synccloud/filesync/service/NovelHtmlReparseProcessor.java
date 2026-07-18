package com.synccloud.filesync.service;

import lombok.Builder;
import lombok.Data;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

@Component
public class NovelHtmlReparseProcessor {
    private static final Pattern BLOCK_BREAK = Pattern.compile("(?i)</?(p|div|br|section|article|h[1-6]|li|tr)[^>]*>");
    private static final Pattern TAGS = Pattern.compile("(?is)<[^>]+>");
    private static final Pattern BLANK_LINES = Pattern.compile("\\n{3,}");

    public ParsedContent parse(String html, String fallbackText, boolean fallbackToText, boolean refreshMarkdown) {
        List<String> warnings = new ArrayList<>();
        if (html == null || html.isBlank()) {
            if (!fallbackToText) {
                throw new IllegalArgumentException("contentHtml为空，无法基于HTML重解析");
            }
            warnings.add("contentHtml为空，已使用现有纯文本降级生成");
            String text = fallbackText == null ? "" : fallbackText.trim();
            return ParsedContent.builder()
                    .contentText(text)
                    .contentMarkdown(refreshMarkdown ? text : null)
                    .warnings(warnings)
                    .build();
        }
        String text = htmlToText(html);
        if (refreshMarkdown) {
            warnings.add("Markdown转换库未配置，contentMarkdown已按纯文本降级生成");
        }
        return ParsedContent.builder()
                .contentText(text)
                .contentMarkdown(refreshMarkdown ? text : null)
                .warnings(warnings)
                .build();
    }

    private String htmlToText(String html) {
        String text = BLOCK_BREAK.matcher(html).replaceAll("\n");
        text = TAGS.matcher(text).replaceAll("");
        text = decodeEntities(text);
        text = text.replace("\r\n", "\n").replace('\r', '\n');
        text = text.replaceAll("[\\t\\x0B\\f ]+", " ");
        text = text.replaceAll(" *\\n *", "\n");
        return BLANK_LINES.matcher(text.trim()).replaceAll("\n\n");
    }

    private String decodeEntities(String value) {
        return value.replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'");
    }

    @Data
    @Builder
    public static class ParsedContent {
        private String contentText;
        private String contentMarkdown;
        private List<String> warnings;
    }
}
