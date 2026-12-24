package com.synccloud.filesync.media;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 存量图片从 PG 迁移到 silo（S3 协议）媒体对象存储。
 *
 * <p>迁移三件事，按行原子推进、可重复执行（对象 key 由 sha256 决定，重复上传不会产生孤儿对象）：
 * <ol>
 *   <li>{@code novel_article.cover_base64} → {@code cover_object_key}，成功后清空 base64；</li>
 *   <li>{@code novel_online_shelf.cover_base64} → {@code cover_object_key}，同上；</li>
 *   <li>{@code content_html} 里的 {@code data:image/...;base64} → 上传对象、写 {@code image_object_keys}，
 *       并把 HTML 里的 src 改写为 {@code /api/media/object?key=...}（保留正文结构与图片位置）。</li>
 * </ol>
 *
 * <p>可选 {@code clearHtml}：在「该行图片全部迁移成功」且「正文文本 / markdown 非空」时清空
 * {@code content_html}，把 PG 里的原始 HTML 彻底删掉；小说详情与阅读页改由 object key 渲染图片。
 * 这是不可逆操作，接口要求显式 confirm 才允许。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MediaMigrationService {

    /** 与 MediaObjectResolver 保持一致的 data URL 匹配（base64 段允许换行空白）。 */
    private static final Pattern DATA_URL = Pattern.compile(
            "data:(image/[a-zA-Z0-9.+-]+);base64,([A-Za-z0-9+/=\\s]+)");
    private static final String OBJECT_URL_PREFIX = "/api/media/object?key=";

    private final JdbcTemplate jdbcTemplate;
    private final MediaObjectResolver mediaResolver;

    private final AtomicBoolean running = new AtomicBoolean(false);

    public record Options(boolean dryRun, int batchSize, int maxRows, boolean clearHtml) {
        public static Options of(boolean dryRun, Integer batchSize, Integer maxRows, boolean clearHtml) {
            int batch = batchSize == null || batchSize <= 0 ? 100 : Math.min(batchSize, 500);
            int max = maxRows == null || maxRows <= 0 ? 2000 : Math.min(maxRows, 20000);
            return new Options(dryRun, batch, max, clearHtml);
        }
    }

    public record Counters(int scanned, int uploaded, int skipped, int failed, int cleared, long bytesFreed) {
        static Counters zero() {
            return new Counters(0, 0, 0, 0, 0, 0L);
        }

        Counters add(Counters other) {
            return new Counters(scanned + other.scanned, uploaded + other.uploaded,
                    skipped + other.skipped, failed + other.failed, cleared + other.cleared,
                    bytesFreed + other.bytesFreed);
        }
    }

    public record Report(boolean dryRun, boolean clearHtml, boolean storageEnabled,
                         boolean running, Counters covers, Counters shelfCovers, Counters chapters,
                         Counters segments, Counters articleHtml, int htmlCleared, long base64Bytes,
                         List<String> warnings) {
    }

    /** 只读盘点：有多少行、多少字节可迁。 */
    public Map<String, Object> preview() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("storageEnabled", mediaResolver.storageEnabled());
        result.put("running", running.get());
        result.put("covers", count("SELECT count(*) AS rows, coalesce(sum(length(cover_base64)), 0) AS bytes "
                + "FROM novel_article WHERE cover_base64 IS NOT NULL AND cover_base64 <> '' "
                + "AND (cover_object_key IS NULL OR cover_object_key = '')"));
        result.put("shelfCovers", count("SELECT count(*) AS rows, coalesce(sum(length(cover_base64)), 0) AS bytes "
                + "FROM novel_online_shelf WHERE cover_base64 IS NOT NULL AND cover_base64 <> '' "
                + "AND (cover_object_key IS NULL OR cover_object_key = '')"));
        // V31 起 novel_chapter 不再有 content_html，章节级迁移已无对象；保留该键仅为兼容旧调用方。
        result.put("chapters", Map.of("rows", 0, "bytes", 0));
        // V31/V32 起章节、整本、分段的 content_html 列都已删除，只剩分段表的兼容键。
        result.put("segments", count("SELECT 0 AS rows, 0 AS bytes"));
        result.put("articleHtml", count("SELECT 0 AS rows, 0 AS bytes"));
        result.put("alreadyMigrated", count("SELECT count(*) AS rows, 0 AS bytes FROM novel_chapter "
                + "WHERE image_object_keys IS NOT NULL AND image_object_keys <> ''"));
        return result;
    }

    public Report run(Options options) {
        if (!mediaResolver.storageEnabled()) {
            return new Report(options.dryRun(), options.clearHtml(), false, running.get(),
                    Counters.zero(), Counters.zero(), Counters.zero(), Counters.zero(), Counters.zero(),
                    0, 0, List.of("media.s3 未启用（MEDIA_S3_ENABLED / endpoint / access-key / secret-key），迁移未执行"));
        }
        if (!running.compareAndSet(false, true)) {
            return new Report(options.dryRun(), options.clearHtml(), true, true,
                    Counters.zero(), Counters.zero(), Counters.zero(), Counters.zero(), Counters.zero(),
                    0, 0, List.of("已有迁移任务在执行，请稍后重试"));
        }
        List<String> warnings = new ArrayList<>();
        int htmlCleared = 0;
        long base64Bytes = 0;
        try {
            Counters covers = migrateCovers(options, warnings);
            base64Bytes += covers.bytesFreed();
            Counters shelf = migrateShelfCovers(options, warnings);
            base64Bytes += shelf.bytesFreed();
            // V31/V32：章节、整本、分段的 content_html / content_markdown 列都已删除，
            // 这里只剩封面（novel_article / novel_online_shelf）需要迁移。
            Counters chapters = Counters.zero();
            Counters segments = Counters.zero();
            Counters articleHtml = Counters.zero();
            log.info("媒体迁移完成 dryRun={} clearHtml={} covers={} shelf={} chapters={} segments={} articleHtml={}",
                    options.dryRun(), options.clearHtml(), covers, shelf, chapters, segments, articleHtml);
            return new Report(options.dryRun(), options.clearHtml(), true, false,
                    covers, shelf, chapters, segments, articleHtml, htmlCleared, base64Bytes, warnings);
        } finally {
            running.set(false);
        }
    }

    // ------------------------------------------------------------------ 封面

    private Counters migrateCovers(Options options, List<String> warnings) {
        return migrateCoverRows(options, warnings, "novel_article", "novel-cover");
    }

    private Counters migrateShelfCovers(Options options, List<String> warnings) {
        return migrateCoverRows(options, warnings, "novel_online_shelf", "shelf-cover");
    }

    private Counters migrateCoverRows(Options options, List<String> warnings, String table, String ownerType) {
        int scanned = 0;
        int uploaded = 0;
        int failed = 0;
        long bytesFreed = 0;
        long lastId = 0;
        while (scanned < options.maxRows()) {
            int limit = Math.min(options.batchSize(), options.maxRows() - scanned);
            List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                    "SELECT id, cover_base64, cover_mime_type FROM " + table
                            + " WHERE id > ? AND cover_base64 IS NOT NULL AND cover_base64 <> ''"
                            + " AND (cover_object_key IS NULL OR cover_object_key = '')"
                            + " ORDER BY id LIMIT ?", lastId, limit);
            if (rows.isEmpty()) break;
            for (Map<String, Object> row : rows) {
                long id = ((Number) row.get("id")).longValue();
                lastId = id;
                scanned++;
                String raw = str(row.get("cover_base64"));
                byte[] data = decodeCover(raw);
                if (data == null || data.length == 0) {
                    failed++;
                    warnings.add(table + "#" + id + " 封面 base64 解码失败，已跳过");
                    continue;
                }
                if (options.dryRun()) {
                    uploaded++;
                    continue;
                }
                try {
                    String mime = str(row.get("cover_mime_type"));
                    if (mime.isBlank()) mime = detectMime(raw);
                    ImageObjectKey key = mediaResolver.store(data, mime, ownerType, String.valueOf(id),
                            extensionOf(mime), null, 1);
                    if (key.objectKey() == null) {
                        failed++;
                        warnings.add(table + "#" + id + " 封面上传失败：" + key.resolver());
                        continue;
                    }
                    jdbcTemplate.update("UPDATE " + table + " SET cover_object_key = ?, cover_base64 = NULL "
                            + "WHERE id = ?", key.objectKey(), id);
                    uploaded++;
                    bytesFreed += data.length;
                } catch (Exception e) {
                    failed++;
                    warnings.add(table + "#" + id + " 封面迁移异常：" + e.getMessage());
                }
            }
        }
        return new Counters(scanned, uploaded, 0, failed, 0, bytesFreed);
    }

    // ------------------------------------------------------------------ 工具

    private Map<String, Object> count(String sql) {
        try {
            Map<String, Object> row = jdbcTemplate.queryForMap(sql);
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("rows", ((Number) row.getOrDefault("rows", 0)).longValue());
            Object bytes = row.get("bytes");
            result.put("bytes", bytes == null ? 0L : ((Number) bytes).longValue());
            return result;
        } catch (Exception e) {
            return Map.of("rows", 0L, "bytes", 0L, "error", e.getMessage());
        }
    }

    private static byte[] decodeCover(String raw) {
        if (raw == null || raw.isBlank()) return null;
        if (raw.startsWith("data:")) {
            return decodeBase64(raw.substring(raw.indexOf(',') + 1));
        }
        return decodeBase64(raw);
    }

    private static byte[] decodeBase64(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return Base64.getMimeDecoder().decode(value.replaceAll("\\s", ""));
        } catch (Exception e) {
            return null;
        }
    }

    private static String detectMime(String raw) {
        if (raw != null && raw.startsWith("data:")) {
            int semi = raw.indexOf(';');
            if (semi > 5) return raw.substring(5, semi);
        }
        return "image/jpeg";
    }

    private static String extensionOf(String mime) {
        String value = mime == null ? "" : mime.toLowerCase();
        if (value.contains("png")) return "png";
        if (value.contains("webp")) return "webp";
        if (value.contains("gif")) return "gif";
        if (value.contains("svg")) return "svg";
        if (value.contains("bmp")) return "bmp";
        return "jpg";
    }

    private static boolean hasText(Object value) {
        return value != null && !value.toString().isBlank();
    }

    private static String str(Object value) {
        return value == null ? "" : value.toString();
    }

    private static String encode(String value) {
        return java.net.URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8);
    }
}
