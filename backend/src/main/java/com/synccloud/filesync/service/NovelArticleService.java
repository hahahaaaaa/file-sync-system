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
import com.synccloud.filesync.dto.NovelChapterImagePayload;
import com.synccloud.filesync.dto.NovelChapterSummaryDTO;
import com.synccloud.filesync.dto.NovelChapterVolumeBackfillRequest;
import com.synccloud.filesync.dto.NovelContentRuleResultDTO;
import com.synccloud.filesync.dto.NovelChapterSaveRequest;
import com.synccloud.filesync.entity.NovelArticle;
import com.synccloud.filesync.entity.NovelArticleFavorite;
import com.synccloud.filesync.entity.NovelArticleTag;
import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.entity.NovelTag;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.media.ImageObjectKey;
import com.synccloud.filesync.media.MediaObjectResolver;
import com.synccloud.filesync.reader.service.ReaderChapterDispatchService;
import com.synccloud.filesync.repository.NovelArticleRepository;
import com.synccloud.filesync.repository.NovelArticleFavoriteRepository;
import com.synccloud.filesync.repository.NovelArticleTagRepository;
import com.synccloud.filesync.repository.NovelChapterRepository;
import com.synccloud.filesync.repository.NovelReadingProgressRepository;
import com.synccloud.filesync.repository.NovelTagRepository;
import com.synccloud.filesync.util.NovelBookKeys;
import com.synccloud.filesync.service.novel.CollectionSplitter;
import com.synccloud.filesync.media.MediaGarbageCollectService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.synccloud.filesync.entity.NovelCrawlHistory;

