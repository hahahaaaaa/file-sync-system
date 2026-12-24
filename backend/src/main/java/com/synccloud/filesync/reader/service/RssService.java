package com.synccloud.filesync.reader.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.reader.dto.PageResult;
import com.synccloud.filesync.reader.dto.RssArticleDTO;
import com.synccloud.filesync.reader.dto.RssSourceDTO;
import io.legado.app.bridge.ReaderExtraFacade;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.parser.Parser;
import org.jsoup.select.Elements;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * G33 RSS：rss_source / rss_article 的 CRUD、抓取、解析与文章阅读。
 *
 * 解析双路径（清单要求复用 RssParserByRule）：
 * ① 订阅源配置了 ruleArticles 等自定义规则 → 走内核 ReaderExtraFacade.rssArticles；
 * ② 标准 RSS/Atom → backend 用 Jsoup XML 解析，避免内核默认解析器对 XmlPullParserFactory
 *    的 ClassLoader 参数依赖，同时兼容两种协议。
 * 写入时先查询，再插入或更新。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RssService {

    public record RefreshReport(int fetched, int inserted, int updated, String nextUrl, String error) {
    }

    private record Article(String title, String link, String summary, String content,
                           String image, String pubDate) {
    }

    private static final String SOURCE_COLUMNS = "id, source_url, name, source_json, enabled, last_error, "
            + "created_at, updated_at, (SELECT COUNT(*) FROM rss_article a WHERE a.source_id = s.id) AS article_count";

    private final JdbcTemplate jdbcTemplate;
    private final ReaderHttpFetcher fetcher;
    private final ObjectMapper mapper = new ObjectMapper();

    public List<RssSourceDTO> listSources() {
        return jdbcTemplate.query("SELECT " + SOURCE_COLUMNS + " FROM rss_source s ORDER BY id",
                (rs, i) -> RssSourceDTO.builder()
                        .id(rs.getLong("id"))
                        .sourceUrl(rs.getString("source_url"))
                        .name(rs.getString("name"))
                        .sourceJson(rs.getString("source_json"))
                        .enabled(rs.getBoolean("enabled"))
                        .lastError(rs.getString("last_error"))
                        .articleCount(rs.getLong("article_count"))
                        .createdAt(timestamp(rs.getTimestamp("created_at")))
                        .updatedAt(timestamp(rs.getTimestamp("updated_at")))
                        .build());
    }

    public RssSourceDTO saveSource(RssSourceDTO dto) {
        String url = dto.getSourceUrl() == null ? "" : dto.getSourceUrl().trim();
        if (url.isBlank()) throw new ReaderEngineException(ReaderEngineErrorCode.UNSUPPORTED, "订阅源 URL 不能为空");
        String name = dto.getName() == null || dto.getName().isBlank() ? url : dto.getName().trim();
        boolean enabled = Boolean.TRUE.equals(dto.getEnabled());
        Long existingId = dto.getId();
        if (existingId == null) {
            List<Long> found = jdbcTemplate.queryForList("SELECT id FROM rss_source WHERE source_url = ?", Long.class, url);
            if (!found.isEmpty()) existingId = found.get(0);
        }
        if (existingId == null) {
            jdbcTemplate.update("INSERT INTO rss_source (source_url, name, source_json, enabled, last_error, "
                            + "created_at, updated_at) VALUES (?, ?, ?, ?, NULL, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                    url, name, dto.getSourceJson(), enabled);
        } else {
            jdbcTemplate.update("UPDATE rss_source SET source_url = ?, name = ?, source_json = ?, enabled = ?, "
                            + "updated_at = CURRENT_TIMESTAMP WHERE id = ?",
                    url, name, dto.getSourceJson(), enabled, existingId);
        }
        return listSources().stream().filter(s -> s.getSourceUrl().equals(url)).findFirst()
                .orElseThrow(() -> new ReaderEngineException(ReaderEngineErrorCode.PARSE, "订阅源保存后未找到"));
    }

    public void deleteSource(Long id) {
        jdbcTemplate.update("DELETE FROM rss_article WHERE source_id = ?", id);
        jdbcTemplate.update("DELETE FROM rss_source WHERE id = ?", id);
    }

    /** 抓取并解析一个订阅源，逐条幂等落库，失败回写 last_error。 */
    public RefreshReport refresh(Long id) {
        RssSourceDTO source = listSources().stream().filter(s -> s.getId().equals(id)).findFirst()
                .orElseThrow(() -> new ReaderEngineException(ReaderEngineErrorCode.UNSUPPORTED, "订阅源不存在: " + id));
        String url = source.getSourceUrl();
        try {
            ReaderHttpFetcher.Fetched fetched = fetcher.get(url, null, null);
            List<Article> articles;
            String nextUrl = "";
            if (ReaderExtraFacade.hasCustomRssRule(source.getSourceJson())) {
                String json = ReaderExtraFacade.rssArticles(source.getSourceJson(), url, fetched.body(), null);
                JsonNode root = mapper.readTree(json);
                nextUrl = root.path("nextUrl").asText("");
                articles = new ArrayList<>();
                for (JsonNode node : root.path("articles")) {
                    articles.add(new Article(
                            node.path("title").asText(""), node.path("link").asText(""),
                            node.path("description").asText(""), node.path("content").asText(""),
                            node.path("image").asText(""), node.path("pubDate").asText("")));
                }
            } else {
                articles = parseStandardFeed(fetched.body(), url);
            }
            int inserted = 0;
            int updated = 0;
            for (Article article : articles) {
                String link = firstNonBlank(article.link(), article.title());
                if (link.isBlank()) continue;
                List<Long> found = jdbcTemplate.queryForList(
                        "SELECT id FROM rss_article WHERE source_id = ? AND article_url = ?", Long.class, id, link);
                String summary = truncate(plainText(article.summary()), 500);
                String content = firstNonBlank(article.content(), article.summary());
                Timestamp published = parseDate(article.pubDate());
                if (found.isEmpty()) {
                    jdbcTemplate.update("INSERT INTO rss_article (source_id, article_url, title, summary, content, "
                                    + "published_at, created_at) VALUES (?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP)",
                            id, link, article.title(), summary, content, published);
                    inserted++;
                } else {
                    jdbcTemplate.update("UPDATE rss_article SET title = ?, summary = ?, content = ?, published_at = ? "
                                    + "WHERE id = ?",
                            article.title(), summary, content, published, found.get(0));
                    updated++;
                }
            }
            jdbcTemplate.update("UPDATE rss_source SET last_error = NULL, updated_at = CURRENT_TIMESTAMP WHERE id = ?", id);
            return new RefreshReport(articles.size(), inserted, updated, nextUrl, null);
        } catch (Exception e) {
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            jdbcTemplate.update("UPDATE rss_source SET last_error = ?, updated_at = CURRENT_TIMESTAMP WHERE id = ?",
                    truncate(message, 1000), id);
            log.warn("RSS 订阅源刷新失败 id={} url={} err={}", id, url, message);
            if (e instanceof ReaderEngineException re) throw re;
            throw new ReaderEngineException(ReaderEngineErrorCode.NETWORK, "RSS 刷新失败: " + message, e);
        }
    }

    public PageResult<RssArticleDTO> listArticles(Long sourceId, String keyword, int page, int size) {
        int safePage = Math.max(1, page);
        int safeSize = Math.min(Math.max(1, size), 100);
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (sourceId != null) {
            where.append(" AND a.source_id = ?");
            args.add(sourceId);
        }
        if (keyword != null && !keyword.isBlank()) {
            where.append(" AND (a.title LIKE ? OR a.summary LIKE ?)");
            String like = "%" + keyword.trim() + "%";
            args.add(like);
            args.add(like);
        }
        Long total = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM rss_article a" + where, Long.class, args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(safeSize);
        pageArgs.add((safePage - 1) * safeSize);
        List<RssArticleDTO> items = jdbcTemplate.query(
                "SELECT a.id, a.source_id, a.article_url, a.title, a.summary, a.content, a.published_at, "
                        + "a.created_at, s.name AS source_name FROM rss_article a "
                        + "LEFT JOIN rss_source s ON s.id = a.source_id"
                        + where + " ORDER BY COALESCE(a.published_at, a.created_at) DESC, a.id DESC LIMIT ? OFFSET ?",
                (rs, i) -> RssArticleDTO.builder()
                        .id(rs.getLong("id"))
                        .sourceId(rs.getLong("source_id"))
                        .sourceName(rs.getString("source_name"))
                        .articleUrl(rs.getString("article_url"))
                        .title(rs.getString("title"))
                        .summary(rs.getString("summary"))
                        .content(rs.getString("content"))
                        .publishedAt(timestamp(rs.getTimestamp("published_at")))
                        .createdAt(timestamp(rs.getTimestamp("created_at")))
                        .build(), pageArgs.toArray());
        return PageResult.<RssArticleDTO>builder().items(items).total(total == null ? 0 : total)
                .page(safePage).size(safeSize).build();
    }

    public RssArticleDTO getArticle(Long id) {
        return jdbcTemplate.query("SELECT a.id, a.source_id, a.article_url, a.title, a.summary, a.content, "
                        + "a.published_at, a.created_at, s.name AS source_name FROM rss_article a "
                        + "LEFT JOIN rss_source s ON s.id = a.source_id WHERE a.id = ?",
                (rs, i) -> RssArticleDTO.builder()
                        .id(rs.getLong("id"))
                        .sourceId(rs.getLong("source_id"))
                        .sourceName(rs.getString("source_name"))
                        .articleUrl(rs.getString("article_url"))
                        .title(rs.getString("title"))
                        .summary(rs.getString("summary"))
                        .content(rs.getString("content"))
                        .publishedAt(timestamp(rs.getTimestamp("published_at")))
                        .createdAt(timestamp(rs.getTimestamp("created_at")))
                        .build(), id).stream().findFirst()
                .orElseThrow(() -> new ReaderEngineException(ReaderEngineErrorCode.UNSUPPORTED, "文章不存在: " + id));
    }

    /** 在线抓取文章链接正文并回写，前端阅读区直接渲染返回的 HTML。 */
    public String fetchArticleContent(Long id) {
        RssArticleDTO article = getArticle(id);
        String url = article.getArticleUrl();
        ReaderHttpFetcher.Fetched fetched = fetcher.get(url, url, null);
        Document doc = Jsoup.parse(fetched.body(), url);
        doc.select("script,style,nav,header,footer,aside,form,iframe").remove();
        Element main = doc.selectFirst("article, .article-content, .post-content, #content, main");
        String html = (main == null ? doc.body() : main).html();
        jdbcTemplate.update("UPDATE rss_article SET content = ? WHERE id = ?", html, id);
        return html;
    }

    /** 标准 RSS 2.0 / Atom 解析；同时保留 description 原始 HTML 作为可阅读正文。 */
    private static List<Article> parseStandardFeed(String xml, String sourceUrl) {
        List<Article> result = new ArrayList<>();
        Document doc = Jsoup.parse(xml == null ? "" : xml, sourceUrl, Parser.xmlParser());
        Elements items = doc.select("item");
        boolean atom = items.isEmpty();
        if (atom) items = doc.select("entry");
        for (Element item : items) {
            String title = childText(item, "title");
            String link = firstNonBlank(childAttr(item, "link", "href"), childText(item, "link"),
                    childText(item, "guid"), childText(item, "id"));
            String description = firstNonBlank(childHtml(item, "description"), childHtml(item, "content:encoded"),
                    childHtml(item, "summary"), childHtml(item, "content"));
            String pubDate = firstNonBlank(childText(item, "pubDate"), childText(item, "published"),
                    childText(item, "updated"), childText(item, "dc:date"));
            String image = firstNonBlank(childAttr(item, "enclosure", "url"),
                    childAttr(item, "media:thumbnail", "url"), childAttr(item, "media:content", "url"));
            if (title.isBlank() && link.isBlank()) continue;
            result.add(new Article(title, link, plainText(description), description, image, pubDate));
        }
        return result;
    }

    private static String childText(Element parent, String tag) {
        Element child = firstChild(parent, tag);
        return child == null ? "" : child.text().trim();
    }

    private static String childHtml(Element parent, String tag) {
        Element child = firstChild(parent, tag);
        return child == null ? "" : child.html().trim();
    }

    private static String childAttr(Element parent, String tag, String attr) {
        Element child = firstChild(parent, tag);
        return child == null ? "" : child.attr(attr);
    }

    private static Element firstChild(Element parent, String tag) {
        Elements children = parent.getElementsByTag(tag);
        return children.isEmpty() ? null : children.first();
    }

    private static String plainText(String html) {
        if (html == null || html.isBlank()) return "";
        return Jsoup.parseBodyFragment(html).text().trim();
    }

    private static Timestamp parseDate(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String value = raw.trim();
        try {
            return Timestamp.from(OffsetDateTime.parse(value).toInstant());
        } catch (Exception ignored) {
        }
        try {
            return Timestamp.from(Instant.parse(value));
        } catch (Exception ignored) {
        }
        try {
            return Timestamp.from(ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant());
        } catch (Exception ignored) {
        }
        try {
            return Timestamp.valueOf(LocalDateTime.parse(value, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
        } catch (Exception ignored) {
        }
        try {
            return Timestamp.valueOf(LocalDate.parse(value, DateTimeFormatter.ISO_LOCAL_DATE).atStartOfDay());
        } catch (Exception ignored) {
        }
        return null;
    }

    private static String timestamp(Timestamp value) {
        return value == null ? null : value.toString();
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) if (value != null && !value.isBlank()) return value;
        return "";
    }

    private static String truncate(String value, int max) {
        if (value == null) return null;
        return value.length() <= max ? value : value.substring(0, max);
    }
}
