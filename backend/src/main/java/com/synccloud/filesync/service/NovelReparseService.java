package com.synccloud.filesync.service;

import com.synccloud.filesync.dto.NovelContentRuleResultDTO;
import com.synccloud.filesync.dto.NovelBatchReparseRequest;
import com.synccloud.filesync.dto.NovelReparseRequest;
import com.synccloud.filesync.dto.NovelReparseResultDTO;
import com.synccloud.filesync.entity.NovelArticle;
import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.entity.NovelCrawlHistory;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.NovelArticleRepository;
import com.synccloud.filesync.repository.NovelChapterRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

@Service
@RequiredArgsConstructor
public class NovelReparseService {
    private final NovelArticleRepository articleRepository;
    private final NovelChapterRepository chapterRepository;
    private final NovelContentReadService contentReadService;
    private final NovelContentWriteService contentWriteService;
    private final NovelHtmlReparseProcessor processor;
    private final NovelContentRuleService contentRuleService;
    private final NovelCrawlHistoryService crawlHistoryService;
    private final NovelArticleService articleService;

    @Transactional
    public NovelReparseResultDTO reparseArticle(Long articleId, NovelReparseRequest request) {
        NovelArticle article = articleRepository.findById(articleId)
                .orElseThrow(() -> new BusinessException("小说不存在: " + articleId));
        NovelReparseRequest resolved = resolve(request);
        List<NovelChapter> chapters = chapterRepository.findByArticleIdOrderByChapterNoAsc(articleId);
        if (!chapters.isEmpty()) {
            List<NovelReparseResultDTO> results = chapters.stream()
                    .map(chapter -> reparseChapterInternal(article, chapter, resolved))
                    .toList();
            boolean changed = results.stream().anyMatch(NovelReparseResultDTO::isChanged);
            recordHistory(article, null, "REPARSE_ARTICLE", changed ? "SUCCESS" : "SKIPPED", null,
                    chapters.size(), article.getWordCount(), article.getContentHash());
            return NovelReparseResultDTO.builder()
                    .articleId(articleId)
                    .changed(changed)
                    .warnings(results.stream().flatMap(result -> result.getWarnings().stream()).toList())
                    .chapters(results)
                    .build();
        }
        return reparseArticleBody(article, resolved);
    }

    @Transactional
    public NovelReparseResultDTO previewArticle(Long articleId, NovelReparseRequest request) {
        NovelReparseRequest resolved = copy(request);
        resolved.setDryRun(true);
        resolved.setPublishReaderEvent(false);
        return reparseArticle(articleId, resolved);
    }

    @Transactional
    public NovelReparseResultDTO previewChapter(Long articleId, Long chapterId, NovelReparseRequest request) {
        NovelReparseRequest resolved = copy(request);
        resolved.setDryRun(true);
        resolved.setPublishReaderEvent(false);
        return reparseChapter(articleId, chapterId, resolved);
    }

    @Transactional
    public List<NovelReparseResultDTO> batchReparse(NovelBatchReparseRequest request) {
        if (request == null || request.getArticleIds() == null || request.getArticleIds().isEmpty()) {
            throw new BusinessException("小说ID不能为空");
        }
        return request.getArticleIds().stream()
                .distinct()
                .map(articleId -> {
                    try {
                        return reparseArticle(articleId, request);
                    } catch (Exception e) {
                        return NovelReparseResultDTO.builder()
                                .articleId(articleId)
                                .changed(false)
                                .warnings(List.of(e.getMessage()))
                                .build();
                    }
                })
                .toList();
    }

    @Transactional
    public NovelReparseResultDTO reparseChapter(Long articleId, Long chapterId, NovelReparseRequest request) {
        NovelArticle article = articleRepository.findById(articleId)
                .orElseThrow(() -> new BusinessException("小说不存在: " + articleId));
        NovelChapter chapter = chapterRepository.findById(chapterId)
                .orElseThrow(() -> new BusinessException("章节不存在: " + chapterId));
        if (!articleId.equals(chapter.getArticleId())) {
            throw new BusinessException("章节不属于该小说");
        }
        return reparseChapterInternal(article, chapter, resolve(request));
    }

