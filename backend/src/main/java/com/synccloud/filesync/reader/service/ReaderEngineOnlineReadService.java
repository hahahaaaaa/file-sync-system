package com.synccloud.filesync.reader.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.entity.NovelArticle;
import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.reader.dto.BookInfo;
import com.synccloud.filesync.reader.dto.ChapterContent;
import com.synccloud.filesync.reader.dto.ChapterRef;
import com.synccloud.filesync.reader.dto.SearchItem;
import com.synccloud.filesync.reader.spi.BookSourceRecord;
import com.synccloud.filesync.reader.spi.BookSourceStore;
import com.synccloud.filesync.reader.spi.ReaderCacheStore;
import com.synccloud.filesync.service.CrawlerReadProxyProvider;
import io.legado.app.bridge.ReaderEngineFacade;
import io.legado.app.bridge.WebViewRequiredException;
import io.legado.app.help.EngineTimeoutException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiFunction;

/**
 * G15/G16/G25/G32: reader 规则引擎的在线阅读实现。
 *
 * A3 职责分区：只有 siteCode=rule 且 enabled=true 的书源书走这里；
 * UAA / sis001 / Pixiv 链路完全不经过本类。
 * A16/A17：阅读主流程仍是一次普通 GET /novels/{id}/chapters/{chapterId}，
 * 浏览器回退由适配层吞掉，前端只看到 fallback=browser 标记。
 */
@Slf4j
@Service
public class ReaderEngineOnlineReadService implements OnlineReadService {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    private static final String SITE_CODE_RULE = "rule";

    private final BookSourceStore store;
    private final ReaderCacheStore cache;
    private final BrowserFallbackClient browser;
    private final ReaderEngineMetrics metrics;
    private final ReaderSourceRateLimiter limiter;
    private final ExecutorService executor;
    private final CrawlerReadProxyProvider readProxyProvider;

    public ReaderEngineOnlineReadService(BookSourceStore store,
                                         ReaderCacheStore cache,
                                         BrowserFallbackClient browser,
                                         ReaderEngineMetrics metrics,
                                         ReaderSourceRateLimiter limiter,
                                         @Qualifier("readerEngineExecutor") ExecutorService executor,
                                         CrawlerReadProxyProvider readProxyProvider) {
        this.store = store;
        this.cache = cache;
        this.browser = browser;
        this.metrics = metrics;
        this.limiter = limiter;
        this.executor = executor;
        this.readProxyProvider = readProxyProvider;
    }

    @Override
    public boolean supports(NovelArticle article) {
        if (article == null || !SITE_CODE_RULE.equalsIgnoreCase(article.getSiteCode())) return false;
        return findArticleSource(article)
                .map(r -> Boolean.TRUE.equals(r.getEnabled()))
                .orElse(false);
    }

    /**
     * 定位 rule 书对应的书源记录。novel_article.source_id 只有 128 字符，
     * 超长书源 URL 会被截断，因此在线书架入库时在 metadata_json 里带上 bookSourceId 兜底；
     * 老数据仍按 source_id 直接命中，最后再按书 URL 的域名匹配。
     */
    private java.util.Optional<BookSourceRecord> findArticleSource(NovelArticle article) {
        java.util.Optional<BookSourceRecord> byUrl = store.findByUrl(article.getSourceId());
        if (byUrl.isPresent()) return byUrl;
        try {
            String raw = article.getMetadataJson();
            JsonNode meta = raw == null || raw.isBlank() ? MAPPER.createObjectNode()
                    : MAPPER.readTree(raw);
            long id = meta.path("bookSourceId").asLong(-1L);
            if (id > 0) {
                java.util.Optional<BookSourceRecord> byId = store.findById(id);
                if (byId.isPresent()) return byId;
            }
        } catch (Exception e) {
            log.debug("解析书源元数据失败 articleId={} err={}", article.getId(), e.getMessage());
        }
        try {
            return java.util.Optional.of(resolveSourceForBook(article.getSourceUrl()));
        } catch (Exception e) {
            return java.util.Optional.empty();
        }
    }

