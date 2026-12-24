package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.NovelContentSegment;
import com.synccloud.filesync.repository.NovelContentSegmentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

@Service
@RequiredArgsConstructor
public class NovelContentWriteService {
    public static final int PREVIEW_LENGTH = 5000;
    private static final int DIRECT_CHAPTER_TEXT_LIMIT_BYTES = 2 * 1024 * 1024;
    private static final int SEGMENT_BYTES = 768 * 1024;

    private final NovelContentSegmentRepository segmentRepository;

    public String preview(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String trimmed = text.trim();
        return trimmed.length() <= PREVIEW_LENGTH ? trimmed : trimmed.substring(0, PREVIEW_LENGTH);
    }

    public boolean shouldSplitChapter(String text, String html, String markdown) {
        return utf8Bytes(text) > DIRECT_CHAPTER_TEXT_LIMIT_BYTES
                || utf8Bytes(html) > DIRECT_CHAPTER_TEXT_LIMIT_BYTES
                || utf8Bytes(markdown) > DIRECT_CHAPTER_TEXT_LIMIT_BYTES;
    }

    public void replaceArticleSegments(Long articleId, String title, String text, String html, String markdown) {
        segmentRepository.deleteByArticleIdAndChapterIdIsNull(articleId);
        segmentRepository.flush();
        saveSegments(articleId, null, "ARTICLE", title, text, html, markdown);
    }

    public void clearArticleSegments(Long articleId) {
        segmentRepository.deleteByArticleIdAndChapterIdIsNull(articleId);
        segmentRepository.flush();
    }

    public void clearAllArticleContent(Long articleId) {
        segmentRepository.deleteByArticleId(articleId);
        segmentRepository.flush();
    }

    public void replaceChapterSegments(Long articleId, Long chapterId, String title, String text, String html, String markdown) {
        segmentRepository.deleteByChapterId(chapterId);
        segmentRepository.flush();
        saveSegments(articleId, chapterId, "CHAPTER", title, text, html, markdown);
    }

    public void clearChapterSegments(Long chapterId) {
        segmentRepository.deleteByChapterId(chapterId);
        segmentRepository.flush();
    }

    public Long wordCount(String text) {
        if (text == null || text.isBlank()) {
            return 0L;
        }
        return (long) text.replaceAll("\\s+", "").length();
    }

    public Long contentBytes(String text, String html, String markdown) {
        return (long) Math.max(utf8Bytes(text), Math.max(utf8Bytes(html), utf8Bytes(markdown)));
    }

    /** 章节/整本正文字段的 content_hash（与分段表同算法）。 */
    public String contentHash(String text) {
        return hash(text);
    }

    private void saveSegments(Long articleId, Long chapterId, String segmentType, String title, String text, String html, String markdown) {
        List<String> textParts = splitByUtf8Bytes(text);
        List<String> htmlParts = splitByUtf8Bytes(html);
        List<String> markdownParts = splitByUtf8Bytes(markdown);
        int count = Math.max(textParts.size(), Math.max(htmlParts.size(), markdownParts.size()));
        if (count == 0) {
            return;
        }
        List<NovelContentSegment> segments = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            String textPart = part(textParts, i);
            String htmlPart = part(htmlParts, i);
            String markdownPart = part(markdownParts, i);
            segments.add(NovelContentSegment.builder()
                    .articleId(articleId)
                    .chapterId(chapterId)
                    .segmentNo(i + 1)
                    .segmentType(segmentType)
                    .title(title)
                    .contentText(textPart)
                    .contentHtml(htmlPart)
                    .contentMarkdown(markdownPart)
                    .contentHash(hash(preferContent(textPart, markdownPart, htmlPart)))
                    .wordCount(wordCount(textPart))
                    .contentBytes(contentBytes(textPart, htmlPart, markdownPart))
                    .build());
        }
        segmentRepository.saveAll(segments);
    }

    private String preferContent(String text, String markdown, String html) {
        if (text != null) {
            return text;
        }
        if (markdown != null) {
            return markdown;
        }
        return html;
    }

    private List<String> splitByUtf8Bytes(String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        List<String> parts = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        int currentBytes = 0;
        for (int offset = 0; offset < value.length(); ) {
            int codePoint = value.codePointAt(offset);
            String s = new String(Character.toChars(codePoint));
            int bytes = s.getBytes(StandardCharsets.UTF_8).length;
            if (currentBytes > 0 && currentBytes + bytes > SEGMENT_BYTES) {
                parts.add(current.toString());
                current.setLength(0);
                currentBytes = 0;
            }
            current.append(s);
            currentBytes += bytes;
            offset += Character.charCount(codePoint);
        }
        if (!current.isEmpty()) {
            parts.add(current.toString());
        }
        return parts;
    }

    private String part(List<String> parts, int index) {
        return index < parts.size() ? parts.get(index) : null;
    }

    private int utf8Bytes(String value) {
        return value == null ? 0 : value.getBytes(StandardCharsets.UTF_8).length;
    }

    private String hash(String value) {
        if (value == null) {
            return null;
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            return null;
        }
    }
}
