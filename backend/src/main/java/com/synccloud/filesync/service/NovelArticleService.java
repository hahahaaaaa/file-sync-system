package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.domain.Page;
import com.synccloud.filesync.dto.CrawlerArticleSummaryDTO;
import com.synccloud.filesync.dto.NovelArticleChapterSaveRequest;
import com.synccloud.filesync.dto.NovelArticleSummaryRowDTO;
import com.synccloud.filesync.dto.NovelArticleDetailDTO;
import com.synccloud.filesync.dto.NovelArticleSaveRequest;
import com.synccloud.filesync.dto.NovelArticleSummaryDTO;
import com.synccloud.filesync.dto.NovelChapterContentDTO;
import com.synccloud.filesync.dto.NovelChapterSummaryDTO;
import com.synccloud.filesync.dto.NovelContentRuleResultDTO;
import com.synccloud.filesync.dto.NovelChapterSaveRequest;
import com.synccloud.filesync.entity.NovelArticle;
import com.synccloud.filesync.entity.NovelArticleFavorite;
import com.synccloud.filesync.entity.NovelArticleTag;
import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.entity.NovelTag;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.NovelArticleRepository;
import com.synccloud.filesync.repository.NovelArticleFavoriteRepository;
import com.synccloud.filesync.repository.NovelArticleTagRepository;
import com.synccloud.filesync.repository.NovelChapterRepository;
import com.synccloud.filesync.repository.NovelReadingProgressRepository;
import com.synccloud.filesync.repository.NovelTagRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.synccloud.filesync.entity.NovelCrawlHistory;
import com.synccloud.filesync.entity.ReaderSyncHistory;