    private BookSourceRecord requireArticleSource(NovelArticle article) {
        BookSourceRecord record = findArticleSource(article).orElseThrow(() ->
                new ReaderEngineException(ReaderEngineErrorCode.PARSE,
                        "找不到该书所属书源，请检查书源是否已被删除"));
        if (!Boolean.TRUE.equals(record.getEnabled())) {
            throw new ReaderEngineException(ReaderEngineErrorCode.UNSUPPORTED, "该书源未启用，请先在书源管理里开启");
        }
        return record;
    }

    @Override
    public List<SearchItem> search(String keyword, int page, Long bookSourceId) {
        BookSourceRecord src = requireEnabled(bookSourceId);
        String json = call("search", src.getId(),
                () -> ReaderEngineFacade.search(src.getRuleJson(), keyword, page),
                (html, finalUrl) -> ReaderEngineFacade.searchFromHtml(
                        src.getRuleJson(), keyword, page, html, finalUrl));
        return readList(json, new TypeReference<>() {
        });
    }

    @Override
    public BookInfo getBookInfo(String bookUrl, String origin) {
        return getBookInfoForSource(bookUrl, origin, null);
    }

    /**
     * 对齐 reader-server：显式 bookSourceId / origin 定位书源，bookUrl 原样保留 ,{...} 选项。
     * 返回的 tocUrl 继承 bookUrl 的 UrlOption，前端直接拿它请求目录即可。
     */
    public BookInfo getBookInfoForSource(String bookUrl, String origin, Long bookSourceId) {
        BookSourceRecord src = resolveSource(bookUrl, origin, bookSourceId);
        String url = ReaderUrlContext.absolute(bookUrl, src.getBookSourceUrl());
        String json = call("info", src.getId(),
                () -> ReaderEngineFacade.bookInfo(src.getRuleJson(), url),
                (html, finalUrl) -> ReaderEngineFacade.bookInfoFromHtml(
                        src.getRuleJson(), url, html, finalUrl));
        BookInfo info = read(json, BookInfo.class);
        if (info != null) {
            String toc = ReaderUrlContext.absolute(
                    firstNonBlank(info.getTocUrl(), url), url);
            info.setTocUrl(ReaderUrlContext.inherit(toc, url));
            info.setBookUrl(url);
        }
        return info;
    }

    @Override
    public List<ChapterRef> getChapterList(String bookUrl) {
        return getChapterListForSource(bookUrl, null, null);
    }

    /** 在线书架入库兼容入口。 */
    public List<ChapterRef> getChapterListForSource(String bookUrl, Long bookSourceId) {
        return getChapterListForSource(bookUrl, null, bookSourceId);
    }

    /**
     * 目录解析：bookUrl 作 baseUrl、tocUrl 作请求 URL（与 WebBook.getChapterList(book) 一致），
     * tocUrl 继承 bookUrl 的 UrlOption，避免书源规则拼接出的「孤立逗号」把请求头丢掉。
     */
    public List<ChapterRef> getChapterListForSource(String bookUrl, String tocUrl, Long bookSourceId) {
        BookSourceRecord src = resolveSource(bookUrl, null, bookSourceId);
        final String book = ReaderUrlContext.absolute(bookUrl, src.getBookSourceUrl());
        String toc = ReaderUrlContext.absolute(firstNonBlank(tocUrl, bookUrl), book);
        final String target = ReaderUrlContext.inherit(toc, book);
        String json = call("toc", src.getId(),
                () -> ReaderEngineFacade.chapterList(src.getRuleJson(), book, target),
                (html, finalUrl) -> ReaderEngineFacade.chapterListFromHtml(
                        src.getRuleJson(), book, target, html, finalUrl));
        return readList(json, new TypeReference<>() {
        });
    }

    /** 供章节分派层按书源类型决定正文落库方式（音频 / 图片 / 文本）。 */
    public java.util.Optional<BookSourceRecord> resolveBookSource(NovelArticle article) {
        return article == null ? java.util.Optional.empty() : findArticleSource(article);
    }

    @Override
    public ChapterContent getChapterContent(String chapterUrl, Long bookSourceId) {
        return getChapterContentForSource(chapterUrl, null, null, bookSourceId, "");
    }