import java.text.Normalizer;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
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
    /** 文章字数按章节派生（需求 #9）：worker 上报的字数只作初始值，落库后统一重算。 */
    private final com.synccloud.filesync.service.novel.NovelWordCountService novelWordCountService;
    private final UaaReadService uaaReadService;
    private final NovelDedupeService dedupeService;
    private final com.synccloud.filesync.service.novel.ChapterDuplicateService chapterDuplicates;
    /** G15: 书源书章节的按需拉取分派；UAA/sis001/Pixiv 分支不经过它。 */
    private final ReaderChapterDispatchService readerChapterDispatch;
    private final MediaObjectResolver mediaObjectResolver;
    private final CollectionSplitter collectionSplitter;
    private final NovelIllustrationService illustrations;
    private final MediaGarbageCollectService mediaCleanup;

    @Transactional
    public NovelArticleDetailDTO saveFromWorker(NovelArticleSaveRequest request) {
        validateSaveRequest(request);
        String bookKey = NovelBookKeys.bookKey(request.getTitle(), request.getAuthor());
        String site = normalizeSiteCode(request.getSiteCode());
        boolean sharedNovel = sharedSite(site) && (request.getChapters() == null
                || request.getChapters().stream().filter(Objects::nonNull).noneMatch(this::isComicChapter));
        if (sharedNovel) {
            NovelArticle target = bySource(site, request.getSourceId()).orElse(null);
            if (target == null && (hasChapters(request) || chaptersSavedIncrementally(request))) target = supplementTarget(request);
            if (target != null && (!site.equals(target.getSiteCode()) || articleRepository.countLinkedSources(target.getId()) > 0)) {
                // 不能用一个站点的目录清空另一个站点的章节。
                if (hasChapters(request)) {
                    for (NovelChapterSaveRequest chapter : request.getChapters()) {
                        if (chapter == null) continue;
                        NovelArticleChapterSaveRequest one = new NovelArticleChapterSaveRequest();
                        one.setArticle(request);
                        one.setChapter(chapter);
                        saveChapterFromWorker(one);
                    }
                    if (dedupeEnabled(request)) chapterDuplicates.afterSave(target.getId());
                    novelWordCountService.recalc(target.getId());
                }
                return toDetail(target);
            }
        }
        if (bookKey != null && !sharedNovel) {
            // 书级排重：跨站已有且覆盖率 ≥80%、本站优先级不更高时整本跳过（§B3.5）。
            NovelDedupeService.SkipDecision decision = dedupeService.decideSkip(
                    bookKey, normalizeSiteCode(request.getSiteCode()), incomingChapters(request));
            if (decision.skip() && decision.matchedArticleId() != null) {
                NovelArticle matched = articleRepository.findById(decision.matchedArticleId()).orElse(null);
                if (matched != null) {
                    log.info("跨站已有整本跳过 site={} sourceId={} title={} matched={} reason={}",
                            request.getSiteCode(), request.getSourceId(), request.getTitle(),
                            matched.getId(), decision.reason());
                    return toDetail(matched);
                }
            }
        }
        boolean isNew = !articleExists(request.getSiteCode(), request.getSourceId());
        NovelArticle saved = saveArticleFields(request, false);
        replaceTags(saved.getId(), request.getTags());
        List<Long> changedChapterIds = new ArrayList<>();
        if (chaptersSavedIncrementally(request)) {
            contentWriteService.clearArticleSegments(saved.getId());
        } else if (hasChapters(request)) {
            if (sharedNovel && request.getChapters().stream().filter(Objects::nonNull)
                    .allMatch(c -> notBlank(c.getSourceId()) && c.getChapterNo() != null && notBlank(c.getTitle()))) {
                // 整本返回的目录同样按来源增量写入，保留已拆分的原帖和分段正文。
                for (NovelChapterSaveRequest chapter : request.getChapters()) {
                    if (chapter == null) continue;
                    NovelChapter row = upsertChapter(saved.getId(), site, chapter).chapter();
                    changedChapterIds.add(row.getMergedIntoId() == null ? row.getId() : row.getMergedIntoId());
                }
            } else {
                changedChapterIds = replaceChaptersInternal(saved.getId(), site, request.getChapters());
            }
            contentWriteService.clearArticleSegments(saved.getId());
        } else {
            if (request.getChapters() != null) {
                clearChapters(saved.getId());
            }
            saveArticleBodySegments(saved, request);
        }
        recordCrawlHistory(request, saved, isNew, changedChapterIds.size());
        // 按章合并到主记录后，saved 可能已被删除，后续事件必须用合并后的文章 id（§B3.6）。
        NovelArticle merged = dedupeService.mergeAfterSave(saved);
        if (merged == null) {
            merged = saved;
        }
        if (sharedNovel && dedupeEnabled(request) && (hasChapters(request) || chaptersSavedIncrementally(request))) {
            chapterDuplicates.afterSave(merged.getId());
        }
        novelWordCountService.recalc(merged.getId());
        publishReaderEvent(merged.getId(), request.getSiteCode(), request.getSourceId(),
                isNew, changedChapterIds);
        return toDetail(merged);
    }

    /** 把本次要保存的章节转成排重用的匹配键（不含正文）。 */
    private List<NovelDedupeService.IncomingChapter> incomingChapters(NovelArticleSaveRequest request) {
        if (request.getChapters() == null || request.getChapters().isEmpty()) {
            return List.of();
        }
        List<NovelDedupeService.IncomingChapter> incoming = new ArrayList<>();
        for (NovelChapterSaveRequest chapter : request.getChapters()) {
            if (chapter == null) {
                continue;
            }
            incoming.add(new NovelDedupeService.IncomingChapter(
                    chapter.getChapterNo(), chapter.getTitle(), chapter.getContentHash()));
        }
        return incoming;
    }

    /**
     * 跨站点查重：同书名 + 同作者（忽略空白）返回其它站点的匹配作品及章节列表。
     * worker 只跳过重复章节，缺失章节继续抓取。
     */
    public Map<String, Object> findCrossSiteDuplicate(String siteCode, String title, String author) {
        String key = NovelBookKeys.bookKey(title, author);
        if (key == null || dedupeService.isIgnored(key)) {
            return Map.of("exists", false, "matches", List.of());
        }
        List<Map<String, Object>> matches = new ArrayList<>();
        for (NovelArticle row : articleRepository.findByBookKeyOrderByIdAsc(key)) {
            if (row.getSiteCode().equalsIgnoreCase(siteCode) || NovelArticle.CONTENT_COMIC.equals(row.getContentType())) {
                continue;
            }
            Long articleId = row.getId();
            Map<String, Object> match = new LinkedHashMap<>();
            match.put("id", articleId);
            match.put("siteCode", row.getSiteCode());
            match.put("sourceId", row.getSourceId());
            match.put("title", row.getTitle());
            match.put("author", row.getAuthor());
            List<Map<String, Object>> chapters = new ArrayList<>();
            for (NovelChapter chapter : chapterRepository.findByArticleIdOrderByChapterNoAsc(articleId)) {
                if (!hasChapterContent(chapter)) continue;
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("chapterNo", chapter.getChapterNo());
                item.put("title", chapter.getTitle());
                item.put("contentHash", chapter.getContentHash());
                chapters.add(item);
            }
            match.put("chapters", chapters);
            matches.add(match);
            if (matches.size() >= 5) {
                break;
            }
        }
        if (matches.isEmpty()) {
            return Map.of("exists", false, "matches", List.of());
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("exists", true);
        // 兼容旧 worker：保留首条匹配的顶层字段
        Map<String, Object> first = matches.get(0);
        result.put("id", first.get("id"));
        result.put("siteCode", first.get("siteCode"));
        result.put("sourceId", first.get("sourceId"));
        result.put("title", first.get("title"));
        result.put("author", first.get("author"));
        result.put("matches", matches);
        return result;
    }

    private static boolean sharedSite(String site) {
        return "uaa".equals(site) || "pixiv".equals(site);
    }

    private java.util.Optional<NovelArticle> bySource(String site, String source) {
        return articleRepository.findBySiteCodeAndSourceId(site, source)
                .or(() -> articleRepository.linkedArticleId(site, source).flatMap(articleRepository::findById));
    }

    /** 只为新来源绑定唯一的跨站小说。已独立建书的存量数据保留给合并预览处理。 */
    private boolean dedupeEnabled(NovelArticleSaveRequest request) {
        return request.getMetadata() == null || !Boolean.FALSE.equals(request.getMetadata().get("skipCrossSiteDuplicate"));
    }

    private NovelArticle supplementTarget(NovelArticleSaveRequest request) {
        String site = normalizeSiteCode(request.getSiteCode());
        String source = request.getSourceId();
        if (!sharedSite(site)) return null;
        NovelArticle primary = articleRepository.findBySiteCodeAndSourceId(site, source).orElse(null);
        if (primary != null) {
            // 主站后续也可能发布副站已补过的章节，需走相同的正文校验。
            return articleRepository.countLinkedSources(primary.getId()) > 0
                    ? articleRepository.lockArticle(primary.getId()).orElseThrow() : null;
        }
        Long linked = articleRepository.linkedArticleId(site, source).orElse(null);
        if (linked != null) return articleRepository.lockArticle(linked).orElseThrow();
        String key = NovelBookKeys.bookKey(request.getTitle(), request.getAuthor());
        if (key == null || dedupeService.isIgnored(key)
                || !dedupeEnabled(request)) {
            return null;
        }
        dedupeService.lockNewBook(key);
        if (articleRepository.existsBySiteCodeAndSourceId(site, source)) return null;
        NovelArticle candidate = uniqueOtherSite(site, key);
        if (candidate == null) return null;
        NovelArticle target = articleRepository.lockArticle(candidate.getId()).orElseThrow();
        if (!key.equals(target.getBookKey())) return null;
        if (articleRepository.linkedArticleId(site, source).isEmpty()) {
            articleRepository.linkSource(site, source, target.getId());
        }
        return target;
    }

    private NovelArticle uniqueOtherSite(String site, String key) {
        List<NovelArticle> candidates = articleRepository.findByBookKeyOrderByIdAsc(key).stream()
                .filter(a -> sharedSite(a.getSiteCode()) && !NovelArticle.CONTENT_COMIC.equals(a.getContentType()))
                .toList();
        return candidates.size() == 1 && !site.equals(candidates.get(0).getSiteCode()) ? candidates.get(0) : null;
    }
    /**
     * 保存结果：章节本体 + 是否新插入。
     *
     * <p>{@code created} 用来区分「新增量」与「处理量」（需求 #5）：同一章被重复抓取时
     * 走 upsert 更新，{@code created=false}，任务卡片的「新增章节」不应增长。</p>
     */
    public record SavedChapter(NovelChapter chapter, boolean created) {
    }

    @Transactional
    public SavedChapter saveChapterFromWorker(NovelArticleChapterSaveRequest request) {
        if (request == null) {
            throw new BusinessException("保存请求不能为空");
        }
        validateSaveRequest(request.getArticle());
        NovelChapterSaveRequest chapterRequest = request.getChapter();
        validateChapterSaveRequest(chapterRequest);

        NovelArticleSaveRequest articleRequest = request.getArticle();
        if (!isComicChapter(chapterRequest)) {
            NovelArticle target = supplementTarget(articleRequest);
            if (target != null) {
                return supplementChapter(target, request);
            }
        }
        boolean isNew = !articleExists(articleRequest.getSiteCode(), articleRequest.getSourceId());
        NovelArticle article = saveArticleFields(articleRequest, true);
        if (isComicChapter(chapterRequest)) {
            // 漫画作品与章节同一入口落库：作品类型由首话携带的 contentType 决定
            article.setContentType(NovelArticle.CONTENT_COMIC);
            article = articleRepository.save(article);
        }
        replaceTags(article.getId(), articleRequest.getTags());
        contentWriteService.clearArticleSegments(article.getId());
        UpsertedChapter upserted = upsertChapter(article.getId(), articleRequest.getSiteCode(), chapterRequest);
        NovelChapter saved = upserted.chapter();
        if (!isComicChapter(chapterRequest)) novelWordCountService.recalc(article.getId());
        Long visibleId = saved.getMergedIntoId() == null ? saved.getId() : saved.getMergedIntoId();

        recordChapterCrawlHistory(request, article, saved);
        if (isNew) {
            publishReaderEvent(article.getId(), articleRequest.getSiteCode(),
                    articleRequest.getSourceId(), true,
                    visibleId != null ? List.of(visibleId) : List.of());
        } else {
            publishChapterReaderEvent(article.getId(), articleRequest.getSiteCode(),
                    articleRequest.getSourceId(), visibleId);
        }
        return new SavedChapter(saved, upserted.created());
    }

    /**
     * 逐章落库后的收尾：跑一次保存后排重合并（同 bookKey 择优合并），并推一次阅读器事件。
     *
     * <p>worker 对非 UAA 适配器改成「抓一章、存一章」（每章一次 {@link #saveChapterFromWorker}），
     * 写入路径不再经过 {@link #saveFromWorker} 的整本分支；这里补回原来由整本保存负责的
     * 跨站/系列合并与阅读器通知，避免逐章落库绕过去重逻辑。</p>
     */
    @Transactional
    public Map<String, Object> finalizeIncrementalSave(String siteCode, String sourceId, boolean dedupe) {
        String normalizedSite = normalizeSiteCode(siteCode);
        NovelArticle article = bySource(normalizedSite, sourceId).orElse(null);
        if (article == null) {
            return Map.of("merged", false);
        }
        NovelArticle merged = article.getSiteCode().equals(normalizedSite) ? dedupeService.mergeAfterSave(article) : article;
        if (merged == null) {
            merged = article;
        }
        if (dedupe && sharedSite(normalizedSite)) chapterDuplicates.afterSave(merged.getId());
        // 逐章落库路径不经过整本保存，这里统一按章节派生文章字数（需求 #9）
        novelWordCountService.recalc(merged.getId());
        publishReaderEvent(merged.getId(), merged.getSiteCode(), merged.getSourceId(), false, List.of());
        return Map.of(
                "articleId", merged.getId(),
                "merged", !merged.getId().equals(article.getId()));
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
        return search(keyword, siteCode, category, tag, author, forumId, favorite, userId, null, pageable);
    }

    /**
     * 书库检索。contentType 传 novel / comic 只查对应内容类型，null 或空表示全部
     * （存量数据 contentType 为 null，按小说处理）。
     */
    public Page<NovelArticleSummaryDTO> search(String keyword,
                                               String siteCode,
                                               String category,
                                               String tag,
                                               String author,
                                               String forumId,
                                               Boolean favorite,
                                               Long userId,
                                               String contentType,
                                               Pageable pageable) {
        String normalizedTag = tag == null || tag.isBlank() ? null : normalizeTag(tag);
        Long resolvedUserId = resolveUserId(userId);
        Pageable effectivePageable = pageable.getSort().isSorted()
                ? pageable
                : PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(),
                        Sort.by(Sort.Order.desc("lastCrawledAt"), Sort.Order.desc("id")));
        Page<NovelArticleSummaryRowDTO> articles = articleRepository.searchSummaries(
                blankToNull(keyword),
                siteCode == null || siteCode.isBlank() ? null : normalizeSiteCode(siteCode),
                blankToNull(category),
                blankToNull(author),
                blankToNull(forumId),
                normalizedTag,
                favorite,
                resolvedUserId,
                normalizeContentTypeFilter(contentType),
                effectivePageable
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
        return new PageImpl<>(content, effectivePageable, articles.getTotalElements());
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

    /**
     * 分卷元数据回填（V43）：只更新已有章节的 volume_*，不碰正文。
     *
     * <p>增量采集对「已有正文」的章节直接跳过，存量书因此永远拿不到卷字段；
     * worker 解析完目录后把整批卷信息发过来，这里一次性写回。</p>
     *
     * @return 实际更新的章节行数
     */
    @Transactional
    public int backfillChapterVolumes(NovelChapterVolumeBackfillRequest request) {
        if (request == null || request.getChapters() == null || request.getChapters().isEmpty()) {
            return 0;
        }
        String volumeSite = normalizeSiteCode(request.getSiteCode());
        NovelArticle article = bySource(volumeSite, request.getSourceId()).orElse(null);
        if (article == null) {
            return 0;
        }
        boolean align = "uaa".equals(volumeSite) && request.getChapters().stream()
                .anyMatch(item -> item != null && item.getSourceSeq() != null);
        if (align) novelWordCountService.lock(article.getId());
        List<NovelChapter> rows = align ? chapterRepository.findByArticleIdForOrdering(article.getId())
                : chapterRepository.findByArticleIdOrderByChapterNoAsc(article.getId());
        Map<String, NovelChapter> bySourceId = rows.stream()
                .filter(chapter -> chapter.getMergedIntoId() == null && chapter.getSourceId() != null)
                .filter(chapter -> volumeSite.equals(chapter.getSourceSite() == null ? article.getSiteCode() : chapter.getSourceSite()))
                .collect(java.util.stream.Collectors.toMap(
                        NovelChapter::getSourceId, chapter -> chapter, (left, right) -> left));
        Map<Long, NovelChapter> changed = new LinkedHashMap<>();
        if (align) {
            boolean singleSource = volumeSite.equals(article.getSiteCode())
                    && articleRepository.countLinkedSources(article.getId()) == 0
                    && rows.stream().allMatch(row -> row.getSourceSite() == null || volumeSite.equals(row.getSourceSite()));
            for (var row : UaaChapterOrder.align(chapterRepository, rows, request.getChapters(),
                    article.getSiteCode(), singleSource)) {
                changed.put(row.getId(), row);
            }
        }
        for (NovelChapterVolumeBackfillRequest.Item item : request.getChapters()) {
            if (item == null || blankToNull(item.getSourceId()) == null) {
                continue;
            }
            NovelChapter chapter = bySourceId.get(item.getSourceId().trim());
            if (chapter == null) {
                continue;
            }
            // 空值不覆盖：worker 拿不到卷信息的章节保持原样
            boolean dirty = false;
            String volumeSourceId = blankToNull(item.getVolumeSourceId());
            if (volumeSourceId != null && !volumeSourceId.equals(chapter.getVolumeSourceId())) {
                chapter.setVolumeSourceId(volumeSourceId);
                dirty = true;
            }
            if (item.getVolumeNo() != null && !item.getVolumeNo().equals(chapter.getVolumeNo())) {
                chapter.setVolumeNo(item.getVolumeNo());
                dirty = true;
            }
            // 存量书的章号是从源站 sort 直接取的：分卷书会重号+跳号（65 个「第1章」、69 个空号）。
            // 目录顺序号 1..N 是权威值，这里一并拉直，让「第X卷第Y章」能正确定位。
            if (item.getChapterNo() != null && !item.getChapterNo().equals(chapter.getChapterNo())) {
                chapter.setChapterNo(item.getChapterNo());
                dirty = true;
            }
            String volumeTitle = blankToNull(item.getVolumeTitle());
            if (volumeTitle != null && !volumeTitle.equals(chapter.getVolumeTitle())) {
                chapter.setVolumeTitle(volumeTitle);
                dirty = true;
            }
            if (dirty) {
                changed.put(chapter.getId(), chapter);
            }
        }
        if (changed.isEmpty()) {
            return 0;
        }
        chapterRepository.saveAll(changed.values());
        log.info("分卷元数据回填: article={} site={} sourceId={} updated={}",
                article.getId(), article.getSiteCode(), article.getSourceId(), changed.size());
        return changed.size();
    }

    public NovelChapter getChapter(Long articleId, Long chapterId) {
        return getChapter(articleId, chapterId, null);
    }

    /**
     * 取单章正文。LAZY 书（UAA 在线书架）在正文缺失时会调 worker 按需拉取，
     * 见 md/UAA在线阅读按需入库方案.md §5.4。挂在这里而不是 getChapterContent：
     * 公开阅读接口 ReaderPublicController 走的也是本方法。
     */
    public NovelChapter getChapter(Long articleId, Long chapterId, Long accountId) {
        NovelArticle article = articleRepository.findById(articleId)
                .orElseThrow(() -> new BusinessException("小说不存在: " + articleId));
        NovelChapter chapter = chapterRepository.findById(chapterId)
                .orElseThrow(() -> new BusinessException("章节不存在: " + chapterId));
        if (!Objects.equals(chapter.getArticleId(), articleId)) {
            throw new BusinessException("章节不属于该小说");
        }
        // A3 职责分区：仅书源书（siteCode=rule 且书源 enabled=true）走 reader 引擎，
        // 其余一律保持原 UAA/sis001/Pixiv 行为不变。
        if (readerChapterDispatch.supports(article, chapter)) {
            chapter = readerChapterDispatch.fillChapter(article, chapter);
        } else if (uaaReadService.needsFetch(article, chapter)) {
            chapter = uaaReadService.fillChapter(article, chapter, accountId);
        }
        return contentReadService.fillChapterContent(chapter);
    }

    public NovelChapterContentDTO getChapterContent(Long articleId, Long chapterId, boolean applyContentRules) {
        return getChapterContent(articleId, chapterId, applyContentRules, null);
    }

    public NovelChapterContentDTO getChapterContent(Long articleId, Long chapterId, boolean applyContentRules, Long accountId) {
        NovelChapter chapter = getChapter(articleId, chapterId, accountId);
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

    /** 页面筛选下拉默认最多返回多少条标签/作者（后端只给一部分，避免首屏返回上万条）。 */
    public static final int FILTER_OPTION_LIMIT = 300;

    public List<NovelTag> listTags() {
        return listTags(FILTER_OPTION_LIMIT);
    }

    public List<NovelTag> listTags(int limit) {
        int size = Math.max(1, Math.min(limit, 2000));
        return tagRepository.findAllByOrderByNameAsc(PageRequest.of(0, size));
    }

    public List<String> listCategories() {
        return articleRepository.findDistinctCategories().stream()
                .flatMap(value -> splitCategories(value).stream())
                .distinct()
                .sorted()
                .toList();
    }

    private List<String> splitCategories(String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        return Arrays.stream(value.split("[,，|]"))
                .map(String::trim)
                .filter(part -> !part.isEmpty())
                .distinct()
                .toList();
    }

    private String normalizeCategoryValue(String value) {
        List<String> parts = splitCategories(value);
        return parts.isEmpty() ? null : String.join(",", parts);
    }

    public List<String> listAuthors() {
        return listAuthors(FILTER_OPTION_LIMIT);
    }

    public List<String> listAuthors(int limit) {
        int size = Math.max(1, Math.min(limit, 2000));
        return articleRepository.findDistinctAuthors(PageRequest.of(0, size));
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
        mediaCleanup.deletingArticle(id, article.getCoverObjectKey());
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
        String site = normalizeSiteCode(siteCode);
        return articleRepository.existsBySiteCodeAndSourceId(site, sourceId)
                || (sharedSite(site) && articleRepository.linkedArticleId(site, sourceId).isPresent());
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
        String site = normalizeSiteCode(siteCode);
        Set<String> found = new LinkedHashSet<>(articleRepository.findExistingSourceIds(site, normalizedIds));
        if (sharedSite(site)) found.addAll(articleRepository.linkedSourceIds(site, normalizedIds));
        return List.copyOf(found);
    }

    /**
     * 增量采集（漫画/小说）用：返回该作品**已有正文/图片**的章节 sourceId 列表，
     * 供 worker 跳过已抓过的话/章。
     *
     * <p>只返回有内容的章节：手动同步目录 / 按需阅读留下的 `PENDING` 空壳不在列表里，
     * 这样重跑时会把它们重新抓一遍补齐，而不是永久跳过。</p>
     */
    public List<String> findChapterSourceIds(String siteCode, String sourceId) {
        return findChapterSourceIds(siteCode, sourceId, null, null);
    }

    public List<String> findChapterSourceIds(String siteCode, String sourceId, String title, String author) {
        if (sourceId == null || sourceId.isBlank()) {
            return List.of();
        }
        String site = normalizeSiteCode(siteCode);
        NovelArticle book = bySource(site, sourceId.trim()).orElse(null);
        if (book == null && sharedSite(site)) {
            String key = NovelBookKeys.bookKey(title, author);
            if (key != null && !dedupeService.isIgnored(key)) book = uniqueOtherSite(site, key);
        }
        // 即使是历史合并过、还没登记来源的书，也只认本站章节 ID 或已验证的正文映射。
        return book == null ? List.of() : chapterRepository.readySourceIds(site, sourceId.trim(), book.getId(), book.getSiteCode());
    }

    private static boolean hasChapterContent(NovelChapter chapter) {
        return !"PENDING".equals(chapter.getContentState()) && (notBlank(chapter.getContentText())
                || notBlank(chapter.getContentHtml()) || notBlank(chapter.getContentMarkdown())
                || (chapter.getContentBytes() != null && chapter.getContentBytes() > 0)
                || notBlank(chapter.getAudioUrl())
                || notBlank(chapter.getImageObjectKeys()));
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    public CrawlerArticleSummaryDTO getCrawlerArticleSummary(String siteCode, String sourceId, String novelSourceId) {        String normalizedSiteCode = normalizeSiteCode(siteCode);
        if (sourceId != null && !sourceId.isBlank()) {
            return bySource(normalizedSiteCode, sourceId)
                    .map(article -> {
                        if (normalizedSiteCode.equals(article.getSiteCode())) return toCrawlerArticleSummary(article);
                        CrawlerArticleSummaryDTO summary = toCrawlerArticleSummary(article, Map.of());
                        summary.setSiteCode(normalizedSiteCode);
                        summary.setSourceId(sourceId);
                        summary.setSourceUrl(null);
                        summary.setSourceUpdatedAt(null);
                        summary.setChapters(summary.getChapters().stream()
                                .filter(c -> normalizedSiteCode.equals(c.getSourceSite())).toList());
                        return summary;
                    })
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

    private NovelArticle saveArticleFields(NovelArticleSaveRequest request, boolean incremental) {
        NovelArticle article = articleRepository.findBySiteCodeAndSourceId(normalizeSiteCode(request.getSiteCode()), request.getSourceId())
                .orElseGet(NovelArticle::new);

        if (article.getId() != null && (incremental || ("uaa".equals(article.getSiteCode()) && hasChapters(request)))) {
            novelWordCountService.lock(article.getId());
        }
        article.setSiteCode(normalizeSiteCode(request.getSiteCode()));
        article.setSourceId(request.getSourceId());
        article.setSourceUrl(request.getSourceUrl());
        article.setForumId(blankToNull(request.getForumId()));
        article.setForumName(blankToNull(request.getForumName()));
        article.setTitle(request.getTitle().trim());
        article.setAuthor(blankToNull(request.getAuthor()));
        // book_key 只做索引与业务判定，不做唯一约束（§B3.1）。
        article.setBookKey(NovelBookKeys.bookKey(article.getTitle(), article.getAuthor()));
        article.setCategory(normalizeCategoryValue(request.getCategory()));
        article.setIntro(blankToNull(request.getIntro()));
        article.setCoverUrl(blankToNull(request.getCoverUrl()));
        saveCoverBase64(article, request);
        article.setStatus(blankToNull(request.getStatus()));
        // 逐章请求携带的文章头可能只包含首章。全书字数和章节变更在同一事务提交。
        if (!incremental) article.setWordCount(resolveWordCount(request));
        else if (article.getWordCount() == null) article.setWordCount(0L);
        article.setPornRate("pixiv".equals(article.getSiteCode()) ? null : request.getPornRate());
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

    private List<Long> replaceChaptersInternal(Long articleId, String siteCode, List<NovelChapterSaveRequest> chapters) {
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
                    .volumeSourceId(blankToNull(chapter.getVolumeSourceId()))
                    .volumeNo(chapter.getVolumeNo())
                    .volumeTitle(blankToNull(chapter.getVolumeTitle()))
                    .contentHash(blankToNull(chapter.getContentHash()))
                    .sourceUrl(blankToNull(chapter.getSourceUrl()))
                    .pornRate(chapterPornRate(siteCode, chapter))
                    .wordCount(contentWriteService.wordCount(chapter.getContentText()))
                    .contentBytes(contentWriteService.contentBytes(
                            chapter.getContentText(),
                            chapter.getContentHtml(),
                            chapter.getContentMarkdown()))
                    .build();
            applyChapterBodyFields(entity, chapter);
            applyIllustrations(entity, chapter, siteCode);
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

    /**
     * 章节身份三元组（source_site / source_seq / chapter_role）。
     *
     * <p>来源与序号只应由抓取侧上报：worker 知道「这条是目录里的第几条」。
     * 走 {@link NovelChapterSaveRequest} 的旧调用方拿不到时，这里做两级兜底：
     * 站点取文章站点，序号取「同书同源已有最大值 +1」。绝不从章号推导序号。</p>
     */
    private void applyChapterSourceIdentity(NovelChapter chapter, Long articleId, String siteCode,
                                            NovelChapterSaveRequest request) {
        String site = blankToNull(request.getSourceSite());
        if (site == null) {
            site = blankToNull(siteCode);
        }
        if (site == null) {
            site = inferSiteFromSourceId(request.getSourceId());
        }
        Integer reportedSeq = request.getSourceSeq();
        if ("uaa".equals(site) && reportedSeq != null && reportedSeq > 0
                && (!site.equals(chapter.getSourceSite()) || !reportedSeq.equals(chapter.getSourceSeq()))) {
            UaaChapterOrder.reserve(chapterRepository, chapter, reportedSeq);
        }
        if (site != null) {
            chapter.setSourceSite(site);
        }

        if (reportedSeq != null && reportedSeq > 0) {
            chapter.setSourceSeq(reportedSeq);
        } else if (chapter.getSourceSeq() == null) {
            chapter.setSourceSeq(chapterRepository.maxSourceSeq(articleId, chapter.getSourceSite()) + 1);
        }

        String role = blankToNull(request.getChapterRole());
        chapter.setChapterRole(role == null ? "main" : role);

        // 排序键与身份分开维护：先给一个稳定初值，最终由 ReadingOrderService 统一重编。
        if (chapter.getSequenceNo() == null) {
            chapter.setSequenceNo(chapter.getSourceSeq());
        }
    }

    /** 兜底推断来源：uaa 的 source_id 是 19 位章节 id，pixiv 是 7~8 位作品 id。 */
    private String inferSiteFromSourceId(String sourceId) {
        String value = blankToNull(sourceId);
        if (value == null || !value.chars().allMatch(Character::isDigit)) {
            return null;
        }
        return value.length() >= 15 ? "uaa" : "pixiv";
    }

    private SavedChapter supplementChapter(NovelArticle target, NovelArticleChapterSaveRequest request) {
        NovelChapterSaveRequest chapter = request.getChapter();
        String site = normalizeSiteCode(request.getArticle().getSiteCode());
        String source = request.getArticle().getSourceId();
        String id = blankToNull(chapter.getSourceId());
        if (id == null) throw new BusinessException("跨站补章需要来源章节 ID");
        Long articleId = target.getId();
        // 已验证的相同正文只保存来源对应关系，不改写原章、阅读进度或分卷。
        NovelChapter linked = chapterRepository.linkedChapterId(site, source, id)
                .flatMap(chapterRepository::findById).orElse(null);
        if (linked != null && articleId.equals(linked.getArticleId()) && !("uaa".equals(site) && "pixiv".equals(linked.getSourceSite()))
                && sameBody(linked, chapter)) {
            return new SavedChapter(linked, false);
        }
        NovelChapter previous = chapterRepository.findByArticleIdAndSourceId(articleId, id).orElse(null);
        if (previous != null && !site.equals(previous.getSourceSite() == null ? target.getSiteCode() : previous.getSourceSite())) {
            throw new BusinessException("章节来源 ID 与其他站点冲突，已保留原章");
        }
        if (previous != null && hasChapterContent(previous)
                && !hasContent(chapter.getContentText(), chapter.getContentHtml(), chapter.getContentMarkdown())) {
            return new SavedChapter(previous, false);
        }
        String hash = blankToNull(chapter.getContentHash());
        if (previous == null && linked == null) {
            List<NovelChapter> matches = hash == null ? List.of()
                    : chapterRepository.findByArticleIdAndContentHashAndMergedIntoIdIsNull(articleId, hash);
            if (matches.isEmpty()) {
                // worker 哈希同时包含章名和作者，标点不同会导致同正文哈希不同。
                matches = chapterRepository.findByArticleIdAndChapterNoAndMergedIntoIdIsNull(articleId, chapter.getChapterNo());
            }
            for (NovelChapter same : matches) {
                if (!site.equals(same.getSourceSite() == null ? target.getSiteCode() : same.getSourceSite())
                        && !("uaa".equals(site) && "pixiv".equals(same.getSourceSite()))
                        && sameBody(same, chapter)) {
                    chapterRepository.linkChapter(site, source, id, same.getId());
                    return new SavedChapter(same, false);
                }
            }
        }
        if (linked != null) chapterRepository.unlinkChapter(site, source, id);
        chapter.setSourceSite(site);
        UpsertedChapter result = upsertChapter(articleId, site, chapter);
        NovelChapter saved = result.chapter();
        if (result.created() && chapter.getChapterNo() != null && chapter.getChapterNo() > 0) {
            saved.setSequenceNo(chapter.getChapterNo());
        }
        target.setLastCrawledAt(LocalDateTime.now());
        novelWordCountService.recalc(articleId);
        recordChapterCrawlHistory(request, target, saved);
        publishChapterReaderEvent(articleId, target.getSiteCode(), target.getSourceId(),
                saved.getMergedIntoId() == null ? saved.getId() : saved.getMergedIntoId());
        return new SavedChapter(saved, result.created());
    }

    private boolean sameBody(NovelChapter existing, NovelChapterSaveRequest incoming) {
        if (!hasChapterContent(existing) || existing.getMergedIntoId() != null) return false;
        if (notBlank(existing.getContentHash()) && existing.getContentHash().equals(incoming.getContentHash())) return true;
        String text = incoming.getContentText();
        if (!notBlank(text)) return false;
        String stored = contentReadService.readChapterText(existing);
        return notBlank(stored) && WHITESPACE.matcher(stored).replaceAll("").equals(WHITESPACE.matcher(text).replaceAll(""));
    }

    private record UpsertedChapter(NovelChapter chapter, boolean created) {
    }

    // 兼容仍将 xRestrict 换算成 100% 的旧 worker，跨站补章以章节来源为准。
    private Double chapterPornRate(String siteCode, NovelChapterSaveRequest request) {
        String source = blankToNull(request.getSourceSite());
        return "pixiv".equalsIgnoreCase(source == null ? siteCode : source) ? null : request.getPornRate();
    }

    private UpsertedChapter upsertChapter(Long articleId, String siteCode, NovelChapterSaveRequest request) {
        String sourceId = blankToNull(request.getSourceId());
        NovelChapter chapter = sourceId == null
                ? new NovelChapter()
                : chapterRepository.findByArticleIdAndSourceId(articleId, sourceId).orElseGet(NovelChapter::new);
        // id 为空 = 新插入（orElseGet 新建），否则是 upsert 更新（需求 #5 的 created）
        boolean created = chapter.getId() == null;
        chapter.setArticleId(articleId);
        chapter.setSourceId(sourceId);
        boolean wasSplit = "collection".equals(chapter.getChapterRole()) && chapter.getMergedIntoId() != null;
        applyChapterSourceIdentity(chapter, articleId, siteCode, request);
        if (wasSplit) chapter.setChapterRole("collection");
        chapter.setChapterNo(request.getChapterNo());
        chapter.setTitle(request.getTitle().trim());
        chapter.setVolumeSourceId(blankToNull(request.getVolumeSourceId()));
        chapter.setVolumeNo(request.getVolumeNo());
        chapter.setVolumeTitle(blankToNull(request.getVolumeTitle()));
        chapter.setContentHash(blankToNull(request.getContentHash()));
        chapter.setSourceUrl(blankToNull(request.getSourceUrl()));
        chapter.setPornRate(chapterPornRate(siteCode, request));
        if (isComicChapter(request)) {
            applyComicChapter(chapter, articleId, request);
            NovelChapter savedComic = chapterRepository.save(chapter);
            return new UpsertedChapter(savedComic, created);
        }
        chapter.setWordCount(contentWriteService.wordCount(request.getContentText()));
        chapter.setContentBytes(contentWriteService.contentBytes(
                request.getContentText(),
                request.getContentHtml(),
                request.getContentMarkdown()));
        applyChapterBodyFields(chapter, request);
        applyIllustrations(chapter, request, siteCode);
        NovelChapter saved = chapterRepository.save(chapter);
        saveChapterBody(saved, request);
        if (sharedSite(normalizeSiteCode(siteCode)) && (saved.getMergedIntoId() == null || wasSplit)) {
            collectionSplitter.splitIncoming(saved, request.getContentText());
        }
        return new UpsertedChapter(saved, created);
    }

    /** 漫画章节：图片上传对象存储，PG 只写 object key；正文文本字段保持空。 */
    private void applyComicChapter(NovelChapter chapter, Long articleId, NovelChapterSaveRequest request) {
        chapter.setContentType(NovelArticle.CONTENT_COMIC);
        chapter.setContentText(null);
        chapter.setContentHtml(null);
        chapter.setContentMarkdown(null);
        chapter.setContentHash(null);
        chapter.setWordCount(0L);
        chapter.setContentBytes(0L);
        chapter.setContentState("READY");
        List<ImageObjectKey> keys = new ArrayList<>();
        List<NovelChapterImagePayload> images = request.getImages() == null ? List.of() : request.getImages();
        int order = 0;
        for (NovelChapterImagePayload image : images) {
            order++;
            byte[] bytes;
            try {
                bytes = Base64.getMimeDecoder().decode(image.getBase64() == null ? "" : image.getBase64());
            } catch (Exception e) {
                log.warn("漫画图片 base64 解码失败 chapter={} order={}: {}", request.getSourceId(), order, e.getMessage());
                continue;
            }
            if (bytes.length == 0) continue;
            String mime = image.getMime() == null || image.getMime().isBlank() ? "image/webp" : image.getMime();
            ImageObjectKey key = mediaObjectResolver.store(bytes, mime, "comic-chapter",
                    articleId + "-" + blankToNull(request.getSourceId()), extensionOf(mime),
                    image.getSourceUrl(), image.getOrder() == null ? order : image.getOrder());
            keys.add(key);
        }
        chapter.setImageObjectKeys(mediaObjectResolver.writeKeys(keys));
        if (keys.isEmpty()) {
            chapter.setContentState("PENDING");
        }
    }

    private boolean isComicChapter(NovelChapterSaveRequest request) {
        return request != null && "comic".equalsIgnoreCase(blankToNull(request.getContentType()));
    }

    private void applyIllustrations(NovelChapter chapter, NovelChapterSaveRequest request, String site) {
        String source = notBlank(request.getSourceSite()) ? request.getSourceSite() : site;
        if (!sharedSite(normalizeSiteCode(source)) || !notBlank(request.getContentText())) return;
        if (request.getImages() != null && !request.getImages().isEmpty()) {
            chapter.setImageObjectKeys(illustrations.storeIllustrations(chapter, request.getContentText(), request.getImages()));
        } else if (NovelIllustrationService.markerCount(request.getContentText()) == 0) {
            chapter.setImageObjectKeys(null);
        }
    }

    public List<Long> missingIllustrations(Long articleId) {
        NovelArticle article = articleRepository.findById(articleId)
                .orElseThrow(() -> new BusinessException("小说不存在"));
        String site = normalizeSiteCode(article.getSiteCode());
        return sharedSite(site) && !"comic".equalsIgnoreCase(article.getContentType())
                ? chapterRepository.findMissingIllustrations(articleId, site) : List.of();
    }

    public void restoreIllustrations(Long articleId, Long chapterId, Long accountId) {
        NovelArticle article = articleRepository.findById(articleId)
                .orElseThrow(() -> new BusinessException("小说不存在"));
        NovelChapter chapter = chapterRepository.findById(chapterId)
                .orElseThrow(() -> new BusinessException("章节不存在"));
        if (!articleId.equals(chapter.getArticleId())) throw new BusinessException("章节不属于该小说");
        illustrations.restore(article, chapter, accountId);
    }

    static String extensionOf(String mime) {
        String value = mime == null ? "" : mime.toLowerCase();
        if (value.contains("png")) return "png";
        if (value.contains("webp")) return "webp";
        if (value.contains("gif")) return "gif";
        if (value.contains("svg")) return "svg";
        if (value.contains("bmp")) return "bmp";
        return "jpg";
    }

    private void applyChapterBodyFields(NovelChapter chapter, NovelChapterSaveRequest request) {
        // content_state 必须跟「有没有正文」保持一致：READY = 有正文（含拆分到 segment 的情况），
        // PENDING = 只有目录壳。阅读页的「未缓存」角标直接读这个字段，写正文却不改状态会误报未缓存。
        boolean hasBody = hasContent(request.getContentText(), request.getContentHtml(),
                request.getContentMarkdown());
        if (contentWriteService.shouldSplitChapter(
                request.getContentText(),
                request.getContentHtml(),
                request.getContentMarkdown())) {
            chapter.setContentText(null);
            chapter.setContentHtml(null);
            chapter.setContentMarkdown(null);
            chapter.setContentState(hasBody ? "READY" : "PENDING");
            return;
        }
        chapter.setContentText(blankToNull(request.getContentText()));
        chapter.setContentHtml(blankToNull(request.getContentHtml()));
        chapter.setContentMarkdown(blankToNull(request.getContentMarkdown()));
        if (hasBody || chapter.getAudioUrl() != null || chapter.getImageObjectKeys() != null) {
            chapter.setContentState("READY");
        } else if (chapter.getContentState() == null || chapter.getContentState().isBlank()) {
            chapter.setContentState("PENDING");
        }
    }

    private static boolean hasContent(String text, String html, String markdown) {
        return (text != null && !text.isBlank())
                || (html != null && !html.isBlank())
                || (markdown != null && !markdown.isBlank());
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
                latestChapter = toChapterSummary(latestList.get(0));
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
                .pornRate(article.getPornRate())
                .fetchMode(article.getFetchMode())
                .catalogFetchedAt(article.getCatalogFetchedAt())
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
                .pornRate(article.getPornRate())
                .tags(tags)
                .latestChapter(latestChapter)
                .favorite(favorite != null)
                .favoritedAt(favorite != null ? favorite.getFavoritedAt() : null)
                .firstSeenAt(article.getFirstSeenAt())
                .lastCrawledAt(article.getLastCrawledAt())
                .contentType(article.getContentType() == null ? NovelArticle.CONTENT_NOVEL : article.getContentType())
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
                .sourceSite(chapter.getSourceSite())
                .chapterNo(chapter.getChapterNo())
                .title(chapter.getTitle())
                .contentText(chapter.getContentText())
                .contentHtml(chapter.getContentHtml())
                .contentMarkdown(chapter.getContentMarkdown())
                .contentHash(chapter.getContentHash())
                .sourceUrl(chapter.getSourceUrl())
                .wordCount(chapter.getWordCount())
                .contentBytes(chapter.getContentBytes())
                .pornRate(chapter.getPornRate())
                .audioUrl(chapter.getAudioUrl())
                // content_html 可能已迁移清空：图片统一按 object key 解析，阅读页据此出图
                .images(mediaObjectResolver.resolveChapterImages(
                        mediaObjectResolver.parseKeys(chapter.getImageObjectKeys()),
                        chapter.getContentHtml(), "/api/media/object?key="))
                .fallback(chapter.getFallback())
                .contentState(chapter.getContentState())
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
                .map(this::toChapterSummary)
                .collect(Collectors.toMap(
                        NovelChapterSummaryDTO::getArticleId,
                        Function.identity(),
                        (first, second) -> first
                ));
    }

    private NovelChapterSummaryDTO toChapterSummary(NovelChapterRepository.LatestChapterView view) {
        return new NovelChapterSummaryDTO(
                view.getId(),
                view.getArticleId(),
                view.getSourceId(),
                view.getChapterNo(),
                view.getTitle(),
                view.getContentHash(),
                view.getSourceUrl(),
                view.getPornRate(),
                view.getContentState(),
                null,
                // 「最近一章」视图不带分卷字段（V41）：目录列表走 findSummaries*，那里才有
                null,
                null,
                null);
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

    /** 封面全量入库：有对象存储时只写 object key，避免 base64 回灌 PG；否则退回 base64。 */
    private void saveCoverBase64(NovelArticle article, NovelArticleSaveRequest request) {
        String base64 = request.getCoverBase64();
        if (base64 == null || base64.isBlank()) {
            return;
        }
        try {
            String pureBase64 = base64;
            if (base64.startsWith("data:")) {
                int commaIdx = base64.indexOf(',');
                if (commaIdx > 0) {
                    pureBase64 = base64.substring(commaIdx + 1);
                }
            }
            byte[] decoded = java.util.Base64.getDecoder().decode(pureBase64);
            String mime = blankToNull(request.getCoverMimeType());
            String hash = blankToNull(request.getCoverHash());
            if (mediaObjectResolver.storageEnabled()) {
                String ownerId = article.getSiteCode() + "-" + article.getSourceId();
                ImageObjectKey stored = mediaObjectResolver.store(decoded,
                        mime == null ? "image/jpeg" : mime, "novel-cover", ownerId,
                        coverExtension(mime, article.getCoverUrl()), article.getCoverUrl(), 1);
                if (stored.objectKey() != null && !stored.objectKey().isBlank()) {
                    article.setCoverObjectKey(stored.objectKey());
                    article.setCoverMimeType(mime);
                    article.setCoverSizeBytes((long) decoded.length);
                    article.setCoverHash(hash);
                    article.setCoverBase64(null);
                    return;
                }
                log.warn("封面上传对象存储失败，退回 base64 articleId={} sourceId={} resolver={}",
                        article.getId(), article.getSourceId(), stored.resolver());
            }
            article.setCoverBase64(base64);
            article.setCoverMimeType(mime);
            article.setCoverSizeBytes((long) decoded.length);
            article.setCoverHash(hash);
        } catch (IllegalArgumentException e) {
            log.warn("封面 base64 解码失败，跳过保存: articleId={}, error={}",
                    article.getId(), e.getMessage());
        }
    }

    private static String coverExtension(String mime, String url) {
        String lower = mime == null ? "" : mime.toLowerCase();
        if (lower.contains("webp")) return "webp";
        if (lower.contains("png")) return "png";
        if (lower.contains("gif")) return "gif";
        if (lower.contains("avif")) return "avif";
        if (lower.contains("bmp")) return "bmp";
        if (url != null) {
            String path = url.split("\\?")[0].toLowerCase();
            if (path.endsWith(".webp")) return "webp";
            if (path.endsWith(".png")) return "png";
            if (path.endsWith(".gif")) return "gif";
            if (path.endsWith(".avif")) return "avif";
        }
        return "jpg";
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

    /** 书库内容类型筛选：只认 novel / comic，其余（含空）表示不过滤。 */
    private static String normalizeContentTypeFilter(String contentType) {
        if (contentType == null || contentType.isBlank()) {
            return null;
        }
        String normalized = contentType.trim().toLowerCase();
        if ("comic".equals(normalized)) {
            return NovelArticle.CONTENT_COMIC;
        }
        return "novel".equals(normalized) ? NovelArticle.CONTENT_NOVEL : null;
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
                .siteCode(normalizeSiteCode(request.getArticle().getSiteCode()))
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
