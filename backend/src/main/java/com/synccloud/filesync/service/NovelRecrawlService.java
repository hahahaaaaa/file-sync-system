package com.synccloud.filesync.service;

import com.synccloud.filesync.dto.CrawlerTaskCreateRequest;
import com.synccloud.filesync.dto.NovelRecrawlRequest;
import com.synccloud.filesync.entity.CrawlerTask;
import com.synccloud.filesync.entity.NovelArticle;
import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.entity.CrawlerSite;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.CrawlerSiteRepository;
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
    private final CrawlerSiteRepository siteRepository;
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
        // UAA 一律走 App API（/internal/uaa/chapter）：不注入 browserProfileId / cdpRecovery，
        // 否则 worker 会走 CloakBrowser Profile 渲染（需求 2 / D9）。
        boolean uaa = isUaaSite(article.getSiteCode());
        // 非 UAA 的 LAZY 书仍不走采集任务：整本重抓会覆盖按需入库的正文。
        // UAA 的 LAZY 书允许重爬（D9 链路②），由 forceRefreshExisting 控制覆盖粒度。
        if (!uaa && UaaReadService.FETCH_MODE_LAZY.equalsIgnoreCase(article.getFetchMode())) {
            throw new BusinessException("该小说是「在线阅读按需入库」书目，不支持采集任务；如需整本抓取请先切换抓取模式");
        }
        if (startUrl.toLowerCase().contains("/novel/series/0")) {
            throw new BusinessException("该记录的源地址是无效的 Pixiv 系列地址 series/0（旧版解析把 seriesId=0 误合并成系列），请删除该记录后重新采集");
        }
        CrawlerTaskCreateRequest taskRequest = new CrawlerTaskCreateRequest();
        taskRequest.setSiteCode(article.getSiteCode());
        taskRequest.setTaskType(CrawlerTask.TaskType.CRAWL_DETAIL);
        taskRequest.setStartUrl(startUrl);
        taskRequest.setMaxPages(1);
        taskRequest.setFilters(Map.of());
        taskRequest.setContentType(article.getContentType() == null ? "novel" : article.getContentType());
        taskRequest.setTaskSource(uaa ? "UAA_API" : "MANUAL");

        Map<String, Object> options = new LinkedHashMap<>();
        options.put("retryMax", 5);
        options.put("saveImages", true);
        options.put("forceRefreshExisting", true);
        if (uaa) {
            // 只保留 App API 通道标记 + 重爬元数据 + 代理字段，不带任何浏览器 Profile 参数
            options.put("uaaApiOnly", true);
        } else {
            options.put("browserProfileId", browserProfileId(article.getSiteCode(), request));
            putRecoveryOptions(options, request);
        }
        options.putAll(recrawlMetadata);
        taskRequest.setOptions(options);
        return taskService.createTask(taskRequest);
    }

    /** 站点适配器是否为 uaa（UAA 恒走 App API，不依赖用户传入的浏览器参数）。 */
    private boolean isUaaSite(String siteCode) {
        if (siteCode == null || siteCode.isBlank()) {
            return false;
        }
        CrawlerSite site = siteRepository.findByCodeAndDeletedAtIsNull(siteCode).orElse(null);
        return site != null && "uaa".equalsIgnoreCase(String.valueOf(site.getAdapter()));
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
        if (siteCode != null && !siteCode.isBlank()) {
            CrawlerSite site = siteRepository.findByCodeAndDeletedAtIsNull(siteCode).orElse(null);
            if (site != null && site.getProfileId() != null && !site.getProfileId().isBlank()) {
                return site.getProfileId().trim();
            }
        }
        // 没有显式 profile、站点也没配：返回 null（会话统一由 CloakBrowser 在线 profile 管理）
        return null;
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