    /**
     * 正文解析：把 bookUrl / tocUrl / chapterUrl 三个上下文分别传给内核，
     * 与 reader-server 的 getBookContent 语义一致；chapterUrl 继承 bookUrl 的 UrlOption。
     */
    public ChapterContent getChapterContentForSource(String chapterUrl, String bookUrl, String tocUrl,
                                                     Long bookSourceId, String title) {
        BookSourceRecord src = requireEnabled(bookSourceId);
        final String chapter = ReaderUrlContext.absolute(chapterUrl, src.getBookSourceUrl());
        final String book = ReaderUrlContext.inherit(
                ReaderUrlContext.absolute(firstNonBlank(bookUrl, chapter), chapter), chapter);
        final String toc = ReaderUrlContext.inherit(
                ReaderUrlContext.absolute(firstNonBlank(tocUrl, book), book), book);
        final String chapterTitle = title == null ? "" : title;
        String json = call("content", src.getId(),
                () -> ReaderEngineFacade.chapterContent(
                        src.getRuleJson(), book, toc, chapter, chapterTitle, null),
                (html, finalUrl) -> ReaderEngineFacade.chapterContentFromHtml(
                        src.getRuleJson(), book, toc, chapter, chapterTitle, html, finalUrl, null));
        return read(json, ChapterContent.class);
    }

    /** 只补齐同源相对地址；已是 http(s) 绝对地址或 base 非法时原样返回，同时保留 UrlOption。 */
    public static String absoluteUrl(String url, String base) {
        return ReaderUrlContext.absolute(url, base);
    }

    /** 书源定位优先级：显式 id > origin 精确命中 > 按 bookUrl 域名匹配。 */
    private BookSourceRecord resolveSource(String bookUrl, String origin, Long bookSourceId) {
        if (bookSourceId != null) return requireEnabled(bookSourceId);
        if (origin != null && !origin.isBlank()) {
            java.util.Optional<BookSourceRecord> byUrl = store.findByUrl(origin);
            if (byUrl.isPresent()) return requireEnabled(byUrl.get().getId());
        }
        return resolveSourceForBook(bookUrl);
    }

    /** G15 分派点专用：带 article/chapter 上下文，能正确拼 baseUrl 并回报 fallback。 */
    public ChapterContent readChapterContent(NovelArticle article, NovelChapter chapter) {
        BookSourceRecord src = requireArticleSource(article);
        // 对齐 reader-server：bookUrl / tocUrl / chapterUrl 三元组都保留，
        // 章节 URL 继承 bookUrl 的 UrlOption（headers），否则加密类正文接口拿不到请求头。
        final String book = ReaderUrlContext.absolute(
                firstNonBlank(article.getSourceUrl(), article.getSourceId()), src.getBookSourceUrl());
        final String toc = ReaderUrlContext.inherit(ReaderUrlContext.absolute(
                firstNonBlank(metadataText(article, "tocUrl"), book), book), book);
        final String chapterUrl = ReaderUrlContext.inherit(ReaderUrlContext.absolute(
                firstNonBlank(chapter.getSourceUrl(), chapter.getSourceId()), book), book);
        final String title = chapter.getTitle() == null ? "" : chapter.getTitle();
        final String ruleJson = src.getRuleJson();

        String cached = cache.l1Get(chapterUrl);
        if (cached != null) {
            metrics.cacheHit("L1");
            return ChapterContent.builder().content(cached).build();
        }
        String index = cache.indexGet(chapterUrl);
        if (index != null) metrics.cacheHit("L2");

        AtomicBoolean browserUsed = new AtomicBoolean(false);
        String json = call("content", src.getId(),
                () -> ReaderEngineFacade.chapterContent(ruleJson, book, toc, chapterUrl, title, null),
                (html, finalUrl) -> {
                    browserUsed.set(true);
                    return ReaderEngineFacade.chapterContentFromHtml(
                            ruleJson, book, toc, chapterUrl, title, html, finalUrl, null);
                });
        ChapterContent content = read(json, ChapterContent.class);
        content.setFallback(browserUsed.get() ? "browser" : null);
        if (content.getContent() != null) {
            cache.l1Put(chapterUrl, content.getContent());
            cache.indexPut(chapterUrl, hash(content.getContent()));
        }
        return content;
    }

