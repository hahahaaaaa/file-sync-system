package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.synccloud.filesync.client.UaaReadWorkerClient;
import com.synccloud.filesync.dto.UaaBookItemDTO;
import com.synccloud.filesync.dto.UaaBookMetaDTO;
import com.synccloud.filesync.dto.UaaBookSearchResultDTO;
import com.synccloud.filesync.dto.UaaCatalogResultDTO;
import com.synccloud.filesync.dto.UaaWorkerCatalog;
import com.synccloud.filesync.dto.UaaWorkerChapterContent;
import com.synccloud.filesync.dto.UaaWorkerIntro;
import com.synccloud.filesync.entity.NovelArticle;
import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.exception.UaaReadException;
import com.synccloud.filesync.repository.NovelArticleRepository;
import com.synccloud.filesync.repository.NovelChapterRepository;
import com.synccloud.filesync.repository.NovelContentSegmentRepository;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.util.HtmlUtils;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * UAA 在线阅读按需入库：目录落库、单章正文按需补全。
 * <p>
 * 设计见 md/UAA在线阅读按需入库方案.md：
 * 只增不删（§5.2）、复用内容写入规则（§5.3）、字数据取"库内已入库字数"（§5.3.1）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UaaReadService {
    public static final String SITE_CODE = "uaa";
    public static final String FETCH_MODE_LAZY = "LAZY";
    public static final String FETCH_MODE_CRAWL = "CRAWL";
    public static final String STATE_READY = "READY";
    public static final String STATE_PENDING = "PENDING";
    public static final String ERR_CHAPTER_FETCHING = "UAA_CHAPTER_FETCHING";

    private static final String UAA_INTRO_URL = "https://www.uaa.com/novel/intro?id=";
    private static final String UAA_CHAPTER_URL = "https://www.uaa.com/novel/chapter?id=";
    /** 小于这个字节数的封面基本是 UAA 的纯黑占位图（实测 1974 字节）。 */
    private static final long MIN_COVER_BYTES = 8000L;

    private final NovelArticleRepository articleRepository;
    private final NovelChapterRepository chapterRepository;
    private final NovelContentSegmentRepository segmentRepository;
    private final NovelContentWriteService contentWriteService;
    private final UaaReadWorkerClient workerClient;
    private final UaaChapterFetchLock chapterLock;
    private final ObjectMapper crawlerObjectMapper;
    private final TransactionTemplate transactionTemplate;
    private final NovelIllustrationService illustrations;
    private final org.springframework.beans.factory.ObjectProvider<ComicService> comics;

    /** intro 结果缓存：在线书架翻页/重复搜索不再重复打 UAA。 */
    private final Cache<String, UaaBookMetaDTO> introCache = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(30))
            .maximumSize(5000)
            .build();

    /** 富化并发度：一页 20 本、3 路并发，避免把 UAA 打急。 */
    private final ExecutorService enrichPool = Executors.newFixedThreadPool(3, runnable -> {
        Thread thread = new Thread(runnable, "uaa-intro-enrich");
        thread.setDaemon(true);
        return thread;
    });

    /** 封面可用性缓存（UAA 占位图判定），6 小时。 */
    private final Cache<String, Boolean> coverUsableCache = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofHours(6))
            .maximumSize(20000)
            .build();

    private final HttpClient coverHttpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    @PreDestroy
    public void shutdown() {
        enrichPool.shutdownNow();
    }

    /** 在线书架搜索（结果会标注是否已入库，已入库的书直接带库里的封面与肉量）。 */
    public UaaBookSearchResultDTO search(String keyword, int page, int size, Long accountId) {
        int safePage = Math.max(1, page);
        int safeSize = Math.min(Math.max(1, size), 50);
        UaaBookSearchResultDTO result = workerClient.search(keyword, safePage, safeSize, accountId);
        List<UaaBookItemDTO> items = result.getItems() == null ? List.of() : result.getItems();
        List<String> novelIds = items.stream()
                .map(UaaBookItemDTO::getNovelId)
                .filter(this::notBlank)
                .distinct()
                .toList();
        if (!novelIds.isEmpty()) {
            Map<String, NovelArticle> existing = articleRepository
                    .findBySiteCodeAndSourceIdIn(SITE_CODE, novelIds).stream()
                    .collect(Collectors.toMap(NovelArticle::getSourceId, Function.identity(), (a, b) -> a));
            for (UaaBookItemDTO item : items) {
                NovelArticle article = existing.get(item.getNovelId());
                if (article == null) {
                    continue;
                }
                item.setArticleId(article.getId());
                item.setFetchMode(article.getFetchMode());
                // 库里的值来自采集时的 intro，封面是 cdn.uameta.ai，肉量是真实值
                if (notBlank(article.getCoverUrl())) {
                    item.setCoverUrl(article.getCoverUrl());
                }
                if (article.getPornRate() != null) {
                    item.setPornRate(article.getPornRate());
                }
            }
        }
        result.setItems(items);
        return result;
    }

    /**
     * 批量富化封面与肉量（在线书架图标卡片用）。
     * 列表接口的 cover 指向被 Cloudflare 挡住的 www.uaa.com、pornRate 恒为 0，
     * 只有 intro 有真实值；因此对不在库里的书按页补拉一次，结果缓存 30 分钟。
     */
    public List<UaaBookMetaDTO> enrich(List<String> novelIds, Long accountId) {
        if (novelIds == null || novelIds.isEmpty()) {
            return List.of();
        }
        List<String> ids = novelIds.stream()
                .filter(this::notBlank)
                .map(String::strip)
                .distinct()
                .limit(20)
                .toList();
        if (ids.isEmpty()) {
            return List.of();
        }

        Map<String, NovelArticle> existing = articleRepository
                .findBySiteCodeAndSourceIdIn(SITE_CODE, ids).stream()
                .collect(Collectors.toMap(NovelArticle::getSourceId, Function.identity(), (a, b) -> a));

        List<UaaBookMetaDTO> result = new ArrayList<>();
        List<Future<UaaBookMetaDTO>> futures = new ArrayList<>();
        long deadline = System.currentTimeMillis() + 8000L;
        for (String id : ids) {
            UaaBookMetaDTO cached = introCache.getIfPresent(id);
            if (cached != null) {
                result.add(cached);
                continue;
            }
            NovelArticle article = existing.get(id);
            if (article != null) {
                futures.add(enrichPool.submit(() -> metaFromArticle(id, article)));
                continue;
            }
            futures.add(enrichPool.submit(() -> fetchIntroMeta(id, accountId)));
        }
        for (Future<UaaBookMetaDTO> future : futures) {
            long remaining = deadline - System.currentTimeMillis();
            if (remaining <= 0) {
                future.cancel(true);
                continue;
            }
            try {
                UaaBookMetaDTO meta = future.get(remaining, TimeUnit.MILLISECONDS);
                if (meta != null) {
                    introCache.put(meta.getNovelId(), meta);
                    result.add(meta);
                }
            } catch (Exception e) {
                future.cancel(true);
                log.debug("UAA 书架富化失败: {}", e.getMessage());
            }
        }
        return result;
    }

    private UaaBookMetaDTO metaFromArticle(String novelId, NovelArticle article) {
        return UaaBookMetaDTO.builder()
                .novelId(novelId)
                .title(article.getTitle())
                .pornRate(article.getPornRate())
                .coverUrl(usableCover(article.getCoverUrl()))
                .build();
    }

    private UaaBookMetaDTO fetchIntroMeta(String novelId, Long accountId) {
        try {
            UaaWorkerIntro intro = workerClient.intro(novelId, accountId);
            return UaaBookMetaDTO.builder()
                    .novelId(novelId)
                    .title(intro.getTitle())
                    .pornRate(intro.getPornRate())
                    .coverUrl(usableCover(intro.getCoverUrl()))
                    .build();
        } catch (UaaReadException e) {
            log.debug("UAA intro 富化失败 novelId={} err={}", novelId, e.getMessage());
            return null;
        }
    }

    /**
     * UAA 对没有封面的书会在 CDN 上放一张 186x275 近全黑的占位图（实测 1974 字节，
     * 多本书共用同一张），直接显示就是"纯黑封面"。这里用 HEAD 看 content-length，
     * 判为占位就不返回 URL，前端会回落到渐变占位块；探测失败时不误杀。
     */
    private String usableCover(String coverUrl) {
        if (!notBlank(coverUrl)) {
            return null;
        }
        String url = coverUrl.strip();
        Boolean cached = coverUsableCache.getIfPresent(url);
        if (cached != null) {
            return cached ? url : null;
        }
        boolean usable = probeCover(url);
        coverUsableCache.put(url, usable);
        return usable ? url : null;
    }

    private boolean probeCover(String url) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .method("HEAD", HttpRequest.BodyPublishers.noBody())
                    .timeout(Duration.ofSeconds(3))
                    .header("User-Agent", "Mozilla/5.0")
                    .build();
            HttpResponse<Void> response = coverHttpClient.send(request, HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() / 100 != 2) {
                return false;
            }
            long length = response.headers().firstValueAsLong("content-length").orElse(-1L);
            return length < 0 || length >= MIN_COVER_BYTES;
        } catch (Exception e) {
            log.debug("探测封面失败 url={} err={}", url, e.getMessage());
            return true;
        }
    }

    /** 拉目录并落库：书 + 章节壳（只增不删、绝不覆盖已有正文）。 */
    @Transactional
    public UaaCatalogResultDTO saveCatalog(String novelId, Long accountId) {
        if (!notBlank(novelId)) {
            throw new BusinessException("novelId 不能为空");
        }
        return doSaveCatalog(novelId.strip(), accountId);
    }

    /** 自动刷新冷却：目录 10 分钟内刚拉过就直接用缓存，避免「打开阅读器」就触发一次登录。 */
    private static final java.time.Duration CATALOG_AUTO_COOLDOWN = java.time.Duration.ofMinutes(10);

    /**
     * 打开阅读器时刷新目录（在线阅读是「实时目录」语义）。
     *
     * <p>两种入口：</p>
     * <ul>
     *   <li>{@code force=false}（打开阅读器自动触发）：10 分钟内拉过就直接返回缓存，不登录 UAA；
     *       目录抓取依赖 UAA 登录，遇到网络抖动会拖慢整页加载，所以自动路径必须便宜；</li>
     *   <li>{@code force=true}（用户点「刷新目录」）：无条件去拉。</li>
     * </ul>
     */
    @Transactional
    public UaaCatalogResultDTO refreshCatalog(Long articleId, Long accountId, boolean force) {
        NovelArticle article = articleRepository.findById(articleId)
                .orElseThrow(() -> new BusinessException("小说不存在: " + articleId));
        if (!SITE_CODE.equalsIgnoreCase(article.getSiteCode()) || !notBlank(article.getSourceId())) {
            throw new BusinessException("该小说不是 UAA 在线阅读书目");
        }
        // 漫画目录由漫画采集写入（图片 + image_object_keys），UAA 文本目录对它没有意义：
        // 打开阅读器自动刷新只会白打一次需要登录账号的接口（额度用尽时还会刷 409 日志）。
        if (isComic(article)) {
            return UaaCatalogResultDTO.builder()
                    .articleId(articleId)
                    .novelId(article.getSourceId())
                    .title(article.getTitle())
                    .isNew(false)
                    .fetchMode(article.getFetchMode())
                    .chapterCount(chapterRepository.countByArticleId(articleId))
                    .createdChapters(0)
                    .updatedChapters(0)
                    .catalogFetchedAt(article.getCatalogFetchedAt())
                    .build();
        }
        LocalDateTime fetchedAt = article.getCatalogFetchedAt();
        LocalDateTime threshold = LocalDateTime.now().minus(force ? java.time.Duration.ofSeconds(10) : CATALOG_AUTO_COOLDOWN);
        if (fetchedAt != null && fetchedAt.isAfter(threshold)) {
            return UaaCatalogResultDTO.builder()
                    .articleId(articleId)
                    .novelId(article.getSourceId())
                    .title(article.getTitle())
                    .isNew(false)
                    .fetchMode(article.getFetchMode())
                    .chapterCount(chapterRepository.countByArticleId(articleId))
                    .createdChapters(0)
                    .updatedChapters(0)
                    .catalogFetchedAt(fetchedAt)
                    .build();
        }
        return doSaveCatalog(article.getSourceId(), accountId);
    }

    private UaaCatalogResultDTO doSaveCatalog(String sourceId, Long accountId) {
        UaaWorkerCatalog catalog = workerClient.catalog(sourceId, accountId);
        LocalDateTime now = LocalDateTime.now();

        NovelArticle article = articleRepository.findBySiteCodeAndSourceId(SITE_CODE, sourceId).orElse(null);
        boolean isNew = article == null;
        if (isComic(article)) {
            throw new BusinessException("该 UAA 来源 ID 已属于漫画，已停止写入小说");
        }
        if (isNew) {
            article = new NovelArticle();
            article.setSiteCode(SITE_CODE);
            article.setSourceId(sourceId);
            article.setFetchMode(FETCH_MODE_LAZY);
        }
        // 已存在的书（例如原本是 CRAWL 模式）只补元数据，不改 fetch_mode、不动 word_count
        if (!notBlank(article.getSourceUrl())) {
            article.setSourceUrl(UAA_INTRO_URL + sourceId);
        }
        article.setTitle(notBlank(catalog.getTitle()) ? catalog.getTitle().strip() : "UAA 小说 " + sourceId);
        if (notBlank(catalog.getAuthor())) {
            article.setAuthor(catalog.getAuthor().strip());
        }
        if (notBlank(catalog.getIntro())) {
            article.setIntro(catalog.getIntro());
        }
        if (notBlank(catalog.getCategory())) {
            article.setCategory(catalog.getCategory().strip());
        }
        // 纯黑占位图不落库，避免小说库/书架上出现黑封面
        String cover = usableCover(catalog.getCoverUrl());
        if (notBlank(cover)) {
            article.setCoverUrl(cover);
        }
        if (notBlank(catalog.getStatus())) {
            article.setStatus(catalog.getStatus().strip());
        }
        if (catalog.getPornRate() != null) {
            article.setPornRate(catalog.getPornRate());
        }
        article.setCatalogFetchedAt(now);
        article.setMetadataJson(mergeCatalogMetadata(article.getMetadataJson(), catalog));
        article = articleRepository.save(article);

        List<UaaWorkerCatalog.Chapter> catalogChapters = catalog.getChapters() == null ? List.of() : catalog.getChapters();
        List<String> sourceIds = catalogChapters.stream()
                .map(UaaWorkerCatalog.Chapter::getChapterId)
                .filter(this::notBlank)
                .map(String::strip)
                .toList();
        Map<String, NovelChapter> existingBySourceId = sourceIds.isEmpty()
                ? Map.of()
                : chapterRepository.findByArticleIdAndSourceIdIn(article.getId(), sourceIds).stream()
                        .collect(Collectors.toMap(NovelChapter::getSourceId, Function.identity(), (a, b) -> a));

        int created = 0;
        int updated = 0;
        int index = 0;
        Set<String> seen = new LinkedHashSet<>();
        for (UaaWorkerCatalog.Chapter item : catalogChapters) {
            index++;
            if (item == null || !notBlank(item.getChapterId())) {
                continue;
            }
            String chapterSourceId = item.getChapterId().strip();
            if (!seen.add(chapterSourceId)) {
                continue;
            }
            Integer chapterNo = item.getChapterNo() == null || item.getChapterNo() <= 0 ? index : item.getChapterNo();
            String title = notBlank(item.getTitle()) ? item.getTitle().strip() : "第 " + chapterNo + " 章";
            NovelChapter chapter = existingBySourceId.get(chapterSourceId);
            if (chapter == null) {
                chapterRepository.save(NovelChapter.builder()
                        .articleId(article.getId())
                        .sourceId(chapterSourceId)
                        .chapterNo(chapterNo)
                        .title(title)
                        .sourceUrl(UAA_CHAPTER_URL + chapterSourceId)
                        .contentState(STATE_PENDING)
                        .build());
                created++;
                continue;
            }
            // 已存在的章节：只同步目录元数据，正文与 content_state 一律不动
            boolean changed = false;
            if (!title.equals(chapter.getTitle())) {
                chapter.setTitle(title);
                changed = true;
            }
            if (!Objects.equals(chapterNo, chapter.getChapterNo())) {
                chapter.setChapterNo(chapterNo);
                changed = true;
            }
            if (!changed) {
                continue;
            }
            chapterRepository.save(chapter);
            updated++;
        }

        return UaaCatalogResultDTO.builder()
                .articleId(article.getId())
                .novelId(sourceId)
                .title(article.getTitle())
                .isNew(isNew)
                .fetchMode(article.getFetchMode())
                .chapterCount(catalogChapters.size())
                .createdChapters(created)
                .updatedChapters(updated)
                .catalogFetchedAt(now)
                .build();
    }

    /**
     * 是否需要按需拉取：UAA 站点 + 章节有 sourceId + 本地无正文。
     * 不再要求 fetch_mode='LAZY'：CRAWL 书在 UAA 上更新后由目录刷新补出的
     * PENDING 壳也要能点开即读（否则会出现"有章节但打不开"）。
     */
    public boolean needsFetch(NovelArticle article, NovelChapter chapter) {
        if (article == null || chapter == null) {
            return false;
        }
        if (!SITE_CODE.equalsIgnoreCase(article.getSiteCode())) {
            return false;
        }
        if (!notBlank(article.getSourceId()) || !notBlank(chapter.getSourceId())) {
            return false;
        }
        // 只有明确标记的漫画目录壳才按需下载，兼容历史采集记录。
        if (isComic(article) || isComic(chapter)) {
            return isComic(article) && isComic(chapter) && STATE_PENDING.equals(chapter.getContentState())
                    && !hasContent(chapter);
        }
        return !hasContent(chapter);

    }

    /** 漫画（content_type=comic）：正文为图片，不走 UAA 文本正文链路。 */
    private static boolean isComic(NovelArticle article) {
        return article != null && "comic".equalsIgnoreCase(article.getContentType());
    }

    private static boolean isComic(NovelChapter chapter) {
        return chapter != null && "comic".equalsIgnoreCase(chapter.getContentType());
    }

    /** 正文是否存在：text/html 非空、正文落在分段表（>2MB 章节），或图片已落对象存储（漫画/插图）。 */
    public boolean hasContent(NovelChapter chapter) {
        if (chapter == null) {
            return false;
        }
        if (notBlank(chapter.getContentText()) || notBlank(chapter.getContentHtml())) {
            return true;
        }
        if (notBlank(chapter.getImageObjectKeys())) {
            return true;
        }
        return chapter.getId() != null && segmentRepository.existsByChapterId(chapter.getId());
    }

    /** 按需拉取单章并落库；并发点开时只让一个请求真正打 worker。 */
    public NovelChapter fillChapter(NovelArticle article, NovelChapter chapter, Long accountId) {
        if (!needsFetch(article, chapter)) {
            return chapter;
        }
        String token = chapterLock.tryLock(chapter.getId());
        if (token == null) {
            NovelChapter waited = waitForContent(chapter.getId());
            if (waited != null) {
                return waited;
            }
            throw new UaaReadException("正在获取该章节，请稍后重试", ERR_CHAPTER_FETCHING);
        }
        try {
            NovelChapter fresh = chapterRepository.findById(chapter.getId()).orElse(chapter);
            if (!needsFetch(article, fresh)) {
                return fresh;
            }
            // 网络请求放在事务外，避免长时间占用数据库连接
            if (isComic(article)) {
                return comics.getObject().fillChapter(article, fresh, accountId);
            }
            UaaWorkerChapterContent content = workerClient.chapter(article.getSourceId(), fresh.getSourceId(), accountId);
            return transactionTemplate.execute(status -> applyChapterContent(article.getId(), fresh, content));
        } finally {
            chapterLock.unlock(chapter.getId(), token);
        }
    }

    private NovelChapter waitForContent(Long chapterId) {
        long deadline = System.currentTimeMillis() + chapterLock.waitMillis();
        while (System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(200L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
            NovelChapter current = chapterRepository.findById(chapterId).orElse(null);
            if (current != null && hasContent(current)) {
                return current;
            }
        }
        return null;
    }


    private NovelChapter applyChapterContent(Long articleId, NovelChapter chapter, UaaWorkerChapterContent content) {
        List<String> lines = content.getLines() == null ? List.of() : content.getLines().stream()
                .map(line -> line == null ? "" : line.strip())
                .filter(line -> !line.isEmpty())
                .toList();
        if (lines.isEmpty()) {
            throw new UaaReadException("在线正文为空，该账户可能额度不足", UaaReadWorkerClient.ERR_PLACEHOLDER);
        }
        String text = String.join("\n\n", lines);
        String html = lines.stream()
                .map(line -> "<p>" + HtmlUtils.htmlEscape(line) + "</p>")
                .collect(Collectors.joining("\n"));
        Long words = contentWriteService.wordCount(text);
        boolean split = contentWriteService.shouldSplitChapter(text, html, text);

        chapter.setImageObjectKeys(illustrations.storeIllustrations(chapter, text, content.getImages()));
        chapter.setContentText(split ? null : text);
        chapter.setContentHtml(split ? null : html);
        chapter.setContentMarkdown(split ? null : text);
        chapter.setContentHash(contentWriteService.contentHash(text));
        chapter.setWordCount(words);
        chapter.setContentBytes(contentWriteService.contentBytes(text, html, text));
        chapter.setContentState(STATE_READY);
        if (content.getPornRate() != null) {
            chapter.setPornRate(content.getPornRate());
        }
        if (!notBlank(chapter.getTitle()) && notBlank(content.getTitle())) {
            chapter.setTitle(content.getTitle().strip());
        }
        NovelChapter saved = chapterRepository.save(chapter);

        if (split) {
            contentWriteService.replaceChapterSegments(saved.getArticleId(), saved.getId(),
                    saved.getTitle(), text, html, text);
        } else {
            contentWriteService.clearChapterSegments(saved.getId());
        }

        // word_count 口径：库内已入库正文字数（§5.3.1），可由 SUM(chapter.word_count) 重建。
        // 用原子自增而不是 merge 整个实体，避免两章并发阅读时互相覆盖。
        if (words != null && words > 0) {
            articleRepository.incrementWordCount(articleId, words);
        }
        log.info("UAA 按需入库章节成功 articleId={} chapterId={} words={}", articleId, saved.getId(), words);
        return saved;
    }

    private String mergeCatalogMetadata(String metadataJson, UaaWorkerCatalog catalog) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        if (notBlank(metadataJson)) {
            try {
                Object parsed = crawlerObjectMapper.readValue(metadataJson, Object.class);
                if (parsed instanceof Map<?, ?> map) {
                    map.forEach((key, value) -> metadata.put(String.valueOf(key), value));
                }
            } catch (Exception e) {
                log.debug("解析小说 metadata 失败，改为覆盖写: {}", e.getMessage());
            }
        }
        metadata.put("uaaFetchMode", FETCH_MODE_LAZY);
        if (catalog.getDeclaredWordCount() != null && catalog.getDeclaredWordCount() > 0) {
            metadata.put("uaaDeclaredWordCount", catalog.getDeclaredWordCount());
        }
        try {
            return crawlerObjectMapper.writeValueAsString(metadata);
        } catch (Exception e) {
            log.warn("序列化小说 metadata 失败: {}", e.getMessage());
            return metadataJson;
        }
    }

    private boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }
}
