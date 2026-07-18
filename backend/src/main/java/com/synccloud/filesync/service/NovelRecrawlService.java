package com.synccloud.filesync.service;

import com.synccloud.filesync.dto.CrawlerTaskCreateRequest;
import com.synccloud.filesync.dto.NovelRecrawlRequest;
import com.synccloud.filesync.entity.CrawlerTask;
import com.synccloud.filesync.entity.NovelArticle;
import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.NovelArticleRepository;
import com.synccloud.filesync.repository.NovelChapterRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class NovelRecrawlService {
    private final NovelArticleRepository articleRepository;
    private final NovelChapterRepository chapterRepository;
    private final CrawlerTaskService taskService;

    public CrawlerTask recrawlArticle(Long articleId, NovelRecrawlRequest request) {
        NovelArticle article = articleRepository.findById(articleId)
                .orElseThrow(() -> new BusinessException("小说不存在: " + articleId));
        Map<String, Object> metadata = baseArticleMetadata(article);
        metadata.put("recrawlArticleId", articleId);
        return createDetailTask(article, article.getSourceUrl(), request, metadata);
    }

    public CrawlerTask recrawlChapter(Long articleId, Long chapterId, NovelRecrawlRequest request) {
        NovelArticle article = articleRepository.findById(articleId)
                .orElseThrow(() -> new BusinessException("小说不存在: " + articleId));
        NovelChapter chapter = chapterRepository.findById(chapterId)
                .orElseThrow(() -> new BusinessException("章节不存在: " + chapterId));
        if (!Objects.equals(chapter.getArticleId(), articleId)) {
            throw new BusinessException("章节不属于该小说");
        }
        String startUrl = chapter.getSourceUrl() == null || chapter.getSourceUrl().isBlank()
                ? article.getSourceUrl()
                : chapter.getSourceUrl();
        Map<String, Object> metadata = baseArticleMetadata(article);
        metadata.put("recrawlArticleId", articleId);
        metadata.put("recrawlChapterId", chapterId);
        putIfPresent(metadata, "recrawlChapterSourceId", chapter.getSourceId());
        putIfPresent(metadata, "recrawlChapterTitle", chapter.getTitle());
        if (chapter.getChapterNo() != null) {
            metadata.put("recrawlChapterNo", chapter.getChapterNo());
        }
        putIfPresent(metadata, "recrawlChapterSourceUrl", chapter.getSourceUrl());
        return createDetailTask(article, startUrl, request, metadata);
    }

    private CrawlerTask createDetailTask(NovelArticle article,
                                         String startUrl,
                                         NovelRecrawlRequest request,
                                         Map<String, Object> recrawlMetadata) {
        if (startUrl == null || startUrl.isBlank()) {
            throw new BusinessException("源站地址为空，无法重爬");
        }
        CrawlerTaskCreateRequest taskRequest = new CrawlerTaskCreateRequest();
        taskRequest.setSiteCode(article.getSiteCode());
        taskRequest.setTaskType(CrawlerTask.TaskType.CRAWL_DETAIL);
        taskRequest.setStartUrl(startUrl);
        taskRequest.setMaxPages(1);
        taskRequest.setFilters(Map.of());
        Map<String, Object> options = new LinkedHashMap<>();
        options.put("browserProfileId", browserProfileId(article.getSiteCode(), request));
        options.put("retryMax", 5);
        options.put("saveImages", true);
        options.put("forceRefreshExisting", true);
        putRecoveryOptions(options, request);
        options.putAll(recrawlMetadata);
        taskRequest.setOptions(options);
        return taskService.createTask(taskRequest);
    }

    private Map<String, Object> baseArticleMetadata(NovelArticle article) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        putIfPresent(metadata, "recrawlArticleSourceId", article.getSourceId());
        putIfPresent(metadata, "recrawlArticleSourceUrl", article.getSourceUrl());
        putIfPresent(metadata, "recrawlArticleTitle", article.getTitle());
        putIfPresent(metadata, "recrawlArticleAuthor", article.getAuthor());
        putIfPresent(metadata, "recrawlArticleCategory", article.getCategory());
        putIfPresent(metadata, "recrawlArticleIntro", article.getIntro());
        putIfPresent(metadata, "recrawlArticleCoverUrl", article.getCoverUrl());
        putIfPresent(metadata, "recrawlArticleStatus", article.getStatus());
        putIfPresent(metadata, "recrawlArticleForumId", article.getForumId());
        putIfPresent(metadata, "recrawlArticleForumName", article.getForumName());
        return metadata;
    }

    private void putIfPresent(Map<String, Object> target, String key, String value) {
        if (value != null && !value.isBlank()) {
            target.put(key, value);
        }
    }

    private String browserProfileId(String siteCode, NovelRecrawlRequest request) {
        if (request != null && request.getBrowserProfileId() != null && !request.getBrowserProfileId().isBlank()) {
            return request.getBrowserProfileId().trim();
        }
        return (siteCode == null || siteCode.isBlank() ? "crawler" : siteCode.trim().toLowerCase()) + "-main";
    }

    private void putRecoveryOptions(Map<String, Object> options, NovelRecrawlRequest request) {
        if (request == null) {
            return;
        }
        if (request.getCdpRecoveryEnabled() != null) {
            options.put("cdpRecoveryEnabled", request.getCdpRecoveryEnabled());
        }
        if (request.getCdpRecoveryMaxAttempts() != null) {
            options.put("cdpRecoveryMaxAttempts", request.getCdpRecoveryMaxAttempts());
        }
        if (request.getCdpRecoveryRestartWaitSeconds() != null) {
            options.put("cdpRecoveryRestartWaitSeconds", request.getCdpRecoveryRestartWaitSeconds());
        }
        if (request.getCdpRecoveryBackoffSeconds() != null) {
            options.put("cdpRecoveryBackoffSeconds", request.getCdpRecoveryBackoffSeconds());
        }
    }
}