    private String metadataText(NovelArticle article, String key) {
        String raw = article.getMetadataJson();
        if (raw == null || raw.isBlank()) return null;
        try {
            return MAPPER.readTree(raw).path(key).asText(null);
        } catch (Exception e) {
            return null;
        }
    }

    /** G26/G27/G25: 独立线程池 + 超时 + 错误映射 + 指标 + status/last_error 回写。 */
    private <T> T call(String stage, Long sourceId, Callable<T> normal,
                       BiFunction<String, String, T> fromHtml) {
        if (!limiter.acquire(sourceId)) {
            throw new ReaderEngineException(ReaderEngineErrorCode.PROFILE_BUSY, "引擎并发已满，请稍后重试");
        }
        long start = System.currentTimeMillis();
        // G23: 代理只来自页面「站点设置 → 站点代理」，按 rule 站点解析（站点代理 > 直连）。
        // 解析在请求线程完成，注入发生在引擎线程池内；浏览器回退分支不使用它（G37）。
        String engineProxy = resolveEngineProxy();
        try {
            Future<T> future = executor.submit(() -> {
                ReaderEngineFacade.setProxy(engineProxy);
                try {
                    try {
                        return normal.call();
                    } catch (WebViewRequiredException e) {
                        // G32: 内核不支持 webView，交给 Go worker 的 CloakBrowser 渲染后继续 AnalyzeRule 解析
                        ReaderEngineFacade.clearProxy();
                        BrowserFallbackClient.RenderResult render = browser.render(e.getTargetUrl(), "");
                        return fromHtml.apply(render.html(), e.getTargetUrl());
                    }
                } finally {
                    ReaderEngineFacade.clearProxy();
                }
            });
            T result = future.get(120, TimeUnit.SECONDS);
            metrics.record(String.valueOf(sourceId), stage, "SUCCESS", System.currentTimeMillis() - start);
            store.updateStatus(sourceId, "OK", null);
            return result;
        } catch (Exception e) {
            ReaderEngineException mapped = mapError(stage, e);
            metrics.record(String.valueOf(sourceId), stage, mapped.getErrorCode(), System.currentTimeMillis() - start);
            store.updateStatus(sourceId, "ERROR", mapped.getErrorCode() + ": " + mapped.getMessage());
            throw mapped;
        } finally {
            limiter.release(sourceId);
        }
    }

    /** G23: 按 rule 站点解析页面代理；直连或解析失败返回 null，浏览器回退不调用它。 */
    private String resolveEngineProxy() {
        try {
            CrawlerReadProxyProvider.ReadProxy proxy =
                    readProxyProvider.resolve(CrawlerReadProxyProvider.RULE_SITE);
            if (proxy == null || proxy.server() == null || proxy.server().isBlank()) {
                log.debug("reader 引擎走直连 site=rule source=DIRECT");
                return null;
            }
            log.info("reader 引擎生效代理 site=rule source={} proxy={}",
                    proxy.source(), proxy.summary());
            return toEngineProxy(proxy.server());
        } catch (Exception e) {
            log.warn("reader 引擎代理解析失败，本次走直连 err={}", e.getMessage());
            return null;
        }
    }

    /**
     * 页面代理格式 {@code http://user:pass@host:port}，而内核 HttpHelper.getProxyClient
     * 期望 {@code http://host:port@user@pass}，这里做一次转换；认证信息只在进程内传递，
     * 日志一律使用 summary，不落地、不进前端响应。
     */
    /** G23/G33: 调试链路复用同一代理格式转换，保证与在线阅读出口一致。 */
    public static String toEngineProxy(String server) {
        try {
            URI uri = URI.create(server);
            String base = uri.getPort() > 0
                    ? uri.getScheme() + "://" + uri.getHost() + ":" + uri.getPort()
                    : uri.getScheme() + "://" + uri.getHost();
            String userInfo = uri.getUserInfo();
            if (userInfo == null || userInfo.isBlank()) {
                return base;
            }
            String[] parts = userInfo.split(":", 2);
            String user = URLDecoder.decode(parts[0], StandardCharsets.UTF_8);
            String pass = parts.length > 1 ? URLDecoder.decode(parts[1], StandardCharsets.UTF_8) : "";
            return base + "@" + user + "@" + pass;
        } catch (Exception e) {
            return server;
        }
    }

