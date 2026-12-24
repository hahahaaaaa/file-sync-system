package com.synccloud.filesync.reader.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.synccloud.filesync.client.UaaReadWorkerClient;
import com.synccloud.filesync.media.MediaObjectStorage;
import com.synccloud.filesync.entity.NovelArticle;
import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.reader.dto.BookInfo;
import com.synccloud.filesync.reader.dto.ChapterRef;
import com.synccloud.filesync.reader.dto.ReaderOnlineShelfDTO;
import com.synccloud.filesync.reader.spi.BookSourceRecord;
import com.synccloud.filesync.reader.spi.BookSourceStore;
import com.synccloud.filesync.repository.NovelArticleRepository;
import com.synccloud.filesync.service.CrawlerReadProxyProvider;
import com.synccloud.filesync.repository.NovelChapterRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 搜索结果 → 在线书架 → 小说库 → 阅读器的打通层。
 *
 * <p>加入书架只写 novel_online_shelf；「加入小说库」额外做一次在线四阶段的
 * 详情 + 目录拉取，建 site_code=rule / fetch_mode=LAZY 的 novel_article 与
 * PENDING 章节壳，阅读器点开章节时由 ReaderChapterDispatchService 按需抓正文。
 * 章节 URL 在入库时按书源站点补全为绝对地址，老的相对路径在阅读链路里还有一层兜底。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReaderOnlineShelfService {

    private static final String SITE_CODE = "rule";
    private static final String FETCH_MODE_LAZY = "LAZY";
    private static final String STATE_PENDING = "PENDING";
    private static final int SOURCE_ID_LIMIT = 128;
    private static final int SOURCE_URL_LIMIT = 1024;

    private final JdbcTemplate jdbcTemplate;
    private final BookSourceStore bookSourceStore;
    private final ReaderEngineOnlineReadService onlineReadService;
    private final NovelArticleRepository articleRepository;
    private final NovelChapterRepository chapterRepository;
    private final TransactionTemplate transactionTemplate;
    private final ObjectMapper objectMapper;
    private final UaaReadWorkerClient workerClient;
    private final MediaObjectStorage mediaObjectStorage;

    public List<ReaderOnlineShelfDTO.ShelfItem> list() {
        return jdbcTemplate.query(
                "SELECT s.id, s.book_url, s.book_source_id, s.article_id, s.group_name, s.sort_order, "
                        + "s.custom_cover_url, s.book_name, s.author, s.created_at, bs.name AS source_name, "
                        + "a.title AS article_title, a.author AS article_author, a.cover_url AS article_cover "
                        + "FROM novel_online_shelf s "
                        + "LEFT JOIN crawler_book_source bs ON bs.id = s.book_source_id "
                        + "LEFT JOIN novel_article a ON a.id = s.article_id "
                        + "ORDER BY s.sort_order, s.id",
                (rs, i) -> {
                    String cover = firstNonBlank(rs.getString("custom_cover_url"),
                            rs.getString("article_cover"));
                    String bookUrl = rs.getString("book_url");
                    String name = firstNonBlank(rs.getString("book_name"),
                            rs.getString("article_title"), bookUrl);
                    // 存量/异常记录没有书名时不要展示整串带 ,{...} 的 URL
                    if (name != null && name.equals(bookUrl)) {
                        String host = ReaderUrlContext.hostOf(bookUrl);
                        name = (host == null ? "在线书籍" : host) + " · 未命名";
                    }
                    return new ReaderOnlineShelfDTO.ShelfItem(
                            rs.getLong("id"), rs.getLong("book_source_id"), rs.getString("source_name"),
                            bookUrl, name,
                            firstNonBlank(rs.getString("author"), rs.getString("article_author")), cover,
                            nullableLong(rs, "article_id"), rs.getString("group_name"),
                            rs.getInt("sort_order"),
                            rs.getTimestamp("created_at") == null ? null : rs.getTimestamp("created_at").toString());
                });
    }

    /**
     * 加入书架即落库：建 novel_article + 目录/章节壳 + 封面，并把 article_id 写回书架，
     * 书架与书库由此关联。用户不需要再点一次「加入小说库并阅读」。
     * 旧请求里的 addToLibrary 字段保留兼容但不再分支处理（统一走完整落库）。
     */
    public ReaderOnlineShelfDTO.AddResult add(ReaderOnlineShelfDTO.AddRequest req) {
        if (req == null || isBlank(req.getBookUrl()) || req.getBookSourceId() == null) {
            throw new ReaderEngineException(ReaderEngineErrorCode.PARSE, "缺少书籍地址或来源书源");
        }
        String bookUrl = req.getBookUrl().trim();
        Long sourceId = req.getBookSourceId();
        BookSourceRecord source = bookSourceStore.findById(sourceId).orElseThrow(() ->
                new ReaderEngineException(ReaderEngineErrorCode.UNSUPPORTED, "书源不存在: " + sourceId));
        boolean[] created = new boolean[]{false};
        Long shelfId = upsertShelf(bookUrl, sourceId, req.getGroupName(), req.getCoverUrl(),
                req.getName(), req.getAuthor(), created);
        try {
            return importToLibrary(shelfId, req.getName(), req.getAuthor(), req.getCoverUrl(), req.getIntro());
        } catch (RuntimeException e) {
            // 落库失败时不要留下一条「名字是一大串 URL」的孤儿书架记录
            if (created[0] && shelfId != null) {
                jdbcTemplate.update("DELETE FROM novel_online_shelf WHERE id = ?", shelfId);
            }
            throw e;
        }
    }

    /** 书架里已存在但还没入库的书，补建小说库记录。 */
    public ReaderOnlineShelfDTO.AddResult importToLibrary(Long shelfId) {
        return importToLibrary(shelfId, null, null, null, null);
    }

    private ReaderOnlineShelfDTO.AddResult importToLibrary(Long shelfId, String fallbackName,
                                                          String fallbackAuthor, String fallbackCover,
                                                          String fallbackIntro) {
        List<ShelfRow> rows = jdbcTemplate.query(
                "SELECT id, book_url, book_source_id, article_id, custom_cover_url "
                        + "FROM novel_online_shelf WHERE id = ?",
                (rs, i) -> new ShelfRow(rs.getLong("id"), rs.getString("book_url"),
                        rs.getLong("book_source_id"), nullableLong(rs, "article_id"),
                        rs.getString("custom_cover_url")), shelfId);
        if (rows.isEmpty()) {
            throw new ReaderEngineException(ReaderEngineErrorCode.UNSUPPORTED, "书架记录不存在: " + shelfId);
        }
        ShelfRow row = rows.get(0);
        BookSourceRecord source = bookSourceStore.findById(row.bookSourceId()).orElseThrow(() ->
                new ReaderEngineException(ReaderEngineErrorCode.UNSUPPORTED,
                        "书源不存在或已被删除: " + row.bookSourceId()));
        String origin = source.getBookSourceUrl();

        // 网络请求全部放在事务外。四阶段按 reader-server 语义传完整 Book 上下文：
        // bookUrl 保留 ,{...} 请求头，tocUrl 继承它，章节 URL 再继承一次。
        BookInfo info = null;
        try {
            info = onlineReadService.getBookInfoForSource(row.bookUrl(), origin, row.bookSourceId());
        } catch (Exception e) {
            log.warn("入库取详情失败 shelfId={} err={}", shelfId, e.getMessage());
        }
        String tocUrl = info != null && !isBlank(info.getTocUrl()) ? info.getTocUrl() : null;
        List<ChapterRef> toc = null;
        try {
            toc = onlineReadService.getChapterListForSource(row.bookUrl(), tocUrl, row.bookSourceId());
        } catch (Exception e) {
            log.debug("按 tocUrl 取目录失败 shelfId={} err={}", shelfId, e.getMessage());
        }
        // 有些书源的 tocUrl 规则会拼出空参数，回退用 bookUrl 本身再解析一次目录
        if (toc == null || toc.isEmpty()) {
            try {
                toc = onlineReadService.getChapterListForSource(row.bookUrl(), null, row.bookSourceId());
            } catch (Exception e) {
                log.debug("按 bookUrl 取目录失败 shelfId={} err={}", shelfId, e.getMessage());
            }
        }
        if (toc == null || toc.isEmpty()) {
            throw new ReaderEngineException(ReaderEngineErrorCode.PARSE,
                    "该书源没有解析到目录，无法加入小说库；可先只加入书架或换一个书源");
        }

        String title = firstNonBlank(info == null ? null : info.getName(), fallbackName, row.bookUrl());
        String author = firstNonBlank(info == null ? null : info.getAuthor(), fallbackAuthor);
        String intro = firstNonBlank(info == null ? null : info.getIntro(), fallbackIntro);
        String cover = firstNonBlank(info == null ? null : info.getCoverUrl(), fallbackCover, row.customCoverUrl());
        String articleSourceId = articleSourceId(row.bookSourceId(), row.bookUrl());
        List<PreparedChapter> prepared = prepareChapters(toc, row.bookUrl());
        final String finalTocUrl = tocUrl;

        ImportOutcome outcome = transactionTemplate.execute(status -> {
            NovelArticle article = null;
            if (row.articleId() != null) {
                article = articleRepository.findById(row.articleId()).orElse(null);
            }
            if (article == null) {
                article = articleRepository.findBySiteCodeAndSourceId(SITE_CODE, articleSourceId).orElse(null);
            }
            boolean created = article == null;
            if (created) {
                article = new NovelArticle();
                article.setSiteCode(SITE_CODE);
                article.setSourceId(articleSourceId);
                article.setFetchMode(FETCH_MODE_LAZY);
            }
            article.setSourceUrl(limit(row.bookUrl(), SOURCE_URL_LIMIT));
            article.setTitle(limit(firstNonBlank(title, row.bookUrl()), 512));
            if (!isBlank(author)) article.setAuthor(limit(author, 255));
            if (!isBlank(intro)) article.setIntro(intro);
            ShelfCover shelfCover = null;
            if (!isBlank(cover)) {
                article.setCoverUrl(cover);
                // 一次下载，同时写 novel_article 与 novel_online_shelf，书架自包含封面。
                shelfCover = storeCoverBase64(article, cover);
            }
            article.setFetchMode(FETCH_MODE_LAZY);
            article.setCatalogFetchedAt(LocalDateTime.now());
            article.setMetadataJson(mergeMetadata(article.getMetadataJson(), row, source, finalTocUrl));
            article = articleRepository.save(article);

            List<String> sourceIds = prepared.stream().map(PreparedChapter::sourceId).toList();
            Map<String, NovelChapter> existing = chapterRepository
                    .findByArticleIdAndSourceIdIn(article.getId(), sourceIds).stream()
                    .collect(Collectors.toMap(NovelChapter::getSourceId, Function.identity(), (a, b) -> a));
            int createdChapters = 0;
            for (PreparedChapter item : prepared) {
                NovelChapter chapter = existing.get(item.sourceId());
                if (chapter == null) {
                    chapterRepository.save(NovelChapter.builder()
                            .articleId(article.getId())
                            .sourceId(item.sourceId())
                            .chapterNo(item.index())
                            .title(item.title())
                            .sourceUrl(item.url())
                            .contentState(STATE_PENDING)
                            .build());
                    createdChapters++;
                } else if (!item.title().equals(chapter.getTitle())
                        || !item.url().equals(chapter.getSourceUrl())) {
                    chapter.setTitle(item.title());
                    chapter.setSourceUrl(item.url());
                    chapterRepository.save(chapter);
                }
            }
            jdbcTemplate.update("UPDATE novel_online_shelf SET article_id = ?, book_name = ?, author = ?, "
                            + "custom_cover_url = COALESCE(?, custom_cover_url), "
                            + "cover_base64 = COALESCE(?, cover_base64), "
                            + "cover_mime_type = COALESCE(?, cover_mime_type), "
                            + "cover_size_bytes = COALESCE(?, cover_size_bytes), "
                            + "cover_hash = COALESCE(?, cover_hash), "
                            + "updated_at = CURRENT_TIMESTAMP WHERE id = ?",
                    article.getId(), limit(title, 512), limit(author, 255), limit(cover, 1024),
                    shelfCover == null ? null : shelfCover.base64(),
                    shelfCover == null ? null : shelfCover.mime(),
                    shelfCover == null ? null : shelfCover.size(),
                    shelfCover == null ? null : shelfCover.hash(),
                    shelfId);
            return new ImportOutcome(article.getId(), created, prepared.size(), createdChapters);
        });

        ImportOutcome result = outcome == null
                ? new ImportOutcome(null, false, 0, 0) : outcome;
        String message = result.createdArticle()
                ? "已加入小说库，共 " + result.chapterCount() + " 章，点开章节时按需拉取正文"
                : "已刷新小说库目录，共 " + result.chapterCount() + " 章";
        return new ReaderOnlineShelfDTO.AddResult(shelfId, result.articleId(), title,
                result.chapterCount(), result.createdArticle(), message);
    }

    public ReaderOnlineShelfDTO.RemoveResult remove(ReaderOnlineShelfDTO.RemoveRequest req) {
        if (req == null || (req.getId() == null && (isBlank(req.getBookUrl()) || req.getBookSourceId() == null))) {
            throw new ReaderEngineException(ReaderEngineErrorCode.PARSE, "请指定要移除的书架记录");
        }
        int deleted = req.getId() != null
                ? jdbcTemplate.update("DELETE FROM novel_online_shelf WHERE id = ?", req.getId())
                : jdbcTemplate.update("DELETE FROM novel_online_shelf WHERE book_url = ? AND book_source_id = ?",
                req.getBookUrl().trim(), req.getBookSourceId());
        return new ReaderOnlineShelfDTO.RemoveResult(deleted);
    }

    private Long upsertShelf(String bookUrl, Long sourceId, String groupName, String cover,
                             String name, String author, boolean[] created) {
        List<Long> found = jdbcTemplate.queryForList(
                "SELECT id FROM novel_online_shelf WHERE book_url = ? AND book_source_id = ?",
                Long.class, bookUrl, sourceId);
        if (found.isEmpty()) {
            created[0] = true;
            jdbcTemplate.update("INSERT INTO novel_online_shelf "
                            + "(book_url, book_source_id, article_id, group_name, sort_order, custom_cover_url, "
                            + "book_name, author, use_replace_rule, created_at, updated_at) "
                            + "VALUES (?, ?, NULL, ?, 0, ?, ?, ?, FALSE, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                    bookUrl, sourceId, groupName, cover,
                    limit(firstNonBlank(name, bookUrl), 512), limit(author, 255));
            List<Long> inserted = jdbcTemplate.queryForList(
                    "SELECT id FROM novel_online_shelf WHERE book_url = ? AND book_source_id = ?",
                    Long.class, bookUrl, sourceId);
            return inserted.isEmpty() ? null : inserted.get(0);
        }
        jdbcTemplate.update("UPDATE novel_online_shelf SET custom_cover_url = COALESCE(?, custom_cover_url), "
                + "group_name = COALESCE(?, group_name), "
                + "book_name = COALESCE(?, book_name), author = COALESCE(?, author), "
                + "updated_at = CURRENT_TIMESTAMP WHERE id = ?",
                cover, groupName, limit(name, 512), limit(author, 255), found.get(0));
        return found.get(0);
    }

    private Long findArticleId(Long shelfId) {
        List<Long> ids = jdbcTemplate.queryForList(
                "SELECT article_id FROM novel_online_shelf WHERE id = ?", Long.class, shelfId);
        return ids.isEmpty() ? null : ids.get(0);
    }

    private List<PreparedChapter> prepareChapters(List<ChapterRef> toc, String base) {
        List<PreparedChapter> result = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        int index = 0;
        for (ChapterRef ref : toc) {
            if (ref == null || isBlank(ref.getUrl())) continue;
            String url = ReaderUrlContext.inherit(
                    ReaderUrlContext.absolute(ref.getUrl().trim(), base), base);
            if (isBlank(url) || !seen.add(url)) continue;
            index++;
            String title = limit(firstNonBlank(ref.getTitle(), "第 " + index + " 章"), 512);
            result.add(new PreparedChapter("ch:" + sha256(url).substring(0, 24), index, title, url));
        }
        return result;
    }

    private String mergeMetadata(String existing, ShelfRow row, BookSourceRecord source, String tocUrl) {
        ObjectNode node;
        try {
            JsonNode parsed = isBlank(existing) ? objectMapper.createObjectNode()
                    : objectMapper.readTree(existing);
            node = parsed.isObject() ? (ObjectNode) parsed : objectMapper.createObjectNode();
        } catch (Exception e) {
            node = objectMapper.createObjectNode();
        }
        node.put("bookSourceId", row.bookSourceId());
        node.put("bookSourceUrl", source.getBookSourceUrl());
        node.put("bookUrl", row.bookUrl());
        if (!isBlank(tocUrl)) node.put("tocUrl", tocUrl);
        node.put("shelfId", row.id());
        return node.toString();
    }

    /**
     * 在线书架入库时全量下载封面并写 cover_base64；失败只降级为 cover_url，不阻断入库。
     *
     * <p>严格 worker-only：下载全部委托 worker（按域名归属站点走页面代理，
     * pixiv 图床自动用 {@code pixiv} 站点代理），后端不再回落本地直连--
     * 后端直连会绕过页面代理配置，pixiv 这类必须走代理的图床只会白失败。</p>
     */
    private ShelfCover storeCoverBase64(NovelArticle article, String coverUrl) {
        String siteCode = CrawlerReadProxyProvider.imageSiteCode(article.getSiteCode());
        try {
            Map<String, Object> image = workerClient.downloadImage(coverUrl, siteCode, null, null);
            Object raw = image.get("base64");
            String base64 = raw == null ? "" : String.valueOf(raw);
            if (!base64.isBlank()) {
                byte[] bytes = java.util.Base64.getDecoder().decode(base64.replaceAll("\\s", ""));
                String mime = image.get("mimeType") == null
                        ? "image/jpeg" : String.valueOf(image.get("mimeType"));
                long size = bytes.length;
                Object hash = image.get("hash");
                String sha = hash == null ? bytesSha256(bytes) : String.valueOf(hash);
                article.setCoverBase64(base64);
                article.setCoverMimeType(mime);
                article.setCoverSizeBytes(size);
                article.setCoverHash(sha);
                return new ShelfCover(base64, mime, size, sha);
            }
            log.warn("在线书架封面下载失败（worker 返回空数据）coverUrl={} site={}", coverUrl, siteCode);
        } catch (Exception e) {
            log.warn("在线书架封面下载失败（worker）coverUrl={} site={} err={}", coverUrl, siteCode, e.getMessage());
        }
        return null;
    }

    /**
     * 书架封面字节端点：优先读 novel_online_shelf.cover_base64（加书架时已落库），
     * 存量/异常记录未落库时按 custom_cover_url 委托 worker 懒下载并写回。
     */
    public Optional<ShelfCoverPayload> loadShelfCover(long shelfId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT cover_base64, cover_mime_type, custom_cover_url, cover_object_key "
                        + "FROM novel_online_shelf WHERE id = ?", shelfId);
        if (rows.isEmpty()) return Optional.empty();
        Map<String, Object> row = rows.get(0);
        // 迁移后封面只在对象存储：cover_object_key 优先
        Object objectKey = row.get("cover_object_key");
        if (objectKey != null && !String.valueOf(objectKey).isBlank()
                && mediaObjectStorage != null && mediaObjectStorage.enabled()) {
            try {
                MediaObjectStorage.MediaObject object = mediaObjectStorage.get(String.valueOf(objectKey));
                if (object != null && object.data().length > 0) {
                    return Optional.of(new ShelfCoverPayload(object.data(), object.contentType()));
                }
            } catch (Exception e) {
                log.warn("书架封面对象读取失败 key={}: {}", objectKey, e.getMessage());
            }
        }
        Object stored = row.get("cover_base64");
        if (stored != null && !String.valueOf(stored).isBlank()) {
            try {
                String raw = String.valueOf(stored);
                String pure = raw.startsWith("data:") ? raw.substring(raw.indexOf(',') + 1) : raw;
                byte[] bytes = java.util.Base64.getDecoder().decode(pure.replaceAll("\\s", ""));
                if (bytes.length > 0) {
                    Object mime = row.get("cover_mime_type");
                    return Optional.of(new ShelfCoverPayload(bytes,
                            mime == null ? "image/jpeg" : String.valueOf(mime)));
                }
            } catch (Exception ignored) {
                // 脏数据按未落库处理，走下面的懒回填
            }
        }
        Object urlRaw = row.get("custom_cover_url");
        String url = urlRaw == null ? "" : String.valueOf(urlRaw).trim();
        if (url.isEmpty()) return Optional.empty();
        try {
            Map<String, Object> image = workerClient.downloadImage(url, SITE_CODE, null, null);
            Object raw = image.get("base64");
            String base64 = raw == null ? "" : String.valueOf(raw);
            if (base64.isBlank()) return Optional.empty();
            byte[] bytes = java.util.Base64.getDecoder().decode(base64.replaceAll("\\s", ""));
            if (bytes.length == 0) return Optional.empty();
            String mime = image.get("mimeType") == null ? "image/jpeg" : String.valueOf(image.get("mimeType"));
            Object hash = image.get("hash");
            jdbcTemplate.update("UPDATE novel_online_shelf SET cover_base64 = ?, cover_mime_type = ?, "
                            + "cover_size_bytes = ?, cover_hash = ? "
                            + "WHERE id = ? AND (cover_base64 IS NULL OR cover_base64 = '')",
                    base64, mime, bytes.length,
                    hash == null ? bytesSha256(bytes) : String.valueOf(hash), shelfId);
            return Optional.of(new ShelfCoverPayload(bytes, mime));
        } catch (Exception e) {
            log.warn("书架封面懒回填失败 shelfId={} err={}", shelfId, e.getMessage());
            return Optional.empty();
        }
    }

    /** 封面端点输出：图片字节 + MIME。 */
    public record ShelfCoverPayload(byte[] bytes, String contentType) {
    }

    /** 一次下载的结果，同时写 novel_article 与 novel_online_shelf。 */
    private record ShelfCover(String base64, String mime, Long size, String hash) {
    }

    private static String bytesSha256(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
    }

    private static String articleSourceId(Long bookSourceId, String bookUrl) {
        return limit("rule:" + bookSourceId + ":" + sha256(bookUrl).substring(0, 24), SOURCE_ID_LIMIT);
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(value.hashCode());
        }
    }

    private static Long nullableLong(java.sql.ResultSet rs, String column) {
        try {
            long value = rs.getLong(column);
            return rs.wasNull() ? null : value;
        } catch (Exception e) {
            return null;
        }
    }

    private static String limit(String value, int max) {
        if (value == null) return null;
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static String shortText(String value) {
        if (value == null) return "未知错误";
        return value.length() <= 160 ? value : value.substring(0, 160);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (!isBlank(value)) return value;
        }
        return null;
    }

    private record ShelfRow(Long id, String bookUrl, Long bookSourceId, Long articleId,
                            String customCoverUrl) {
    }

    private record PreparedChapter(String sourceId, int index, String title, String url) {
    }

    private record ImportOutcome(Long articleId, boolean createdArticle, int chapterCount,
                                 int createdChapters) {
    }
}
