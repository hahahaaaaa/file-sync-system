package com.synccloud.filesync.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.dto.NovelArticleDetailDTO;
import com.synccloud.filesync.dto.NovelArticleSaveRequest;
import com.synccloud.filesync.dto.NovelChapterSaveRequest;
import com.synccloud.filesync.dto.NovelImportItemResultDTO;
import com.synccloud.filesync.dto.NovelImportResultDTO;
import com.synccloud.filesync.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

@Slf4j
@Service
@RequiredArgsConstructor
public class NovelImportService {
    private static final String DEFAULT_SITE_CODE = "import";
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };
    private static final Pattern CHAPTER_TITLE_PATTERN = Pattern.compile(
            "^(序章|楔子|终章|尾声|后记|番外(?:[\\s:：、-].*)?|第[\\p{IsHan}零〇两一二三四五六七八九十百千万0-9]+[章节回卷集部篇](?:[\\s:：、-].*)?|Chapter\\s+\\d+.*|\\d{1,4}[\\.、]\\s*\\S.{0,80})$",
            Pattern.CASE_INSENSITIVE);

    private final NovelArticleService articleService;
    private final ObjectMapper crawlerObjectMapper;

    public NovelImportResultDTO importFiles(List<MultipartFile> files) {
        if (files == null || files.isEmpty()) {
            throw new BusinessException("请选择要导入的小说文件");
        }
        List<NovelImportItemResultDTO> items = new ArrayList<>();
        for (MultipartFile file : files) {
            String fileName = originalFileName(file);
            try {
                if (file == null || file.isEmpty()) {
                    items.add(failed(fileName, null, "文件为空"));
                    continue;
                }
                List<NovelArticleSaveRequest> requests = parseFile(file);
                if (requests.isEmpty()) {
                    items.add(failed(fileName, null, "未解析到可导入的小说"));
                    continue;
                }
                for (NovelArticleSaveRequest request : requests) {
                    items.add(importOne(fileName, request));
                }
            } catch (Exception e) {
                log.warn("导入小说失败: fileName={}, error={}", fileName, e.getMessage());
                items.add(failed(fileName, null, e.getMessage()));
            }
        }
        int successCount = (int) items.stream().filter(NovelImportItemResultDTO::isSuccess).count();
        return NovelImportResultDTO.builder()
                .totalCount(items.size())
                .successCount(successCount)
                .failedCount(items.size() - successCount)
                .items(items)
                .build();
    }

    private NovelImportItemResultDTO importOne(String fileName, NovelArticleSaveRequest request) {
        String title = request.getTitle();
        try {
            NovelArticleDetailDTO saved = articleService.saveFromWorker(request);
            return NovelImportItemResultDTO.builder()
                    .fileName(fileName)
                    .title(saved.getTitle())
                    .articleId(saved.getId())
                    .success(true)
                    .message("导入成功")
                    .build();
        } catch (Exception e) {
            return failed(fileName, title, e.getMessage());
        }
    }

    private List<NovelArticleSaveRequest> parseFile(MultipartFile file) throws IOException {
        String fileName = originalFileName(file);
        String extension = extension(fileName);
        String text = readText(file);
        if ("json".equals(extension)) {
            return parseJson(text, fileName);
        }
        if ("txt".equals(extension) || "md".equals(extension) || "markdown".equals(extension)) {
            return List.of(parseText(text, fileName, !"txt".equals(extension)));
        }
        throw new BusinessException("仅支持 TXT、Markdown、JSON 文件");
    }

    private List<NovelArticleSaveRequest> parseJson(String text, String fileName) throws IOException {
        JsonNode root = crawlerObjectMapper.readTree(text);
        JsonNode payload = root.has("data") ? root.get("data") : root;
        List<JsonNode> articleNodes = new ArrayList<>();
        if (payload.isArray()) {
            payload.forEach(articleNodes::add);
        } else if (payload.has("articles") && payload.get("articles").isArray()) {
            payload.get("articles").forEach(articleNodes::add);
        } else {
            articleNodes.add(payload);
        }

        List<NovelArticleSaveRequest> requests = new ArrayList<>();
        for (JsonNode node : articleNodes) {
            NovelArticleSaveRequest request = crawlerObjectMapper
                    .readerFor(NovelArticleSaveRequest.class)
                    .without(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .readValue(node);
            if (request.getMetadata() == null && node.hasNonNull("metadataJson")) {
                request.setMetadata(parseMetadataJson(node.get("metadataJson").asText()));
            }
            prepareRequest(request, fileName);
            requests.add(request);
        }
        return requests;
    }

    private NovelArticleSaveRequest parseText(String text, String fileName, boolean markdown) {
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
        ParsedText parsed = parseTextParts(normalized, fileName, markdown);
        NovelArticleSaveRequest request = new NovelArticleSaveRequest();
        request.setTitle(parsed.title());
        request.setAuthor(parsed.author());
        request.setCategory(parsed.category());
        request.setIntro(parsed.intro());
        request.setTags(parsed.tags());
        request.setSiteCode(parsed.siteCode());
        request.setSourceUrl(parsed.sourceUrl());
        request.setContentText(parsed.body());
        request.setContentMarkdown(markdown ? parsed.body() : null);
        request.setMetadata(parsed.metadata());
        List<NovelChapterSaveRequest> chapters = splitChapters(parsed.body());
        if (!chapters.isEmpty()) {
            request.setChapters(chapters);
        }
        prepareRequest(request, fileName);
        return request;
    }

    private ParsedText parseTextParts(String text, String fileName, boolean markdown) {
        String[] lines = text.split("\n", -1);
        String fallbackTitle = titleFromFileName(fileName);
        String firstLine = firstNonBlankLine(lines);
        String title = markdownTitle(firstLine);
        if (title == null && looksLikeExportMetadata(lines)) {
            title = cleanTitle(firstLine);
        }
        if (title == null) {
            title = fallbackTitle;
        }

        Map<String, String> metadataLines = readMetadataLines(lines);
        int bodyStart = findBodyStart(lines);
        String intro = null;
        if (bodyStart < 0) {
            IntroParseResult introResult = parseIntro(lines);
            intro = introResult.intro();
            bodyStart = introResult.bodyStart();
        } else {
            intro = parseIntroBeforeBody(lines, bodyStart);
        }
        String body = bodyStart >= 0 && bodyStart < lines.length
                ? joinLines(lines, bodyStart, lines.length).trim()
                : text.trim();

        if (intro == null || intro.isBlank()) {
            intro = metadataLines.get("intro");
        }
        Map<String, Object> metadata = new LinkedHashMap<>();
        putIfPresent(metadata, "originalSiteCode", metadataLines.get("siteCode"));
        putIfPresent(metadata, "originalSourceUrl", metadataLines.get("sourceUrl"));
        metadata.put("importFormat", markdown ? "MARKDOWN" : "TXT");

        return new ParsedText(
                title,
                metadataLines.get("siteCode"),
                metadataLines.get("sourceUrl"),
                metadataLines.get("author"),
                metadataLines.get("category"),
                blankToNull(intro),
                splitTags(metadataLines.get("tags")),
                body,
                metadata);
    }

    private List<NovelChapterSaveRequest> splitChapters(String body) {
        if (body == null || body.isBlank()) {
            return List.of();
        }
        String[] lines = body.split("\n", -1);
        List<ChapterMarker> markers = new ArrayList<>();
        int offset = 0;
        for (String line : lines) {
            String title = cleanChapterTitle(line);
            if (isChapterTitle(title)) {
                markers.add(new ChapterMarker(markers.size() + 1, offset, offset + line.length(), title));
            }
            offset += line.length() + 1;
        }
        if (markers.isEmpty()) {
            return List.of();
        }
        List<NovelChapterSaveRequest> chapters = new ArrayList<>();
        for (int i = 0; i < markers.size(); i++) {
            ChapterMarker marker = markers.get(i);
            int nextStart = i + 1 < markers.size() ? markers.get(i + 1).startOffset() : body.length();
            String content = body.substring(Math.min(marker.endOffset(), body.length()), Math.min(nextStart, body.length())).trim();
            if (content.isBlank()) {
                continue;
            }
            NovelChapterSaveRequest chapter = new NovelChapterSaveRequest();
            chapter.setChapterNo(chapters.size() + 1);
            chapter.setTitle(marker.title());
            chapter.setContentText(content);
            chapter.setContentMarkdown(content);
            chapter.setContentHash(hash(content));
            chapters.add(chapter);
        }
        return chapters;
    }

    private void prepareRequest(NovelArticleSaveRequest request, String fileName) {
        if (request == null) {
            throw new BusinessException("导入内容为空");
        }
        String title = blankToNull(request.getTitle());
        if (title == null) {
            title = titleFromFileName(fileName);
            request.setTitle(title);
        }
        if (blankToNull(request.getSiteCode()) == null) {
            request.setSiteCode(DEFAULT_SITE_CODE);
        }
        String stableSeed = blankToNull(request.getSourceUrl());
        if (stableSeed == null) {
            stableSeed = fileName + "\n" + title;
        }
        if (blankToNull(request.getSourceId()) == null) {
            request.setSourceId("import-" + hash(stableSeed).substring(0, 32));
        } else {
            request.setSourceId(shortSourceId(request.getSourceId().trim()));
        }
        if (blankToNull(request.getSourceUrl()) == null) {
            request.setSourceUrl("import://novels/" + hash(fileName + "\n" + title).substring(0, 32));
        }
        if (blankToNull(request.getStatus()) == null) {
            request.setStatus("IMPORTED");
        }
        String content = preferredContent(request);
        if (blankToNull(request.getContentHash()) == null && content != null) {
            request.setContentHash(hash(content));
        }
        request.setMetadata(importMetadata(request.getMetadata(), fileName));
        fillChapterDefaults(request);
    }

    private void fillChapterDefaults(NovelArticleSaveRequest request) {
        if (request.getChapters() == null || request.getChapters().isEmpty()) {
            return;
        }
        int fallbackNo = 1;
        for (NovelChapterSaveRequest chapter : request.getChapters()) {
            if (chapter == null) {
                continue;
            }
            Integer chapterNo = chapter.getChapterNo() == null ? fallbackNo : chapter.getChapterNo();
            chapter.setChapterNo(chapterNo);
            if (blankToNull(chapter.getSourceId()) == null) {
                chapter.setSourceId(shortSourceId(request.getSourceId() + "-ch-" + chapterNo));
            }
            if (blankToNull(chapter.getSourceUrl()) == null) {
                chapter.setSourceUrl(request.getSourceUrl() + "#chapter-" + chapterNo);
            }
            String content = firstNonBlank(chapter.getContentText(), chapter.getContentMarkdown(), chapter.getContentHtml());
            if (blankToNull(chapter.getContentHash()) == null && content != null) {
                chapter.setContentHash(hash(content));
            }
            fallbackNo++;
        }
    }

    private Map<String, Object> importMetadata(Map<String, Object> source, String fileName) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        if (source != null) {
            metadata.putAll(source);
        }
        metadata.put("imported", true);
        metadata.put("importFileName", fileName);
        metadata.put("importedAt", LocalDateTime.now().toString());
        return metadata;
    }

    private Map<String, Object> parseMetadataJson(String metadataJson) {
        if (metadataJson == null || metadataJson.isBlank()) {
            return Map.of();
        }
        try {
            return crawlerObjectMapper.readValue(metadataJson, MAP_TYPE);
        } catch (Exception e) {
            return Map.of("rawMetadataJson", metadataJson);
        }
    }

    private String preferredContent(NovelArticleSaveRequest request) {
        String content = firstNonBlank(request.getContentText(), request.getContentMarkdown(), request.getContentHtml());
        if (content != null || request.getChapters() == null) {
            return content;
        }
        return request.getChapters().stream()
                .filter(Objects::nonNull)
                .map(chapter -> firstNonBlank(chapter.getContentText(), chapter.getContentMarkdown(), chapter.getContentHtml()))
                .filter(Objects::nonNull)
                .reduce((left, right) -> left + "\n" + right)
                .orElse(null);
    }

    private String readText(MultipartFile file) throws IOException {
        byte[] bytes = file.getBytes();
        String utf8 = new String(bytes, StandardCharsets.UTF_8);
        if (utf8.indexOf('\uFFFD') >= 0) {
            return new String(bytes, Charset.forName("GB18030"));
        }
        return utf8;
    }

    private String originalFileName(MultipartFile file) {
        if (file == null || file.getOriginalFilename() == null || file.getOriginalFilename().isBlank()) {
            return "未命名小说";
        }
        return PathName.getFileName(file.getOriginalFilename());
    }

    private String extension(String fileName) {
        int dot = fileName == null ? -1 : fileName.lastIndexOf('.');
        return dot >= 0 ? fileName.substring(dot + 1).toLowerCase() : "";
    }

    private String titleFromFileName(String fileName) {
        String name = originalNameWithoutPath(fileName);
        int dot = name.lastIndexOf('.');
        if (dot > 0) {
            name = name.substring(0, dot);
        }
        return name.isBlank() ? "未命名小说" : name.trim();
    }

    private String originalNameWithoutPath(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            return "未命名小说";
        }
        return PathName.getFileName(fileName);
    }

    private String cleanTitle(String value) {
        if (value == null) {
            return null;
        }
        String title = value.trim().replaceFirst("^#{1,6}\\s+", "");
        return title.isBlank() ? null : title;
    }

    private String markdownTitle(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (!trimmed.startsWith("# ")) {
            return null;
        }
        return blankToNull(trimmed.substring(2));
    }

    private boolean looksLikeExportMetadata(String[] lines) {
        return readMetadataLines(lines).size() > 0 || findBodyStart(lines) >= 0 || findIntroLine(lines) >= 0;
    }

    private Map<String, String> readMetadataLines(String[] lines) {
        Map<String, String> metadata = new LinkedHashMap<>();
        int limit = Math.min(lines.length, 40);
        for (int i = 0; i < limit; i++) {
            String line = normalizeListLine(lines[i]);
            if (line.startsWith("来源：") || line.startsWith("来源:")) {
                metadata.put("siteCode", valueAfterColon(line));
            } else if (line.startsWith("作者：") || line.startsWith("作者:")) {
                metadata.put("author", valueAfterColon(line));
            } else if (line.startsWith("分类：") || line.startsWith("分类:")) {
                metadata.put("category", valueAfterColon(line));
            } else if (line.startsWith("标签：") || line.startsWith("标签:")) {
                metadata.put("tags", valueAfterColon(line));
            } else if (line.startsWith("原始地址：") || line.startsWith("原始地址:")) {
                metadata.put("sourceUrl", valueAfterColon(line));
            }
        }
        return metadata;
    }

    private String normalizeListLine(String line) {
        String normalized = line == null ? "" : line.trim();
        if (normalized.startsWith("- ")) {
            normalized = normalized.substring(2).trim();
        }
        return normalized;
    }

    private String valueAfterColon(String line) {
        int chinese = line.indexOf('：');
        int ascii = line.indexOf(':');
        int index = chinese >= 0 ? chinese : ascii;
        return index >= 0 ? blankToNull(line.substring(index + 1)) : null;
    }

    private int findBodyStart(String[] lines) {
        for (int i = 0; i < lines.length; i++) {
            String heading = normalizeHeading(lines[i]);
            if ("正文".equals(heading)) {
                return i + 1;
            }
        }
        return -1;
    }

    private int findIntroLine(String[] lines) {
        for (int i = 0; i < lines.length; i++) {
            if ("简介".equals(normalizeHeading(lines[i]))) {
                return i;
            }
        }
        return -1;
    }

    private IntroParseResult parseIntro(String[] lines) {
        int introLine = findIntroLine(lines);
        if (introLine < 0) {
            return new IntroParseResult(null, -1);
        }
        int index = introLine + 1;
        List<String> introLines = new ArrayList<>();
        boolean seenText = false;
        while (index < lines.length) {
            String line = lines[index];
            if (line.isBlank() && seenText) {
                index++;
                break;
            }
            if (!line.isBlank()) {
                seenText = true;
            }
            introLines.add(line);
            index++;
        }
        while (index < lines.length && lines[index].isBlank()) {
            index++;
        }
        return new IntroParseResult(blankToNull(String.join("\n", introLines).trim()), index);
    }

    private String parseIntroBeforeBody(String[] lines, int bodyStart) {
        int introLine = findIntroLine(lines);
        if (introLine < 0 || introLine >= bodyStart) {
            return null;
        }
        return blankToNull(joinLines(lines, introLine + 1, bodyStart - 1).trim());
    }

    private String normalizeHeading(String line) {
        String normalized = normalizeListLine(line).replaceFirst("^#{1,6}\\s+", "").trim();
        if (normalized.endsWith("：") || normalized.endsWith(":")) {
            normalized = normalized.substring(0, normalized.length() - 1).trim();
        }
        return normalized;
    }

    private String cleanChapterTitle(String line) {
        return line == null ? "" : line.trim().replaceFirst("^#{1,6}\\s+", "").trim();
    }

    private boolean isChapterTitle(String title) {
        return title != null
                && title.length() <= 120
                && CHAPTER_TITLE_PATTERN.matcher(title).matches();
    }

    private String firstNonBlankLine(String[] lines) {
        for (String line : lines) {
            String value = blankToNull(line);
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    private String firstNonBlank(String... values) {
        if (values == null) {
            return null;
        }
        for (String value : values) {
            String normalized = blankToNull(value);
            if (normalized != null) {
                return normalized;
            }
        }
        return null;
    }

    private List<String> splitTags(String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        List<String> tags = new ArrayList<>();
        for (String item : value.split("[,，、|]")) {
            String tag = blankToNull(item);
            if (tag != null) {
                tags.add(tag);
            }
        }
        return tags;
    }

    private String joinLines(String[] lines, int startInclusive, int endExclusive) {
        StringBuilder builder = new StringBuilder();
        int start = Math.max(0, startInclusive);
        int end = Math.min(lines.length, endExclusive);
        for (int i = start; i < end; i++) {
            if (!builder.isEmpty()) {
                builder.append('\n');
            }
            builder.append(lines[i]);
        }
        return builder.toString();
    }

    private void putIfPresent(Map<String, Object> map, String key, String value) {
        if (value != null && !value.isBlank()) {
            map.put(key, value);
        }
    }

    private String shortSourceId(String value) {
        if (value.length() <= 128) {
            return value;
        }
        return value.substring(0, 88) + "-" + hash(value).substring(0, 32);
    }

    private NovelImportItemResultDTO failed(String fileName, String title, String message) {
        return NovelImportItemResultDTO.builder()
                .fileName(fileName)
                .title(title)
                .success(false)
                .message(message)
                .build();
    }

    private String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private String hash(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new BusinessException("内容哈希计算失败: " + e.getMessage());
        }
    }

    private record ParsedText(String title,
                              String siteCode,
                              String sourceUrl,
                              String author,
                              String category,
                              String intro,
                              List<String> tags,
                              String body,
                              Map<String, Object> metadata) {
    }

    private record IntroParseResult(String intro, int bodyStart) {
    }

    private record ChapterMarker(int index, int startOffset, int endOffset, String title) {
    }

    private static final class PathName {
        private PathName() {
        }

        static String getFileName(String value) {
            String normalized = value.replace('\\', '/');
            int slash = normalized.lastIndexOf('/');
            return slash >= 0 ? normalized.substring(slash + 1) : normalized;
        }
    }
}