    private NovelReparseResultDTO reparseChapterInternal(NovelArticle article, NovelChapter chapter, NovelReparseRequest request) {
        contentReadService.fillChapterContent(chapter);
        List<String> warnings = new ArrayList<>();
        NovelHtmlReparseProcessor.ParsedContent parsed = processor.parse(
                chapter.getContentHtml(),
                chapter.getContentText(),
                Boolean.TRUE.equals(request.getFallbackToText()),
                Boolean.TRUE.equals(request.getRefreshMarkdown()));
        warnings.addAll(parsed.getWarnings());
        String text = parsed.getContentText();
        if (Boolean.TRUE.equals(request.getApplyReplaceRules())) {
            NovelContentRuleResultDTO ruleResult = contentRuleService.applyContentRules(article.getSiteCode(), text);
            text = ruleResult.getContent();
            warnings.addAll(ruleResult.getWarnings());
        }
        String markdown = Boolean.TRUE.equals(request.getRefreshMarkdown()) ? parsed.getContentMarkdown() : chapter.getContentMarkdown();
        if (Boolean.TRUE.equals(request.getRefreshMarkdown())) {
            markdown = text;
        }
        String html = Boolean.TRUE.equals(request.getRefreshHtml()) ? chapter.getContentHtml() : chapter.getContentHtml();
        String oldHash = chapter.getContentHash();
        String newHash = hash(text);
        boolean changed = !equalsNullable(oldHash, newHash);
        Long oldWordCount = chapter.getWordCount();
        if (!Boolean.TRUE.equals(request.getDryRun())) {
            saveChapterContent(chapter, text, html, markdown, newHash);
            recordHistory(article, chapter, "REPARSE_CHAPTER", changed ? "SUCCESS" : "SKIPPED", null,
                    null, chapter.getWordCount(), newHash);
            if (changed && Boolean.TRUE.equals(request.getPublishReaderEvent())) {
                articleService.publishReparseReaderEvent(article.getId(), article.getSiteCode(), article.getSourceId(), chapter.getId());
            }
        }
        return NovelReparseResultDTO.builder()
                .articleId(article.getId())
                .chapterId(chapter.getId())
                .changed(changed)
                .oldWordCount(oldWordCount)
                .newWordCount(contentWriteService.wordCount(text))
                .oldContentHash(oldHash)
                .newContentHash(newHash)
                .warnings(warnings)
                .build();
    }

    private NovelReparseResultDTO reparseArticleBody(NovelArticle article, NovelReparseRequest request) {
        String html = contentReadService.readArticleHtml(article);
        String fallbackText = contentReadService.readArticleText(article);
        List<String> warnings = new ArrayList<>();
        NovelHtmlReparseProcessor.ParsedContent parsed = processor.parse(html, fallbackText,
                Boolean.TRUE.equals(request.getFallbackToText()), Boolean.TRUE.equals(request.getRefreshMarkdown()));
        warnings.addAll(parsed.getWarnings());
        String text = parsed.getContentText();
        if (Boolean.TRUE.equals(request.getApplyReplaceRules())) {
            NovelContentRuleResultDTO ruleResult = contentRuleService.applyContentRules(article.getSiteCode(), text);
            text = ruleResult.getContent();
            warnings.addAll(ruleResult.getWarnings());
        }
        String markdown = Boolean.TRUE.equals(request.getRefreshMarkdown()) ? text : article.getContentMarkdown();
        String oldHash = article.getContentHash();
        String newHash = hash(text);
        boolean changed = !equalsNullable(oldHash, newHash);
        Long oldWordCount = article.getWordCount();
        if (!Boolean.TRUE.equals(request.getDryRun())) {
            saveArticleContent(article, text, html, markdown, newHash);
            recordHistory(article, null, "REPARSE_ARTICLE", changed ? "SUCCESS" : "SKIPPED", null,
                    null, article.getWordCount(), newHash);
            if (changed && Boolean.TRUE.equals(request.getPublishReaderEvent())) {
                articleService.publishReparseReaderEvent(article.getId(), article.getSiteCode(), article.getSourceId(), null);
            }
        }
        return NovelReparseResultDTO.builder()
                .articleId(article.getId())
                .changed(changed)
                .oldWordCount(oldWordCount)
                .newWordCount(contentWriteService.wordCount(text))
                .oldContentHash(oldHash)
                .newContentHash(newHash)
                .warnings(warnings)
                .build();
    }