import java.text.Normalizer;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class NovelArticleService {
    private static final List<String> VERIFICATION_TITLE_MARKERS = List.of(
            "just a moment",
            "attention required",
            "checking your browser",
            "security check",
            "安全验证",
            "人机验证",
            "访问验证",
            "验证码"
    );
    private static final List<String> VERIFICATION_CONTENT_MARKERS = List.of(
            "checking your browser",
            "verify you are human",
            "please verify you are human",
            "complete the security check",
            "cloudflare ray id",
            "enable javascript and cookies",
            "challenges.cloudflare.com",
            "turnstile",
            "请完成安全验证",
            "请先完成验证",
            "人机验证",
            "请输入验证码",
            "拖动滑块",
            "点击按钮开始验证"
    );
    private static final List<String> STRONG_VERIFICATION_CONTENT_MARKERS = List.of(
            "cloudflare ray id",
            "challenges.cloudflare.com",
            "/cdn-cgi/challenge-platform/",
            "challenge-platform",
            "cf-turnstile",
            "cf-chl",
            "cf_chl",
            "captcha-delivery.com",
            "ddos-guard",
            "__ddg"
    );
    private static final int SHORT_VERIFICATION_TEXT_LIMIT = 1200;
    private static final int STRONG_VERIFICATION_TEXT_LIMIT = 3000;
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private final NovelArticleRepository articleRepository;
    private final NovelArticleFavoriteRepository favoriteRepository;
    private final NovelTagRepository tagRepository;
    private final NovelArticleTagRepository articleTagRepository;
    private final NovelChapterRepository chapterRepository;
    private final NovelReadingProgressRepository readingProgressRepository;
    private final ObjectMapper crawlerObjectMapper;
    private final NovelContentWriteService contentWriteService;
    private final NovelContentReadService contentReadService;
    private final NovelContentRuleService contentRuleService;
    private final NovelCrawlHistoryService crawlHistoryService;
    private final ReaderEventPublisher readerEventPublisher;

    @Transactional
    public NovelArticleDetailDTO saveFromWorker(NovelArticleSaveRequest request) {
        validateSaveRequest(request);
        boolean isNew = !articleExists(request.getSiteCode(), request.getSourceId());
        NovelArticle saved = saveArticleFields(request);
        replaceTags(saved.getId(), request.getTags());
        List<Long> changedChapterIds = new ArrayList<>();
        if (chaptersSavedIncrementally(request)) {
            contentWriteService.clearArticleSegments(saved.getId());
        } else if (hasChapters(request)) {
            changedChapterIds = replaceChaptersAndGetIds(saved.getId(), request.getChapters());
            contentWriteService.clearArticleSegments(saved.getId());
        } else {
            if (request.getChapters() != null) {
                clearChapters(saved.getId());
            }
            saveArticleBodySegments(saved, request);
        }
        recordCrawlHistory(request, saved, isNew, changedChapterIds.size());
        publishReaderEvent(saved.getId(), request.getSiteCode(), request.getSourceId(),
                isNew, changedChapterIds);
        return toDetail(saved);
    }

    @Transactional
    public NovelChapter saveChapterFromWorker(NovelArticleChapterSaveRequest request) {
        if (request == null) {
            throw new BusinessException("保存请求不能为空");
        }
        validateSaveRequest(request.getArticle());
        NovelChapterSaveRequest chapterRequest = request.getChapter();
        validateChapterSaveRequest(chapterRequest);

        NovelArticleSaveRequest articleRequest = request.getArticle();
        boolean isNew = !articleExists(articleRequest.getSiteCode(), articleRequest.getSourceId());
        NovelArticle article = saveArticleFields(articleRequest);
        replaceTags(article.getId(), articleRequest.getTags());
        contentWriteService.clearArticleSegments(article.getId());
        NovelChapter saved = upsertChapter(article.getId(), chapterRequest);

        recordChapterCrawlHistory(request, article, saved);
        if (isNew) {
            publishReaderEvent(article.getId(), articleRequest.getSiteCode(),
                    articleRequest.getSourceId(), true,
                    saved.getId() != null ? List.of(saved.getId()) : List.of());
        } else {
            publishChapterReaderEvent(article.getId(), articleRequest.getSiteCode(),
                    articleRequest.getSourceId(), saved.getId());
        }
        return saved;
    }

    public Page<NovelArticleSummaryDTO> search(String keyword,
                                               String siteCode,
                                               String category,
                                               String tag,
                                               String author,
                                               String forumId,
                                               Pageable pageable) {
        return search(keyword, siteCode, category, tag, author, forumId, null, null, pageable);
    }

    public Page<NovelArticleSummaryDTO> search(String keyword,
                                               String siteCode,
                                               String category,
                                               String tag,
                                               String author,
                                               String forumId,
                                               Boolean favorite,
                                               Long userId,
                                               Pageable pageable) {
        String normalizedTag = tag == null || tag.isBlank() ? null : normalizeTag(tag);
        Long resolvedUserId = resolveUserId(userId);
        Page<NovelArticleSummaryRowDTO> articles = articleRepository.searchSummaries(
                blankToNull(keyword),
                siteCode == null || siteCode.isBlank() ? null : normalizeSiteCode(siteCode),
                blankToNull(category),
                blankToNull(author),
                blankToNull(forumId),
                normalizedTag,
                favorite,
                resolvedUserId,
                pageable
        );
        List<Long> ids = articles.getContent().stream().map(NovelArticleSummaryRowDTO::getId).toList();
        Map<Long, List<String>> tagMap = loadTagMap(ids);
        Map<Long, NovelChapterSummaryDTO> latestChapterMap = loadLatestChapterMap(ids);
        Map<Long, NovelArticleFavorite> favoriteMap = loadFavoriteMap(resolvedUserId, ids);
        List<NovelArticleSummaryDTO> content = articles.getContent().stream()
                .map(article -> toSummary(
                        article,
                        tagMap.getOrDefault(article.getId(), List.of()),
                        latestChapterMap.get(article.getId()),
                        favoriteMap.get(article.getId())))
                .toList();
        return new PageImpl<>(content, pageable, articles.getTotalElements());
    }

    public NovelArticleDetailDTO getDetail(Long id) {
        return getDetail(id, false);
    }

    public NovelArticleDetailDTO getDetail(Long id, boolean includeContent) {
        NovelArticle article = articleRepository.findById(id)
                .orElseThrow(() -> new BusinessException("小说不存在: " + id));
        return toDetail(article, includeContent, NovelReadingProgressService.DEFAULT_USER_ID);
    }

    public NovelArticleDetailDTO getDetail(Long id, boolean includeContent, Long userId) {
        NovelArticle article = articleRepository.findById(id)
                .orElseThrow(() -> new BusinessException("小说不存在: " + id));
        return toDetail(article, includeContent, resolveUserId(userId));
    }

    public List<NovelChapterSummaryDTO> listChapters(Long articleId) {
        ensureArticleExists(articleId);
        return chapterRepository.findSummariesByArticleIdOrderByChapterNoAsc(articleId);
    }

    public Page<NovelChapterSummaryDTO> listChapters(Long articleId, Pageable pageable) {
        ensureArticleExists(articleId);
        return chapterRepository.findSummariesByArticleIdOrderByChapterNoAsc(articleId, pageable);
    }

    public NovelChapter getChapter(Long articleId, Long chapterId) {
        ensureArticleExists(articleId);
        NovelChapter chapter = chapterRepository.findById(chapterId)
                .orElseThrow(() -> new BusinessException("章节不存在: " + chapterId));
        if (!Objects.equals(chapter.getArticleId(), articleId)) {
            throw new BusinessException("章节不属于该小说");
        }
        return contentReadService.fillChapterContent(chapter);
    }

    public NovelChapterContentDTO getChapterContent(Long articleId, Long chapterId, boolean applyContentRules) {
        NovelChapter chapter = getChapter(articleId, chapterId);
        boolean rulesApplied = false;
        String rulesVersion = null;
        List<String> warnings = List.of();
        if (applyContentRules) {
            NovelArticle article = articleRepository.findById(articleId)
                    .orElseThrow(() -> new BusinessException("小说不存在: " + articleId));
            NovelContentRuleResultDTO result = contentRuleService.applyContentRules(article.getSiteCode(), chapter.getContentText());
            chapter.setContentText(result.getContent());
            rulesApplied = true;
            rulesVersion = result.getRuleVersion();
            warnings = result.getWarnings();
        }
        return toChapterContent(chapter, rulesApplied, rulesVersion, warnings);
    }

    public List<NovelTag> listTags() {
        return tagRepository.findAllByOrderByNameAsc();
    }

    public List<String> listCategories() {
        return articleRepository.findDistinctCategories();
    }

    public List<String> listAuthors() {
        return articleRepository.findDistinctAuthors();
    }

    public List<String> listForumNames() {
        return articleRepository.findDistinctForumNames();
    }

    @Transactional
    public void deleteArticle(Long id) {
        deleteArticleInternal(id);
    }

    @Transactional
    public void deleteArticles(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            throw new BusinessException("小说ID不能为空");
        }
        ids.stream()
                .filter(Objects::nonNull)
                .distinct()
                .forEach(this::deleteArticleInternal);
    }

    private void deleteArticleInternal(Long id) {
        NovelArticle article = articleRepository.findById(id)
                .orElseThrow(() -> new BusinessException("小说不存在: " + id));
        List<NovelChapter> chapters = chapterRepository.findByArticleIdOrderByChapterNoAsc(id);
        if (!chapters.isEmpty()) {
            chapterRepository.deleteAll(chapters);
            chapterRepository.flush();
        }
        contentWriteService.clearAllArticleContent(id);
        favoriteRepository.deleteByArticleId(id);
        readingProgressRepository.deleteByArticleId(id);
        articleTagRepository.deleteByArticleId(id);
        articleTagRepository.flush();
        articleRepository.delete(article);
        log.info("已删除小说: id={}, title={}", id, article.getTitle());
    }

    public boolean articleExists(String siteCode, String sourceId) {
        return articleRepository.existsBySiteCodeAndSourceId(
                normalizeSiteCode(siteCode), sourceId);
    }

    public List<String> findExistingSourceIds(String siteCode, List<String> sourceIds) {
        if (sourceIds == null || sourceIds.isEmpty()) {
            return List.of();
        }
        List<String> normalizedIds = sourceIds.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(sourceId -> !sourceId.isBlank())
                .distinct()
                .toList();
        if (normalizedIds.isEmpty()) {
            return List.of();
        }
        return articleRepository.findExistingSourceIds(normalizeSiteCode(siteCode), normalizedIds);
    }

    public CrawlerArticleSummaryDTO getCrawlerArticleSummary(String siteCode, String sourceId, String novelSourceId) {
        String normalizedSiteCode = normalizeSiteCode(siteCode);
        if (sourceId != null && !sourceId.isBlank()) {
            return articleRepository.findBySiteCodeAndSourceId(normalizedSiteCode, sourceId)
                    .map(this::toCrawlerArticleSummary)
                    .orElseGet(() -> emptyCrawlerArticleSummary(normalizedSiteCode, sourceId));
        }
        if (novelSourceId != null && !novelSourceId.isBlank()) {
            return getCrawlerArticleSummaryByNovelSourceId(normalizedSiteCode, novelSourceId.trim());
        }
        return emptyCrawlerArticleSummary(normalizedSiteCode, null);
    }

    public List<NovelArticle> findAllByIds(List<Long> articleIds) {
        return articleRepository.findAllById(articleIds);
    }

    public String readContentText(NovelArticle article) {
        return contentReadService.readArticleText(article);
    }

    public String readContentMarkdown(NovelArticle article) {
        return contentReadService.readArticleMarkdown(article);
    }

    public String readContentHtml(NovelArticle article) {
        return contentReadService.readArticleHtml(article);
    }

    public String readChapterHtml(NovelChapter chapter) {
        return contentReadService.readChapterHtml(chapter);
    }

    public void publishReparseReaderEvent(Long articleId, String siteCode, String sourceId, Long chapterId) {
        if (chapterId == null) {
            publishReaderEvent(articleId, siteCode, sourceId, false, List.of());
        } else {
            publishChapterReaderEvent(articleId, siteCode, sourceId, chapterId);
        }
    }

    public List<NovelChapter> getChaptersForExport(Long articleId) {
        List<NovelChapter> chapters = chapterRepository.findByArticleIdOrderByChapterNoAsc(articleId);
        return contentReadService.fillChaptersContent(chapters);
    }

    public List<String> getTags(Long articleId) {
        return loadTagMap(List.of(articleId)).getOrDefault(articleId, List.of());
    }

    private void validateSaveRequest(NovelArticleSaveRequest request) {
        if (request == null) {
            throw new BusinessException("article不能为空");
        }
        if (request.getSiteCode() == null || request.getSiteCode().isBlank()) {
            throw new BusinessException("siteCode不能为空");
        }
        if (request.getSourceId() == null || request.getSourceId().isBlank()) {
            throw new BusinessException("sourceId不能为空");
        }
        if (request.getSourceUrl() == null || request.getSourceUrl().isBlank()) {
            throw new BusinessException("sourceUrl不能为空");
        }
        if (request.getTitle() == null || request.getTitle().isBlank()) {
            throw new BusinessException("title不能为空");
        }
        if (looksLikeVerificationPayload(
                request.getTitle(),
                request.getContentText(),
                request.getContentHtml(),
                request.getContentMarkdown())) {
            throw new BusinessException("检测到机器人/安全验证页，拒绝保存为小说正文: " + request.getSourceUrl());
        }
        if (request.getChapters() != null) {
            for (NovelChapterSaveRequest chapter : request.getChapters()) {
                if (chapter == null) {
                    continue;
                }
                if (looksLikeVerificationPayload(
                        chapter.getTitle(),
                        chapter.getContentText(),
                        chapter.getContentHtml())) {
                    throw new BusinessException("检测到机器人/安全验证页，拒绝保存为小说章节: " + chapter.getSourceUrl());
                }
            }
        }
    }

    private void validateChapterSaveRequest(NovelChapterSaveRequest request) {
        if (request == null) {
            throw new BusinessException("chapter不能为空");
        }
        if (request.getChapterNo() == null) {
            throw new BusinessException("chapterNo不能为空");
        }
        if (request.getTitle() == null || request.getTitle().isBlank()) {
            throw new BusinessException("chapter title不能为空");
        }
        if (looksLikeVerificationPayload(
                request.getTitle(),
                request.getContentText(),
                request.getContentHtml())) {
            throw new BusinessException("检测到机器人/安全验证页，拒绝保存为小说章节: " + request.getSourceUrl());
        }
    }

    private NovelArticle saveArticleFields(NovelArticleSaveRequest request) {
        NovelArticle article = articleRepository.findBySiteCodeAndSourceId(normalizeSiteCode(request.getSiteCode()), request.getSourceId())
                .orElseGet(NovelArticle::new);

        article.setSiteCode(normalizeSiteCode(request.getSiteCode()));
        article.setSourceId(request.getSourceId());
        article.setSourceUrl(request.getSourceUrl());
        article.setForumId(blankToNull(request.getForumId()));
        article.setForumName(blankToNull(request.getForumName()));
        article.setTitle(request.getTitle().trim());
        article.setAuthor(blankToNull(request.getAuthor()));
        article.setCategory(blankToNull(request.getCategory()));
        article.setIntro(blankToNull(request.getIntro()));
        article.setCoverUrl(blankToNull(request.getCoverUrl()));
        saveCoverBase64(article, request);
        article.setStatus(blankToNull(request.getStatus()));
        article.setWordCount(resolveWordCount(request));
        article.setContentText(contentWriteService.preview(request.getContentText()));
        article.setContentHtml(null);
        article.setContentMarkdown(contentWriteService.preview(
                request.getContentMarkdown() != null ? request.getContentMarkdown() : request.getContentText()));
        article.setContentHash(blankToNull(request.getContentHash()));
        article.setMetadataJson(toJson(request.getMetadata()));
        article.setSourceUpdatedAt(request.getSourceUpdatedAt());
        article.setLastCrawledAt(LocalDateTime.now());
        return articleRepository.save(article);
    }

    private void replaceTags(Long articleId, List<String> tags) {
        articleTagRepository.deleteByArticleId(articleId);
        articleTagRepository.flush();
        if (tags == null || tags.isEmpty()) {
            return;
        }
        Map<String, String> tagNamesByNormalized = new LinkedHashMap<>();
        for (String tagName : tags) {
            if (tagName == null || tagName.isBlank()) {
                continue;
            }
            String trimmedName = tagName.trim();
            tagNamesByNormalized.putIfAbsent(normalizeTag(trimmedName), trimmedName);
        }
        for (Map.Entry<String, String> entry : tagNamesByNormalized.entrySet()) {
            String normalizedName = entry.getKey();
            String tagName = entry.getValue();
            NovelTag tag = tagRepository.findByNormalizedName(normalizedName)
                    .orElseGet(() -> tagRepository.save(NovelTag.builder()
                            .name(tagName)
                            .normalizedName(normalizedName)
                            .build()));
            articleTagRepository.save(NovelArticleTag.builder()
                    .articleId(articleId)
                    .tagId(tag.getId())
                    .source("site")
                    .build());
        }
    }

    private List<Long> replaceChaptersAndGetIds(Long articleId, List<NovelChapterSaveRequest> chapters) {
        List<Long> ids = replaceChaptersInternal(articleId, chapters);
        return ids;
    }

    private void replaceChapters(Long articleId, List<NovelChapterSaveRequest> chapters) {
        replaceChaptersInternal(articleId, chapters);
    }

    private List<Long> replaceChaptersInternal(Long articleId, List<NovelChapterSaveRequest> chapters) {
        List<NovelChapter> existing = chapterRepository.findByArticleIdOrderByChapterNoAsc(articleId);
        if (!existing.isEmpty()) {
            contentWriteService.clearAllArticleContent(articleId);
            chapterRepository.deleteAll(existing);
            chapterRepository.flush();
        }
        if (chapters == null || chapters.isEmpty()) {
            return List.of();
        }
        int fallbackNo = 1;
        List<NovelChapter> entities = new ArrayList<>();
        List<NovelChapterSaveRequest> sources = new ArrayList<>();
        Set<String> seenSourceIds = new LinkedHashSet<>();
        for (NovelChapterSaveRequest chapter : chapters) {
            if (chapter == null) {
                continue;
            }
            String sourceId = blankToNull(chapter.getSourceId());
            if (sourceId != null && !seenSourceIds.add(sourceId)) {
                fallbackNo++;
                continue;
            }
            Integer chapterNo = chapter.getChapterNo() == null ? fallbackNo : chapter.getChapterNo();
            String title = chapter.getTitle() == null || chapter.getTitle().isBlank()
                    ? "第 " + chapterNo + " 章"
                    : chapter.getTitle().trim();
            NovelChapter entity = NovelChapter.builder()
                    .articleId(articleId)
                    .sourceId(sourceId)
                    .chapterNo(chapterNo)
                    .title(title)
                    .contentHash(blankToNull(chapter.getContentHash()))
                    .sourceUrl(blankToNull(chapter.getSourceUrl()))
                    .wordCount(contentWriteService.wordCount(chapter.getContentText()))
                    .contentBytes(contentWriteService.contentBytes(
                            chapter.getContentText(),
                            chapter.getContentHtml(),
                            chapter.getContentMarkdown()))
                    .build();
            applyChapterBodyFields(entity, chapter);
            entities.add(entity);
            sources.add(chapter);
            fallbackNo++;
        }
        List<NovelChapter> savedChapters = chapterRepository.saveAll(entities);
        for (int i = 0; i < savedChapters.size(); i++) {
            NovelChapterSaveRequest source = sources.get(i);
            saveChapterBody(savedChapters.get(i), source);
        }
        return savedChapters.stream().map(NovelChapter::getId).toList();
    }

    private void clearChapters(Long articleId) {
        List<NovelChapter> existing = chapterRepository.findByArticleIdOrderByChapterNoAsc(articleId);
        if (existing.isEmpty()) {
            return;
        }
        contentWriteService.clearAllArticleContent(articleId);
        chapterRepository.deleteAll(existing);
        chapterRepository.flush();
    }

    private NovelChapter upsertChapter(Long articleId, NovelChapterSaveRequest request) {
        String sourceId = blankToNull(request.getSourceId());
        NovelChapter chapter = sourceId == null
                ? new NovelChapter()
                : chapterRepository.findByArticleIdAndSourceId(articleId, sourceId).orElseGet(NovelChapter::new);
        chapter.setArticleId(articleId);
        chapter.setSourceId(sourceId);
        chapter.setChapterNo(request.getChapterNo());
        chapter.setTitle(request.getTitle().trim());
        chapter.setContentHash(blankToNull(request.getContentHash()));
        chapter.setSourceUrl(blankToNull(request.getSourceUrl()));
        chapter.setWordCount(contentWriteService.wordCount(request.getContentText()));
        chapter.setContentBytes(contentWriteService.contentBytes(
                request.getContentText(),
                request.getContentHtml(),
                request.getContentMarkdown()));
        applyChapterBodyFields(chapter, request);
        NovelChapter saved = chapterRepository.save(chapter);
        saveChapterBody(saved, request);
        return contentReadService.fillChapterContent(saved);
    }

    private void applyChapterBodyFields(NovelChapter chapter, NovelChapterSaveRequest request) {
        if (contentWriteService.shouldSplitChapter(
                request.getContentText(),
                request.getContentHtml(),
                request.getContentMarkdown())) {
            chapter.setContentText(null);
            chapter.setContentHtml(null);
            chapter.setContentMarkdown(null);
            return;
        }
        chapter.setContentText(blankToNull(request.getContentText()));
        chapter.setContentHtml(blankToNull(request.getContentHtml()));
        chapter.setContentMarkdown(blankToNull(request.getContentMarkdown()));
    }

    private void saveArticleBodySegments(NovelArticle article, NovelArticleSaveRequest request) {
        if (hasContent(request.getContentText(), request.getContentHtml(), request.getContentMarkdown())) {
            contentWriteService.replaceArticleSegments(
                    article.getId(),
                    article.getTitle(),
                    request.getContentText(),
                    request.getContentHtml(),
                    request.getContentMarkdown());
        } else {
            contentWriteService.clearArticleSegments(article.getId());
        }
    }

    private void saveChapterBody(NovelChapter chapter, NovelChapterSaveRequest request) {
        if (contentWriteService.shouldSplitChapter(
                request.getContentText(),
                request.getContentHtml(),
                request.getContentMarkdown())) {
            contentWriteService.replaceChapterSegments(
                    chapter.getArticleId(),
                    chapter.getId(),
                    chapter.getTitle(),
                    request.getContentText(),
                    request.getContentHtml(),
                    request.getContentMarkdown());
        } else {
            contentWriteService.clearChapterSegments(chapter.getId());
        }
    }

    private boolean hasContent(String... values) {
        if (values == null) {
            return false;
        }
        return Arrays.stream(values).anyMatch(value -> value != null && !value.isBlank());
    }

    private boolean hasChapters(NovelArticleSaveRequest request) {
        return request.getChapters() != null && !request.getChapters().isEmpty();
    }

    private NovelArticleDetailDTO toDetail(NovelArticle article) {
        return toDetail(article, false, NovelReadingProgressService.DEFAULT_USER_ID);
    }

    private NovelArticleDetailDTO toDetail(NovelArticle article, boolean includeContent) {
        return toDetail(article, includeContent, NovelReadingProgressService.DEFAULT_USER_ID);
    }

    private NovelArticleDetailDTO toDetail(NovelArticle article, boolean includeContent, Long userId) {
        String contentText = null;
        String contentMarkdown = null;
        String contentHtml = null;
        int chapterCount = 0;
        NovelChapterSummaryDTO latestChapter = null;
        if (includeContent) {
            contentText = contentReadService.readArticleText(article);
            contentMarkdown = contentReadService.readArticleMarkdown(article);
            contentHtml = contentReadService.readArticleHtml(article);
        } else {
            chapterCount = chapterRepository.countByArticleId(article.getId());
            var latestList = chapterRepository.findLatestSummariesByArticleIdIn(List.of(article.getId()));
            if (!latestList.isEmpty()) {
                latestChapter = latestList.get(0);
            }
        }
        NovelArticleFavorite favorite = favoriteRepository.findByUserIdAndArticleId(userId, article.getId()).orElse(null);
        return NovelArticleDetailDTO.builder()
                .id(article.getId())
                .latestChapter(latestChapter)
                .siteCode(article.getSiteCode())
                .sourceId(article.getSourceId())
                .sourceUrl(article.getSourceUrl())
                .forumId(article.getForumId())
                .forumName(article.getForumName())
                .title(article.getTitle())
                .author(article.getAuthor())
                .category(article.getCategory())
                .intro(article.getIntro())
                .coverUrl(article.getCoverUrl())
                .coverBase64(article.getCoverBase64())
                .coverMimeType(article.getCoverMimeType())
                .coverSizeBytes(article.getCoverSizeBytes())
                .status(article.getStatus())
                .wordCount(article.getWordCount())
                .contentText(contentText)
                .contentHtml(contentHtml)
                .contentMarkdown(contentMarkdown)
                .chapterCount(chapterCount)
                .metadataJson(article.getMetadataJson())
                .tags(getTags(article.getId()))
                .favorite(favorite != null)
                .favoritedAt(favorite != null ? favorite.getFavoritedAt() : null)
                .firstSeenAt(article.getFirstSeenAt())
                .lastCrawledAt(article.getLastCrawledAt())
                .sourceUpdatedAt(article.getSourceUpdatedAt())
                .build();
    }

    private NovelArticleSummaryDTO toSummary(NovelArticleSummaryRowDTO article,
                                             List<String> tags,
                                             NovelChapterSummaryDTO latestChapter,
                                             NovelArticleFavorite favorite) {
        return NovelArticleSummaryDTO.builder()
                .id(article.getId())
                .siteCode(article.getSiteCode())
                .sourceId(article.getSourceId())
                .sourceUrl(article.getSourceUrl())
                .forumId(article.getForumId())
                .forumName(article.getForumName())
                .title(article.getTitle())
                .author(article.getAuthor())
                .category(article.getCategory())
                .intro(article.getIntro())
                .coverUrl(article.getCoverUrl())
                .status(article.getStatus())
                .wordCount(article.getWordCount())
                .tags(tags)
                .latestChapter(latestChapter)
                .favorite(favorite != null)
                .favoritedAt(favorite != null ? favorite.getFavoritedAt() : null)
                .firstSeenAt(article.getFirstSeenAt())
                .lastCrawledAt(article.getLastCrawledAt())
                .build();
    }

    private Map<Long, NovelArticleFavorite> loadFavoriteMap(Long userId, List<Long> articleIds) {
        if (articleIds == null || articleIds.isEmpty()) {
            return Map.of();
        }
        return favoriteRepository.findByUserIdAndArticleIdIn(userId, articleIds).stream()
                .collect(Collectors.toMap(
                        NovelArticleFavorite::getArticleId,
                        Function.identity(),
                        (first, second) -> first
                ));
    }

    private NovelChapterContentDTO toChapterContent(NovelChapter chapter,
                                                    boolean rulesApplied,
                                                    String rulesVersion,
                                                    List<String> warnings) {
        return NovelChapterContentDTO.builder()
                .id(chapter.getId())
                .articleId(chapter.getArticleId())
                .sourceId(chapter.getSourceId())
                .chapterNo(chapter.getChapterNo())
                .title(chapter.getTitle())
                .contentText(chapter.getContentText())
                .contentHtml(chapter.getContentHtml())
                .contentMarkdown(chapter.getContentMarkdown())
                .contentHash(chapter.getContentHash())
                .sourceUrl(chapter.getSourceUrl())
                .wordCount(chapter.getWordCount())
                .contentBytes(chapter.getContentBytes())
                .contentRulesApplied(rulesApplied)
                .contentRulesVersion(rulesVersion)
                .contentRulesWarnings(warnings)
                .createdAt(chapter.getCreatedAt())
                .updatedAt(chapter.getUpdatedAt())
                .build();
    }

    private Map<Long, List<String>> loadTagMap(List<Long> articleIds) {
        if (articleIds == null || articleIds.isEmpty()) {
            return Map.of();
        }
        List<NovelArticleTag> links = articleTagRepository.findByArticleIdIn(articleIds);
        List<Long> tagIds = links.stream()
                .map(NovelArticleTag::getTagId)
                .distinct()
                .toList();
        Map<Long, NovelTag> tagById = tagRepository.findAllById(tagIds)
                .stream()
                .collect(Collectors.toMap(NovelTag::getId, Function.identity()));
        return links.stream()
                .collect(Collectors.groupingBy(
                        NovelArticleTag::getArticleId,
                        Collectors.mapping(link -> tagById.get(link.getTagId()) == null ? "" : tagById.get(link.getTagId()).getName(),
                                Collectors.filtering(name -> name != null && !name.isBlank(), Collectors.toList()))
                ));
    }

    private Map<Long, NovelChapterSummaryDTO> loadLatestChapterMap(List<Long> articleIds) {
        if (articleIds == null || articleIds.isEmpty()) {
            return Map.of();
        }
        return chapterRepository.findLatestSummariesByArticleIdIn(articleIds).stream()
                .collect(Collectors.toMap(
                        NovelChapterSummaryDTO::getArticleId,
                        Function.identity(),
                        (first, second) -> first
                ));
    }

    private void ensureArticleExists(Long articleId) {
        if (!articleRepository.existsById(articleId)) {
            throw new BusinessException("小说不存在: " + articleId);
        }
    }

    private Long resolveWordCount(NovelArticleSaveRequest request) {
        if (request.getWordCount() != null) {
            return request.getWordCount();
        }
        if (request.getContentText() == null) {
            return null;
        }
        return (long) request.getContentText().replaceAll("\\s+", "").length();
    }

    private boolean chaptersSavedIncrementally(NovelArticleSaveRequest request) {
        return request.getMetadata() != null
                && Boolean.TRUE.equals(request.getMetadata().get("chaptersSavedIncrementally"));
    }

    private CrawlerArticleSummaryDTO getCrawlerArticleSummaryByNovelSourceId(String siteCode, String novelSourceId) {
        List<NovelArticle> candidates = articleRepository
                .findTop200BySiteCodeAndMetadataJsonContainingOrderByLastCrawledAtDesc(siteCode, novelSourceId);
        NovelArticle bestArticle = null;
        Map<String, Object> bestMetadata = Map.of();
        String bestSourceUpdatedAt = null;
        for (NovelArticle article : candidates) {
            Map<String, Object> metadata = parseMetadata(article.getMetadataJson());
            if (!novelSourceId.equals(String.valueOf(metadata.get("novelSourceId")))) {
                continue;
            }
            String sourceUpdatedAt = metadataValue(metadata, "sourceUpdatedAt");
            if (sourceUpdatedAt == null && article.getSourceUpdatedAt() != null) {
                sourceUpdatedAt = article.getSourceUpdatedAt().toString();
            }
            if (bestArticle == null || compareNullableIso(sourceUpdatedAt, bestSourceUpdatedAt) > 0) {
                bestArticle = article;
                bestMetadata = metadata;
                bestSourceUpdatedAt = sourceUpdatedAt;
            }
        }
        if (bestArticle == null) {
            return emptyCrawlerArticleSummary(siteCode, novelSourceId);
        }
        return toCrawlerArticleSummary(bestArticle, bestMetadata);
    }

    private CrawlerArticleSummaryDTO toCrawlerArticleSummary(NovelArticle article) {
        return toCrawlerArticleSummary(article, parseMetadata(article.getMetadataJson()));
    }

    private CrawlerArticleSummaryDTO toCrawlerArticleSummary(NovelArticle article, Map<String, Object> metadata) {
        return CrawlerArticleSummaryDTO.builder()
                .exists(true)
                .siteCode(article.getSiteCode())
                .sourceId(article.getSourceId())
                .sourceUrl(article.getSourceUrl())
                .title(article.getTitle())
                .wordCount(article.getWordCount())
                .contentHash(article.getContentHash())
                .hasCoverBase64(article.getCoverBase64() != null && !article.getCoverBase64().isBlank())
                .chapters(chapterRepository.findSummariesByArticleIdOrderByChapterNoAsc(article.getId()))
                .metadata(metadata)
                .updatedAt(article.getUpdatedAt())
                .lastCrawledAt(article.getLastCrawledAt())
                .sourceUpdatedAt(article.getSourceUpdatedAt())
                .build();
    }

    private CrawlerArticleSummaryDTO emptyCrawlerArticleSummary(String siteCode, String sourceId) {
        return CrawlerArticleSummaryDTO.builder()
                .exists(false)
                .siteCode(siteCode)
                .sourceId(sourceId)
                .chapters(List.of())
                .metadata(Map.of())
                .build();
    }

    private Map<String, Object> parseMetadata(String metadataJson) {
        if (metadataJson == null || metadataJson.isBlank()) {
            return Map.of();
        }
        try {
            return crawlerObjectMapper.readValue(
                    metadataJson,
                    crawlerObjectMapper.getTypeFactory().constructMapType(Map.class, String.class, Object.class));
        } catch (Exception e) {
            log.warn("小说metadata解析失败: {}", e.getMessage());
            return Map.of();
        }
    }

    private String metadataValue(Map<String, Object> metadata, String key) {
        Object value = metadata == null ? null : metadata.get(key);
        return value == null ? null : String.valueOf(value);
    }

    private int compareNullableIso(String left, String right) {
        if (left == null && right == null) {
            return 0;
        }
        if (left == null) {
            return -1;
        }
        if (right == null) {
            return 1;
        }
        return left.compareTo(right);
    }

    private String normalizeSiteCode(String siteCode) {
        return siteCode == null ? null : siteCode.trim().toLowerCase();
    }

    private Long resolveUserId(Long userId) {
        return userId == null || userId < 0 ? NovelReadingProgressService.DEFAULT_USER_ID : userId;
    }

    private static final long MAX_COVER_SIZE_BYTES = 5_242_880L; // 5MB

    private void saveCoverBase64(NovelArticle article, NovelArticleSaveRequest request) {
        String base64 = request.getCoverBase64();
        if (base64 == null || base64.isBlank()) {
            return;
        }
        Long sizeBytes = request.getCoverSizeBytes();
        if (sizeBytes != null && sizeBytes > MAX_COVER_SIZE_BYTES) {
            log.warn("封面原始图片超过 5MB 限制 ({} bytes)，跳过保存: articleId={}",
                    sizeBytes, article.getId());
            return;
        }
        // 校验 base64 解码后大小
        try {
            String pureBase64 = base64;
            if (base64.startsWith("data:")) {
                int commaIdx = base64.indexOf(',');
                if (commaIdx > 0) {
                    pureBase64 = base64.substring(commaIdx + 1);
                }
            }
            byte[] decoded = java.util.Base64.getDecoder().decode(pureBase64);
            if (decoded.length > MAX_COVER_SIZE_BYTES) {
                log.warn("封面 base64 解码后超过 5MB 限制 ({} bytes)，跳过保存: articleId={}",
                        decoded.length, article.getId());
                return;
            }
            article.setCoverBase64(base64);
            article.setCoverMimeType(blankToNull(request.getCoverMimeType()));
            article.setCoverSizeBytes((long) decoded.length);
            article.setCoverHash(blankToNull(request.getCoverHash()));
        } catch (IllegalArgumentException e) {
            log.warn("封面 base64 解码失败，跳过保存: articleId={}, error={}",
                    article.getId(), e.getMessage());
        }
    }

    private String normalizeTag(String value) {
        String normalized = Normalizer.normalize(value.trim(), Normalizer.Form.NFKC).toLowerCase();
        return normalized.replaceAll("\\s+", " ");
    }

    private String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private String toJson(Map<String, Object> value) {
        if (value == null || value.isEmpty()) {
            return null;
        }
        try {
            return crawlerObjectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new BusinessException("metadata序列化失败: " + e.getMessage());
        }
    }

    private boolean looksLikeVerificationPayload(String title, String... contentValues) {
        String normalizedTitle = normalizeMarkerText(title);
        String normalizedContent = normalizeMarkerText(contentValues);
        int contentLength = normalizedContent.length();
        if (VERIFICATION_TITLE_MARKERS.stream().anyMatch(normalizedTitle::contains)
                && contentLength <= SHORT_VERIFICATION_TEXT_LIMIT) {
            return true;
        }
        if (STRONG_VERIFICATION_CONTENT_MARKERS.stream().anyMatch(normalizedContent::contains)) {
            return contentLength <= STRONG_VERIFICATION_TEXT_LIMIT;
        }
        if (VERIFICATION_CONTENT_MARKERS.stream().anyMatch(normalizedContent::contains)) {
            return contentLength <= SHORT_VERIFICATION_TEXT_LIMIT;
        }
        return normalizedContent.contains("just a moment") && contentLength < 1000;
    }

    private String normalizeMarkerText(String... values) {
        if (values == null || values.length == 0) {
            return "";
        }
        String joined = Arrays.stream(values)
                .filter(Objects::nonNull)
                .collect(Collectors.joining("\n"));
        if (joined.isBlank()) {
            return "";
        }
        String normalized = Normalizer.normalize(joined, Normalizer.Form.NFKC).toLowerCase();
        return WHITESPACE.matcher(normalized).replaceAll(" ").trim();
    }

    private void recordCrawlHistory(NovelArticleSaveRequest request, NovelArticle saved,
                                     boolean isNew, int chapterCount) {
        try {
            NovelCrawlHistory history = NovelCrawlHistory.builder()
                    .source("NOVEL_CRAWL")
                    .operationType(isNew ? "CRAWL_ARTICLE" : "CRAWL_CHAPTER")
                    .status("SUCCESS")
                    .taskId(request.getCrawlerTaskId())
                    .articleId(saved.getId())
                    .siteCode(saved.getSiteCode())
                    .sourceUrl(saved.getSourceUrl())
                    .title(saved.getTitle())
                    .chapterCount(chapterCount)
                    .wordCount(saved.getWordCount())
                    .contentHash(saved.getContentHash())
                    .build();
            crawlHistoryService.record(history);
        } catch (Exception e) {
            log.warn("记录抓取历史失败: articleId={}, error={}", saved.getId(), e.getMessage());
        }
    }

    private void recordChapterCrawlHistory(NovelArticleChapterSaveRequest request,
                                            NovelArticle article, NovelChapter chapter) {
        try {
            NovelCrawlHistory history = NovelCrawlHistory.builder()
                    .source("NOVEL_CRAWL")
                    .operationType("CRAWL_CHAPTER")
                    .status("SUCCESS")
                    .taskId(request.getArticle() != null ? request.getArticle().getCrawlerTaskId() : null)
                    .articleId(article.getId())
                    .chapterId(chapter.getId())
                    .siteCode(article.getSiteCode())
                    .sourceUrl(chapter.getSourceUrl())
                    .title(article.getTitle())
                    .chapterTitle(chapter.getTitle())
                    .chapterNo(chapter.getChapterNo())
                    .wordCount(chapter.getWordCount())
                    .contentHash(chapter.getContentHash())
                    .build();
            crawlHistoryService.record(history);
        } catch (Exception e) {
            log.warn("记录章节抓取历史失败: chapterId={}, error={}", chapter.getId(), e.getMessage());
        }
    }

    private void publishReaderEvent(Long articleId, String siteCode, String sourceId,
                                     boolean isNew, List<Long> changedChapterIds) {
        try {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            readerEventPublisher.publishArticleSaved(
                                    articleId, siteCode, sourceId, isNew, changedChapterIds);
                        }
                    });
        } catch (Exception e) {
            log.warn("注册 Reader 事件发布失败: articleId={}, error={}", articleId, e.getMessage());
        }
    }

    private void publishChapterReaderEvent(Long articleId, String siteCode, String sourceId,
                                            Long chapterId) {
        try {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            readerEventPublisher.publishChapterSaved(
                                    articleId, siteCode, sourceId, chapterId);
                        }
                    });
        } catch (Exception e) {
            log.warn("注册章节 Reader 事件发布失败: articleId={}, error={}", articleId, e.getMessage());
        }
    }
}