    private ReaderEngineException mapError(String stage, Exception e) {
        Throwable t = e;
        while ((t instanceof ExecutionException || t instanceof CompletionException) && t.getCause() != null) {
            t = t.getCause();
        }
        if (t instanceof ReaderEngineException re) return re;
        if (t instanceof InterruptedException) {
            Thread.currentThread().interrupt();
            return new ReaderEngineException(ReaderEngineErrorCode.ENGINE_TIMEOUT, "引擎调用被中断，请重试");
        }
        if (t instanceof EngineTimeoutException || t instanceof TimeoutException) {
            return new ReaderEngineException(ReaderEngineErrorCode.ENGINE_TIMEOUT, "规则执行超时，请重试");
        }
        String msg = t.getMessage() == null ? "" : t.getMessage();
        if (msg.startsWith("BLOCKED")) {
            return new ReaderEngineException(ReaderEngineErrorCode.BLOCKED, msg);
        }
        if (msg.contains("UNSUPPORTED") || msg.contains("不支持")) {
            return new ReaderEngineException(ReaderEngineErrorCode.UNSUPPORTED, "该书源包含暂不支持的能力: " + msg);
        }
        if (msg.contains("login") || msg.contains("401") || msg.contains("403")) {
            return new ReaderEngineException(ReaderEngineErrorCode.AUTH, "请先到 站点设置 → 浏览器会话 完成登录");
        }
        if (msg.contains("rule") || msg.contains("parse") || msg.contains("error_get_web_content")) {
            return new ReaderEngineException(ReaderEngineErrorCode.PARSE, "书源规则解析失败: " + msg);
        }
        log.warn("reader 引擎阶段 {} 失败", stage, t);
        return new ReaderEngineException(ReaderEngineErrorCode.NETWORK, "书源请求失败: " + msg, t);
    }

    private BookSourceRecord requireEnabled(Long id) {
        BookSourceRecord record = store.findById(id).orElseThrow(() ->
                new ReaderEngineException(ReaderEngineErrorCode.UNSUPPORTED, "书源不存在: " + id));
        if (!Boolean.TRUE.equals(record.getEnabled())) {
            throw new ReaderEngineException(ReaderEngineErrorCode.UNSUPPORTED, "该书源未启用，请先在书源管理里开启");
        }
        return record;
    }

    private BookSourceRecord requireEnabledByUrl(String origin) {
        return store.findByUrl(origin).orElseGet(() -> resolveSourceForBook(origin));
    }

    private BookSourceRecord resolveSourceForBook(String bookUrl) {
        if (bookUrl != null) {
            for (BookSourceRecord r : store.listEnabledForReader()) {
                if (sameHost(r.getBookSourceUrl(), bookUrl)) return r;
            }
        }
        List<BookSourceRecord> all = store.listEnabledForReader();
        if (all.size() == 1) return all.get(0);
        throw new ReaderEngineException(ReaderEngineErrorCode.PARSE,
                "无法确定书源来源，请在请求中显式传入 origin / bookSourceId");
    }

    private static boolean sameHost(String a, String b) {
        // bookUrl 常带 ,{...} 请求参数，直接 URI.create 会失败；先剥掉 UrlOption
        String ha = ReaderUrlContext.hostOf(a);
        String hb = ReaderUrlContext.hostOf(b);
        return ha != null && hb != null && ha.equalsIgnoreCase(hb);
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) if (v != null && !v.isBlank()) return v;
        return "";
    }

    private static String hash(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 8; i++) sb.append(String.format("%02x", digest[i]));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(text.hashCode());
        }
    }

    private static <T> T read(String json, Class<T> type) {
        try {
            return MAPPER.readValue(json, type);
        } catch (Exception e) {
            throw new ReaderEngineException(ReaderEngineErrorCode.PARSE, "引擎返回 JSON 解析失败: " + e.getMessage(), e);
        }
    }

    private static <T> List<T> readList(String json, TypeReference<List<T>> type) {
        try {
            return MAPPER.readValue(json, type);
        } catch (Exception e) {
            throw new ReaderEngineException(ReaderEngineErrorCode.PARSE, "引擎返回列表解析失败: " + e.getMessage(), e);
        }
    }
}