    private void saveChapterContent(NovelChapter chapter, String text, String html, String markdown, String hash) {
        chapter.setContentHash(hash);
        chapter.setWordCount(contentWriteService.wordCount(text));
        chapter.setContentBytes(contentWriteService.contentBytes(text, html, markdown));
        if (contentWriteService.shouldSplitChapter(text, html, markdown)) {
            chapter.setContentText(contentWriteService.preview(text));
            chapter.setContentHtml(null);
            chapter.setContentMarkdown(contentWriteService.preview(markdown));
            chapterRepository.save(chapter);
            contentWriteService.replaceChapterSegments(chapter.getArticleId(), chapter.getId(), chapter.getTitle(), text, html, markdown);
        } else {
            chapter.setContentText(text);
            chapter.setContentHtml(html);
            chapter.setContentMarkdown(markdown);
            chapterRepository.save(chapter);
            contentWriteService.clearChapterSegments(chapter.getId());
        }
    }

    private void saveArticleContent(NovelArticle article, String text, String html, String markdown, String hash) {
        article.setContentHash(hash);
        article.setWordCount(contentWriteService.wordCount(text));
        article.setContentText(contentWriteService.preview(text));
        article.setContentHtml(null);
        article.setContentMarkdown(contentWriteService.preview(markdown));
        articleRepository.save(article);
        contentWriteService.replaceArticleSegments(article.getId(), article.getTitle(), text, html, markdown);
    }

    private void recordHistory(NovelArticle article, NovelChapter chapter, String operationType, String status,
                               String error, Integer chapterCount, Long wordCount, String contentHash) {
        crawlHistoryService.record(NovelCrawlHistory.builder()
                .source("NOVEL_CRAWL")
                .operationType(operationType)
                .status(status)
                .articleId(article.getId())
                .chapterId(chapter == null ? null : chapter.getId())
                .siteCode(article.getSiteCode())
                .sourceUrl(chapter == null ? article.getSourceUrl() : chapter.getSourceUrl())
                .title(article.getTitle())
                .chapterTitle(chapter == null ? null : chapter.getTitle())
                .chapterNo(chapter == null ? null : chapter.getChapterNo())
                .chapterCount(chapterCount)
                .wordCount(wordCount)
                .contentHash(contentHash)
                .errorMessage(error)
                .build());
    }

    private NovelReparseRequest resolve(NovelReparseRequest request) {
        NovelReparseRequest resolved = request == null ? new NovelReparseRequest() : request;
        if (!"HTML".equalsIgnoreCase(resolved.getSource())) {
            throw new BusinessException("当前仅支持HTML来源重解析");
        }
        return resolved;
    }

    private NovelReparseRequest copy(NovelReparseRequest request) {
        NovelReparseRequest source = request == null ? new NovelReparseRequest() : request;
        NovelReparseRequest target = new NovelReparseRequest();
        target.setSource(source.getSource());
        target.setApplyReplaceRules(source.getApplyReplaceRules());
        target.setRefreshMarkdown(source.getRefreshMarkdown());
        target.setRefreshHtml(source.getRefreshHtml());
        target.setFallbackToText(source.getFallbackToText());
        target.setPublishReaderEvent(source.getPublishReaderEvent());
        target.setDryRun(source.getDryRun());
        return target;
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

    private boolean equalsNullable(String left, String right) {
        return left == null ? right == null : left.equals(right);
    }
}
