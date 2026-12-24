package com.synccloud.filesync.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.entity.NovelArticle;
import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.entity.NovelMergeLog;
import com.synccloud.filesync.entity.NovelReadingProgress;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.NovelArticleRepository;
import com.synccloud.filesync.repository.NovelChapterRepository;
import com.synccloud.filesync.repository.NovelContentSegmentRepository;
import com.synccloud.filesync.repository.NovelMergeLogRepository;
import com.synccloud.filesync.repository.NovelReadingProgressRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 结构层重组（§B3.4.1）：只读写库内数据、不访问原站。
 *
 * <p>把被误当正文的梗概/目录/人物帖切片按来源帖聚合回整帖，写入简介，删除假章节并重排章号。
 * 与 {@code /reparse}（格式层）和 {@code /recrawl}（整本重抓）语义分开。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NovelReassembleService {
    private static final Pattern THREAD_CHAPTER_SOURCE = Pattern.compile("^(.*)_c[0-9]+$");
    private static final int SYNOPSIS_MIN_CHAPTERS = 20;
    private static final long SYNOPSIS_AVG_WORDS = 800;

    private final NovelArticleRepository articleRepository;
    private final NovelChapterRepository chapterRepository;
    private final NovelContentSegmentRepository segmentRepository;
    private final NovelReadingProgressRepository progressRepository;
    private final NovelMergeLogRepository mergeLogRepository;
    private final NovelContentReadService contentReadService;
    private final NovelDedupeService dedupeService;
    private final ObjectMapper objectMapper;

    /** 预览：不写库，返回将要处理的来源帖、写回的简介长度与被删章节。 */
    @Transactional(readOnly = true)
    public Map<String, Object> preview(Long articleId) {
        return reassemble(articleId, true, null);
    }

    /** 执行：写简介、删假章、重排章号，单组事务。 */
    @Transactional
    public Map<String, Object> reassemble(Long articleId, String previewId) {
        return reassemble(articleId, false, previewId);
    }

    private Map<String, Object> reassemble(Long articleId, boolean dryRun, String previewId) {
        NovelArticle article = articleRepository.findById(articleId)
                .orElseThrow(() -> new BusinessException("小说不存在: " + articleId));
        List<NovelChapter> chapters = chapterRepository.findByArticleIdOrderByChapterNoAsc(articleId);
        if (NovelArticle.CONTENT_COMIC.equals(article.getContentType())) throw new BusinessException("漫画不支持重组");
        List<String> warnings = new ArrayList<>();
        Map<String, List<NovelChapter>> grouped = groupBySourceThread(chapters);
        List<Map<String, Object>> groups = new ArrayList<>();
        List<NovelChapter> synopsisChapters = new ArrayList<>();
        StringBuilder synopsisText = new StringBuilder();
        List<String> threadIds = new ArrayList<>();

        for (Map.Entry<String, List<NovelChapter>> entry : grouped.entrySet()) {
            List<NovelChapter> group = entry.getValue();
            if (group.size() < SYNOPSIS_MIN_CHAPTERS) {
                continue;
            }
            long words = group.stream().mapToLong(chapter -> chapter.getWordCount() == null ? 0 : chapter.getWordCount()).sum();
            long avg = words / group.size();
            if (avg >= SYNOPSIS_AVG_WORDS) {
                continue;
            }
            groups.add(Map.of(
                    "sourceThread", entry.getKey(),
                    "chapters", group.size(),
                    "words", words,
                    "avgWords", avg));
            threadIds.add(entry.getKey());
            synopsisChapters.addAll(group);
            group.sort(Comparator.comparing(chapter -> chapter.getId() == null ? Long.MAX_VALUE : chapter.getId()));
            for (NovelChapter chapter : group) {
                NovelChapter filled = contentReadService.fillChapterContent(chapter);
                String text = firstNonBlank(filled.getContentText(), filled.getContentMarkdown());
                if (text == null || text.isBlank()) {
                    text = stripHtml(contentReadService.readChapterHtml(chapter));
                }
                if (text == null || text.isBlank() || "PENDING".equals(chapter.getContentState())
                        || chapter.getAudioUrl() != null || chapter.getImageObjectKeys() != null) {
                    warnings.add("章节 #" + chapter.getId() + " 正文缺失或含独立媒体，请先核对");
                    continue;
                }
                synopsisText.append(chapter.getTitle() == null ? "" : chapter.getTitle().trim()).append('\n')
                        .append(text.trim()).append("\n\n");
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("articleId", articleId);
        result.put("title", article.getTitle());
        result.put("dryRun", dryRun);
        result.put("synopsisGroups", groups);
        result.put("chaptersToDrop", synopsisChapters.size());
        result.put("synopsisLength", synopsisText.length());
        if (groups.isEmpty()) {
            if (!dryRun) throw new BusinessException("已无可重组的章节，请重新预览");
            result.put("changed", false);
            result.put("message", "未识别到梗概/目录/人物帖切片，无需重组");
            return result;
        }
        var dropIds = new java.util.HashSet<>(synopsisChapters.stream().map(NovelChapter::getId).toList());
        var keep = chapters.stream().filter(c -> !dropIds.contains(c.getId())).toList();
        if (keep.isEmpty()) warnings.add("全部章节命中，禁止移除整本正文");
        else if (keep.stream().allMatch(c -> "PENDING".equals(c.getContentState()))) {
            warnings.add("保留章节全部缺少正文，请先补齐正文");
        }
        if (synopsisText.toString().isBlank()) warnings.add("没有可写入简介的文本");
        var affected = progressRepository.findByArticleId(articleId).stream()
                .filter(p -> dropIds.contains(p.getChapterId())).toList();
        var snapshot = chapters.stream().map(c -> java.util.Arrays.asList(c.getId(), c.getChapterNo(),
                c.getSourceId(), c.getTitle(), c.getContentHash(), c.getWordCount())).toList();
        String version = java.util.UUID.nameUUIDFromBytes(writeJson(java.util.Arrays.asList(
                articleId, article.getIntro(), article.getMetadataJson(), snapshot, synopsisText.toString(),
                affected.stream().map(NovelReadingProgress::getId).sorted().toList()))
                .getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
        result.put("progressAffected", affected.size());
        result.put("remainingChapters", keep.size());
        result.put("blocked", !warnings.isEmpty());
        result.put("warnings", warnings);
        result.put("previewId", version);
        if (dryRun) {
            result.put("changed", warnings.isEmpty());
            result.put("preview", head(synopsisText.toString(), 500));
            result.put("droppedChapters", synopsisChapters.stream()
                    .map(chapter -> Map.of("id", chapter.getId(), "title", java.util.Objects.toString(chapter.getTitle(), ""),
                            "words", chapter.getWordCount() == null ? 0 : chapter.getWordCount()))
                    .toList());
            return result;
        }

        if (!warnings.isEmpty()) throw new BusinessException(warnings.get(0));
        if (!version.equals(previewId)) throw new BusinessException("内容或进度已变化，请重新预览");
        // 1) 简介：已有简介时追加到 metadata.synopsis，不覆盖。
        Map<String, Object> metadata = readMetadata(article);
        String assembled = synopsisText.toString().trim();
        if (article.getIntro() == null || article.getIntro().isBlank()) {
            article.setIntro(assembled);
        } else {
            Object existing = metadata.get("synopsis");
            String merged = existing == null || String.valueOf(existing).isBlank()
                    ? assembled
                    : String.valueOf(existing) + "\n\n" + assembled;
            metadata.put("synopsis", merged);
        }
        metadata.put("chapterThreadRole", "synopsis");
        metadata.put("synopsisThreadIds", threadIds);
        article.setMetadataJson(writeJson(metadata));
        articleRepository.save(article);

        // 2) 将受影响的进度移至最近的保留章。
        Map<Long, Integer> dropChapterNos = new LinkedHashMap<>();
        synopsisChapters.forEach(chapter -> dropChapterNos.put(chapter.getId(), chapter.getChapterNo()));
        for (NovelReadingProgress progress : affected) {
            Integer targetNo = dropChapterNos.get(progress.getChapterId());
            NovelChapter replacement = keep.stream()
                    .min(Comparator.comparingInt(chapter -> Math.abs(
                            (chapter.getChapterNo() == null ? 0 : chapter.getChapterNo())
                                    - (targetNo == null ? 0 : targetNo))))
                    .orElseThrow();
            NovelDedupeService.redirectProgress(progress, replacement);
            progressRepository.save(progress);
        }
        progressRepository.flush();

        // 3) 删除假章节（先删分段，避免 article_id 与章节不一致）。
        for (Long chapterId : dropIds) {
            segmentRepository.deleteByChapterId(chapterId);
        }
        segmentRepository.flush();
        chapterRepository.deleteAll(synopsisChapters);
        chapterRepository.flush();

        // 4) 重排章号/顺序并重算字数。
        int number = 0;
        for (NovelChapter chapter : keep) {
            if (chapter.getSourceChapterNo() == null) chapter.setSourceChapterNo(chapter.getChapterNo());
            chapter.setChapterNo(++number);
        }
        chapterRepository.saveAllAndFlush(keep);
        progressRepository.syncChapterNoByArticleId(articleId);
        dedupeService.refreshChapterOrdering(articleId);

        mergeLogRepository.save(NovelMergeLog.builder()
                .bookKey(article.getBookKey())
                .canonicalId(articleId)
                .mergedId(articleId)
                .action("DROP_SYNOPSIS")
                .chaptersDropped(dropIds.size())
                .detail(writeJson(Map.of("threadIds", threadIds, "synopsisLength", assembled.length())))
                .createdAt(LocalDateTime.now())
                .build());

        result.put("changed", true);
        result.put("chaptersDropped", dropIds.size());
        result.put("remainingChapters", keep.size());
        log.info("梗概帖重组完成 articleId={} threads={} dropped={}", articleId, threadIds, dropIds.size());
        return result;
    }

    /** 按 {@code <threadId>_c<N>} 前缀把章节切片按来源帖聚合。 */
    private Map<String, List<NovelChapter>> groupBySourceThread(List<NovelChapter> chapters) {
        Map<String, List<NovelChapter>> grouped = new TreeMap<>();
        for (NovelChapter chapter : chapters) {
            String sourceId = chapter.getSourceId();
            if (sourceId == null) {
                continue;
            }
            Matcher matcher = THREAD_CHAPTER_SOURCE.matcher(sourceId);
            if (!matcher.matches()) {
                continue;
            }
            grouped.computeIfAbsent(matcher.group(1), key -> new ArrayList<>()).add(chapter);
        }
        return grouped;
    }

    private Map<String, Object> readMetadata(NovelArticle article) {
        if (article.getMetadataJson() == null || article.getMetadataJson().isBlank()) {
            return new LinkedHashMap<>();
        }
        try {
            return new LinkedHashMap<>(objectMapper.readValue(article.getMetadataJson(),
                    new TypeReference<Map<String, Object>>() {
                    }));
        } catch (Exception e) {
            throw new BusinessException("作品元数据无法解析，已停止重组");
        }
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new BusinessException("重组信息序列化失败");
        }
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }

    private String stripHtml(String html) {
        if (html == null) {
            return null;
        }
        return html.replaceAll("(?is)<(script|style)[^>]*>.*?</\\1>", " ")
                .replaceAll("<[^>]+>", " ")
                .replaceAll("[ \\t]+", " ")
                .trim();
    }

    private String head(String text, int limit) {
        return text.length() <= limit ? text : text.substring(0, limit) + "...";
    }
}
