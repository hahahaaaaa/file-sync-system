package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.NovelArticle;
import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.entity.NovelContentSegment;
import com.synccloud.filesync.repository.NovelChapterRepository;
import com.synccloud.filesync.repository.NovelContentSegmentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class NovelContentReadService {
    private static final Pattern MARKDOWN_HEADING_PREFIX = Pattern.compile("^#{1,6}\\s*");
    private static final Pattern HTML_STRIP_TAGS = Pattern.compile("(?is)<[^>]+>");
    private static final Pattern HTML_TITLE_TAG = Pattern.compile("^(?:h[1-6]|p|div|span)$", Pattern.CASE_INSENSITIVE);

    private final NovelChapterRepository chapterRepository;
    private final NovelContentSegmentRepository segmentRepository;

    public String readArticleText(NovelArticle article) {
        List<NovelChapter> chapters = chapterRepository.findByArticleIdOrderByChapterNoAsc(article.getId());
        if (!chapters.isEmpty()) {
            fillChaptersContent(chapters);
            String content = chapters.stream()
                    .map(this::formatChapterText)
                    .filter(value -> value != null && !value.isBlank())
                    .collect(Collectors.joining("\n\n"));
            return content.isBlank() ? article.getContentText() : content;
        }
        String segmented = joinSegments(segmentRepository.findByArticleIdAndChapterIdIsNullOrderBySegmentNoAsc(article.getId()), ContentKind.TEXT);
        return segmented == null ? article.getContentText() : segmented;
    }

    public String readArticleMarkdown(NovelArticle article) {
        List<NovelChapter> chapters = chapterRepository.findByArticleIdOrderByChapterNoAsc(article.getId());
        if (!chapters.isEmpty()) {
            fillChaptersContent(chapters);
            String content = chapters.stream()
                    .map(this::formatChapterMarkdown)
                    .filter(value -> value != null && !value.isBlank())
                    .collect(Collectors.joining("\n\n"));
            return content.isBlank() ? article.getContentMarkdown() : content;
        }
        String segmented = joinSegments(segmentRepository.findByArticleIdAndChapterIdIsNullOrderBySegmentNoAsc(article.getId()), ContentKind.MARKDOWN);
        return segmented == null ? article.getContentMarkdown() : segmented;
    }

    public String readArticleHtml(NovelArticle article) {
        List<NovelChapter> chapters = chapterRepository.findByArticleIdOrderByChapterNoAsc(article.getId());
        if (!chapters.isEmpty()) {
            fillChaptersContent(chapters);
            String content = chapters.stream()
                    .map(this::formatChapterHtml)
                    .filter(value -> value != null && !value.isBlank())
                    .collect(Collectors.joining("\n"));
            return content.isBlank() ? article.getContentHtml() : content;
        }
        String segmented = joinSegments(segmentRepository.findByArticleIdAndChapterIdIsNullOrderBySegmentNoAsc(article.getId()), ContentKind.HTML);
        return segmented == null ? article.getContentHtml() : segmented;
    }

    public NovelChapter fillChapterContent(NovelChapter chapter) {
        fillChapterContent(chapter, segmentRepository.findByChapterIdOrderBySegmentNoAsc(chapter.getId()));
        return chapter;
    }

    public List<NovelChapter> fillChaptersContent(List<NovelChapter> chapters) {
        if (chapters == null || chapters.isEmpty()) {
            return chapters;
        }
        Map<Long, List<NovelContentSegment>> segmentsByChapterId = loadChapterSegmentMap(chapters);
        for (NovelChapter chapter : chapters) {
            fillChapterContent(chapter, segmentsByChapterId.getOrDefault(chapter.getId(), List.of()));
        }
        return chapters;
    }

    public String readChapterText(NovelChapter chapter) {
        return stripLeadingChapterTitle(rawChapterText(chapter), chapter.getTitle());
    }

    /** 合集识别必须保留正文里的第一行章标记。 */
    public String rawChapterText(NovelChapter chapter) {
        String content = chapter.getContentText();
        if (content == null || content.isBlank()) {
            content = joinSegments(segmentRepository.findByChapterIdOrderBySegmentNoAsc(chapter.getId()), ContentKind.TEXT);
        }
        return content;
    }

    public String readChapterMarkdown(NovelChapter chapter) {
        String content = chapter.getContentMarkdown();
        if (content == null || content.isBlank()) {
            content = joinSegments(segmentRepository.findByChapterIdOrderBySegmentNoAsc(chapter.getId()), ContentKind.MARKDOWN);
        }
        if (content == null || content.isBlank()) {
            content = readChapterText(chapter);
        }
        return stripLeadingChapterTitle(content, chapter.getTitle());
    }

    public String readChapterHtml(NovelChapter chapter) {
        String content = chapter.getContentHtml();
        if (content == null || content.isBlank()) {
            content = joinSegments(segmentRepository.findByChapterIdOrderBySegmentNoAsc(chapter.getId()), ContentKind.HTML);
        }
        return stripLeadingChapterTitleHtml(content, chapter.getTitle());
    }

    private void fillChapterContent(NovelChapter chapter, List<NovelContentSegment> segments) {
        String text = joinSegments(segments, ContentKind.TEXT);
        if (text == null) {
            text = chapter.getContentText();
        }
        chapter.setContentText(stripLeadingChapterTitle(text, chapter.getTitle()));

        String html = joinSegments(segments, ContentKind.HTML);
        if (html == null) {
            html = chapter.getContentHtml();
        }
        chapter.setContentHtml(stripLeadingChapterTitleHtml(html, chapter.getTitle()));

        String markdown = joinSegments(segments, ContentKind.MARKDOWN);
        if (markdown == null) {
            markdown = chapter.getContentMarkdown();
        }
        if (markdown == null || markdown.isBlank()) {
            markdown = chapter.getContentText();
        }
        chapter.setContentMarkdown(stripLeadingChapterTitle(markdown, chapter.getTitle()));
    }

    private Map<Long, List<NovelContentSegment>> loadChapterSegmentMap(List<NovelChapter> chapters) {
        Set<Long> chapterIds = chapters.stream()
                .map(NovelChapter::getId)
                .filter(id -> id != null)
                .collect(Collectors.toSet());
        if (chapterIds.isEmpty() || chapters.stream().allMatch(this::hasAllDirectChapterContent)) {
            return Map.of();
        }

        return chapters.stream()
                .map(NovelChapter::getArticleId)
                .filter(articleId -> articleId != null)
                .distinct()
                .flatMap(articleId -> segmentRepository.findByArticleIdOrderBySegmentNoAsc(articleId).stream())
                .filter(segment -> segment.getChapterId() != null && chapterIds.contains(segment.getChapterId()))
                .collect(Collectors.groupingBy(
                        NovelContentSegment::getChapterId,
                        Collectors.collectingAndThen(Collectors.toList(), Collections::unmodifiableList)
                ));
    }

    private boolean hasAllDirectChapterContent(NovelChapter chapter) {
        return hasText(chapter.getContentText())
                && hasText(chapter.getContentHtml())
                && hasText(chapter.getContentMarkdown());
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private String formatChapterText(NovelChapter chapter) {
        String content = readChapterText(chapter);
        String title = chapter.getTitle();
        if (title == null || title.isBlank()) {
            return content;
        }
        if (content == null || content.isBlank()) {
            return title;
        }
        return title + "\n\n" + content;
    }

    private String formatChapterMarkdown(NovelChapter chapter) {
        String content = readChapterMarkdown(chapter);
        String title = chapter.getTitle();
        if (title == null || title.isBlank()) {
            content = content == null || content.isBlank() ? readChapterText(chapter) : content;
            return content;
        }
        if (content == null || content.isBlank()) {
            return "## " + title;
        }
        return "## " + title + "\n\n" + content;
    }

    private String formatChapterHtml(NovelChapter chapter) {
        String content = readChapterHtml(chapter);
        String title = chapter.getTitle();
        if (title == null || title.isBlank()) {
            return content == null || content.isBlank() ? null : content;
        }
        return "<section><h2>" + escape(title) + "</h2>" + (content == null ? "" : content) + "</section>";
    }

    private String joinSegments(List<NovelContentSegment> segments, ContentKind kind) {
        if (segments == null || segments.isEmpty()) {
            return null;
        }
        String joined = segments.stream()
                .map(segment -> content(segment, kind))
                .filter(value -> value != null && !value.isBlank())
                .collect(Collectors.joining());
        return joined == null || joined.isBlank() ? null : joined;
    }

    private String content(NovelContentSegment segment, ContentKind kind) {
        return switch (kind) {
            case TEXT -> segment.getContentText();
            case HTML -> segment.getContentHtml();
            case MARKDOWN -> segment.getContentMarkdown();
        };
    }

    private enum ContentKind {
        TEXT,
        HTML,
        MARKDOWN
    }

    private String escape(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    private String stripLeadingChapterTitle(String content, String chapterTitle) {
        if (content == null || content.isBlank() || chapterTitle == null || chapterTitle.isBlank()) {
            return content;
        }
        String normalized = normalizeLineEndings(content);
        int titleStart = firstNonBlankLineStart(normalized);
        if (titleStart >= normalized.length()) {
            return normalized;
        }
        int titleEnd = lineEnd(normalized, titleStart);
        String firstLine = normalized.substring(titleStart, titleEnd);
        String candidateTitle = MARKDOWN_HEADING_PREFIX.matcher(firstLine.trim()).replaceFirst("").trim();
        if (!normalizeComparable(candidateTitle).equals(normalizeComparable(chapterTitle))) {
            return normalized;
        }

        int bodyStart = titleEnd;
        if (bodyStart < normalized.length() && normalized.charAt(bodyStart) == '\n') {
            bodyStart++;
        }
        while (bodyStart < normalized.length()) {
            int lineEnd = lineEnd(normalized, bodyStart);
            String line = normalized.substring(bodyStart, lineEnd);
            if (!line.trim().isEmpty()) {
                break;
            }
            bodyStart = lineEnd;
            if (bodyStart < normalized.length() && normalized.charAt(bodyStart) == '\n') {
                bodyStart++;
            }
        }

        String remainder = normalized.substring(Math.min(bodyStart, normalized.length()));
        return remainder.isBlank() ? null : remainder;
    }

    private String normalizeLineEndings(String value) {
        return value.replace("\r\n", "\n").replace('\r', '\n');
    }

    private String stripLeadingChapterTitleHtml(String content, String chapterTitle) {
        if (content == null || content.isBlank() || chapterTitle == null || chapterTitle.isBlank()) {
            return content;
        }
        String normalized = normalizeLineEndings(content);
        int start = firstNonWhitespaceIndex(normalized);
        if (start >= normalized.length() || normalized.charAt(start) != '<') {
            return normalized;
        }
        int openEnd = normalized.indexOf('>', start);
        if (openEnd < 0) {
            return normalized;
        }
        String openTag = normalized.substring(start + 1, openEnd).trim();
        if (openTag.isEmpty() || openTag.charAt(0) == '!' || openTag.charAt(0) == '/') {
            return normalized;
        }
        String tagName = firstTagName(openTag);
        if (tagName == null || !HTML_TITLE_TAG.matcher(tagName).matches()) {
            return normalized;
        }
        String closingTag = "</" + tagName + ">";
        String lower = normalized.toLowerCase(Locale.ROOT);
        int closeStart = lower.indexOf(closingTag, openEnd + 1);
        if (closeStart < 0) {
            return normalized;
        }

        String innerText = normalizeComparable(
                HTML_STRIP_TAGS.matcher(normalized.substring(openEnd + 1, closeStart))
                        .replaceAll(" ")
                        .replace("&nbsp;", " ")
                        .replace("&amp;", "&")
                        .replace("&lt;", "<")
                        .replace("&gt;", ">")
                        .replace("&quot;", "\"")
                        .replace("&#39;", "'")
        );
        if (!innerText.equals(normalizeComparable(chapterTitle))) {
            return normalized;
        }

        String remainder = normalized.substring(closeStart + closingTag.length()).trim();
        return remainder.isBlank() ? null : remainder;
    }

    private int firstNonWhitespaceIndex(String value) {
        int index = 0;
        while (index < value.length() && Character.isWhitespace(value.charAt(index))) {
            index++;
        }
        return index;
    }

    private String firstTagName(String openTag) {
        int index = 0;
        while (index < openTag.length()) {
            char ch = openTag.charAt(index);
            if (Character.isWhitespace(ch) || ch == '/') {
                break;
            }
            index++;
        }
        if (index <= 0) {
            return null;
        }
        return openTag.substring(0, index).toLowerCase(Locale.ROOT);
    }

    private int firstNonBlankLineStart(String value) {
        int start = 0;
        while (start < value.length()) {
            int end = lineEnd(value, start);
            if (!value.substring(start, end).trim().isEmpty()) {
                return start;
            }
            start = end;
            if (start < value.length() && value.charAt(start) == '\n') {
                start++;
            }
        }
        return value.length();
    }

    private int lineEnd(String value, int start) {
        int end = value.indexOf('\n', start);
        return end < 0 ? value.length() : end;
    }

    private String normalizeComparable(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        String normalized = Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        return normalized.replaceAll("\\s+", "");
    }
}
