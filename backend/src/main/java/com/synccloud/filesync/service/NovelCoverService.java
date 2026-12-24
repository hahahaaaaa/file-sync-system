package com.synccloud.filesync.service;

import com.synccloud.filesync.client.UaaReadWorkerClient;
import com.synccloud.filesync.media.MediaObjectStorage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 小说封面统一出口：列表卡片通过 GET /novels/{id}/cover 直接拿图片字节，
 * 存量 cover_base64 由后台批量任务补齐。
 *
 * 图片下载统一委托 Go worker（POST /internal/image/download）：
 * worker 复用采集侧 uaa.DownloadImage（imageContentType + sha256 + 不设大小上限），
 * 代理由后端按小说 site_code 经 CrawlerReadProxyProvider 解析后随内部请求下发，
 * 与采集链路同一套代理优先级，后端不再自己建 HttpClient（避免重复实现与环境变量代理混入）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NovelCoverService {

    private static final int BATCH_SIZE = 100;
    private static final int DEFAULT_CONCURRENCY = 6;
    private static final int MAX_CONCURRENCY = 16;

    /** 端点输出：原始图片字节 + 规范化 MIME。 */
    public record CoverPayload(byte[] bytes, String contentType) {
    }

    private record CoverRow(String base64, String mime, String url, String siteCode, String objectKey) {
    }

    private record Candidate(long id, String url, String siteCode) {
    }

    /** worker 下载结果：字节、MIME、worker 侧已算好的 sha256。 */
    private record Downloaded(byte[] bytes, String mime, String hash) {
    }

    private final JdbcTemplate jdbcTemplate;
    private final MediaObjectStorage mediaObjectStorage;
    private final UaaReadWorkerClient workerClient;
    private final CrawlerReadProxyProvider readProxyProvider;

    /** 已在排队/执行中的懒回填 articleId（去重，避免一屏里同一本书重复提交）。 */
    private final java.util.Set<Long> pendingBackfill = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** 懒回填专用线程池：只 2 路，别和采集/阅读抢 CDN 与图片预算。 */
    private final ExecutorService lazyBackfillExecutor = Executors.newFixedThreadPool(2, runnable -> {
        Thread thread = new Thread(runnable, "novel-cover-lazy");
        thread.setDaemon(true);
        return thread;
    });

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean stopRequested = new AtomicBoolean(false);
    private final AtomicLong total = new AtomicLong();
    private final AtomicLong scanned = new AtomicLong();
    private final AtomicLong succeeded = new AtomicLong();
    private final AtomicLong failed = new AtomicLong();
    private volatile String lastError;
    private volatile Instant startedAt;
    private volatile Instant finishedAt;
    private volatile String siteFilter;
    /** 诊断：待回填站点 -> 实际解析到的代理摘要 / DIRECT，绝不含代理密码。 */
    private volatile Map<String, String> siteProxies = Map.of();

    /**
     * 读封面字节：只返回**已落库**的内容（silo object key 或存量 base64）。
     *
     * <p>未回填时**不再同步下载**：漫画/CDN 单张 1~3MB、直连 7~11s，书库一屏 20 张卡会把
     * Tomcat 线程和图片预算全占住（页面看起来"很卡、接口很久"）。现在改为提交后台懒回填
     * 并立即返回 404，前端按既有逻辑回落到图片代理；回填完成后下次请求直接读 silo。</p>
     */
    public Optional<CoverPayload> loadCover(long articleId) {
        return loadCover(articleId, false);
    }

    Optional<CoverPayload> loadCoverForExport(long articleId) {
        return loadCover(articleId, true);
    }

    private Optional<CoverPayload> loadCover(long articleId, boolean forExport) {
        CoverRow row = readRow(articleId);
        if (row == null) return Optional.empty();
        byte[] fromObject = readObject(row.objectKey());
        if (fromObject != null && fromObject.length > 0) {
            return Optional.of(new CoverPayload(fromObject, mimeOf(row.mime(), fromObject)));
        }
        byte[] stored = decode(row.base64());
        if (stored != null && stored.length > 0) {
            return Optional.of(new CoverPayload(stored, mimeOf(row.mime(), stored)));
        }
        if (row.url() == null || row.url().isBlank()) return Optional.empty();
        // 导出必须在封包前拿到图片，沿用 worker 下载和站点代理。
        if (forExport) {
            Downloaded image = download(row.url(), row.siteCode());
            return Optional.of(new CoverPayload(image.bytes(), mimeOf(image.mime(), image.bytes())));
        }
        scheduleLazyBackfill(articleId, row.url(), row.siteCode());
        return Optional.empty();
    }

    /** 后台懒回填：同一 articleId 只排一次，最多 2 个并发，失败只记日志。 */
    private void scheduleLazyBackfill(long articleId, String url, String siteCode) {
        if (!pendingBackfill.add(articleId)) {
            return;
        }
        try {
            lazyBackfillExecutor.execute(() -> {
                try {
                    Downloaded image = download(url, siteCode);
                    writeBack(articleId, image);
                    log.info("封面懒回填完成 articleId={} site={} bytes={}", articleId, siteCode, image.bytes().length);
                } catch (Exception e) {
                    log.warn("封面懒回填失败 articleId={} site={} coverUrl={} err={}",
                            articleId, siteCode, url, e.getMessage());
                } finally {
                    pendingBackfill.remove(articleId);
                }
            });
        } catch (Exception e) {
            pendingBackfill.remove(articleId);
            log.warn("封面懒回填提交失败 articleId={}: {}", articleId, e.getMessage());
        }
    }

    /**
     * 启动后台批量回填。siteCode 为空表示全部站点；limit<=0 表示全部；
     * concurrency 默认 6、上限 16。重复启动直接返回当前进度。
     */
    public Map<String, Object> startBackfill(Integer limit, Integer concurrency, String siteCode) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (!running.compareAndSet(false, true)) {
            result.put("started", false);
            result.put("reason", "封面回填任务已在运行");
            result.put("progress", progress());
            return result;
        }
        stopRequested.set(false);
        scanned.set(0);
        succeeded.set(0);
        failed.set(0);
        lastError = null;
        startedAt = Instant.now();
        finishedAt = null;
        siteFilter = (siteCode == null || siteCode.isBlank()) ? null : siteCode.trim();
        total.set(countPending());
        siteProxies = resolveSiteProxies();
        log.info("封面回填启动 site={} total={} proxies={}", siteFilter, total.get(), siteProxies);
        int maxItems = (limit == null || limit <= 0) ? Integer.MAX_VALUE : limit;
        int workers = (concurrency == null || concurrency <= 0)
                ? DEFAULT_CONCURRENCY : Math.min(concurrency, MAX_CONCURRENCY);
        Thread worker = new Thread(() -> runBackfill(maxItems, workers), "novel-cover-backfill");
        worker.setDaemon(true);
        worker.start();
        result.put("started", true);
        result.put("progress", progress());
        return result;
    }

    /** 请求停止（当前批次跑完后退出，不中断已提交的下载）。 */
    public Map<String, Object> stopBackfill() {
        stopRequested.set(true);
        return progress();
    }

    public Map<String, Object> progress() {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("running", running.get());
        state.put("stopRequested", stopRequested.get());
        state.put("site", siteFilter);
        state.put("total", total.get());
        state.put("scanned", scanned.get());
        state.put("succeeded", succeeded.get());
        state.put("failed", failed.get());
        state.put("lastError", lastError);
        state.put("siteProxies", siteProxies);
        state.put("startedAt", startedAt == null ? null : startedAt.toString());
        state.put("finishedAt", finishedAt == null ? null : finishedAt.toString());
        return state;
    }

    /**
     * 按 id 游标分页扫描 cover_base64 IS NULL AND cover_url IS NOT NULL。
     * 用游标而不是 offset：失败记录仍符合筛选条件，offset 会漏数据甚至死循环；
     * 游标保证每条只处理一次，任务可反复执行且幂等。
     */
    private void runBackfill(int maxItems, int workers) {
        ExecutorService pool = Executors.newFixedThreadPool(workers);
        long cursor = 0;
        long processed = 0;
        try {
            while (!stopRequested.get() && processed < maxItems) {
                int size = (int) Math.min(BATCH_SIZE, maxItems - processed);
                List<Candidate> candidates = findPending(cursor, size);
                if (candidates.isEmpty()) break;
                cursor = candidates.get(candidates.size() - 1).id();
                List<Callable<Boolean>> tasks = new ArrayList<>(candidates.size());
                for (Candidate candidate : candidates) {
                    tasks.add(() -> backfillOne(candidate));
                }
                for (Future<Boolean> future : pool.invokeAll(tasks)) {
                    try {
                        if (Boolean.TRUE.equals(future.get())) succeeded.incrementAndGet();
                        else failed.incrementAndGet();
                    } catch (Exception e) {
                        failed.incrementAndGet();
                        lastError = e.getMessage();
                    }
                }
                scanned.addAndGet(candidates.size());
                processed += candidates.size();
                log.info("封面回填进度 site={} scanned={} succeeded={} failed={}",
                        siteFilter, scanned.get(), succeeded.get(), failed.get());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            lastError = "回填任务被中断";
        } catch (Exception e) {
            lastError = e.getMessage();
            log.error("封面回填异常 err={}", e.getMessage(), e);
        } finally {
            pool.shutdownNow();
            finishedAt = Instant.now();
            running.set(false);
            log.info("封面回填结束 site={} scanned={} succeeded={} failed={} stopped={}",
                    siteFilter, scanned.get(), succeeded.get(), failed.get(), stopRequested.get());
        }
    }

    private boolean backfillOne(Candidate candidate) {
        try {
            Downloaded image = download(candidate.url(), candidate.siteCode());
            // writeBack 带「cover_base64 仍为空」条件，并发写入时不会互相覆盖。
            writeBack(candidate.id(), image);
            return true;
        } catch (Exception e) {
            lastError = e.getMessage();
            log.warn("封面回填失败 articleId={} site={} coverUrl={} err={}",
                    candidate.id(), candidate.siteCode(), candidate.url(), e.getMessage());
            return false;
        }
    }

    /** 委托 worker 下载；代理按 siteCode 由 UaaReadWorkerClient 解析并随内部请求下发。 */
    private Downloaded download(String url, String siteCode) {
        // Referer / 代理都由 UaaReadWorkerClient 按 URL 与 siteCode 统一推导并下发。
        Map<String, Object> response = workerClient.downloadImage(url, siteCode, null, null);
        String base64 = str(response.get("base64"));
        if (base64 == null || base64.isBlank()) {
            throw new IllegalStateException("worker 返回空图片数据");
        }
        byte[] bytes = Base64.getDecoder().decode(base64.replaceAll("\\s", ""));
        if (bytes.length == 0) {
            throw new IllegalStateException("worker 返回图片内容为空");
        }
        return new Downloaded(bytes, str(response.get("mimeType")), str(response.get("hash")));
    }

    /** 诊断用：列出待回填站点各自实际解析到的代理摘要，不含认证信息。 */
    private Map<String, String> resolveSiteProxies() {
        Map<String, String> result = new LinkedHashMap<>();
        for (String site : listPendingSites()) {
            try {
                CrawlerReadProxyProvider.ReadProxy proxy = readProxyProvider.resolve(site);
                result.put(site, proxy == null ? "DIRECT" : proxy.summary() + " / " + proxy.source());
            } catch (Exception e) {
                result.put(site, "解析失败: " + e.getMessage());
            }
        }
        return result;
    }

    private byte[] readObject(String objectKey) {
        if (objectKey == null || objectKey.isBlank() || mediaObjectStorage == null
                || !mediaObjectStorage.enabled()) {
            return null;
        }
        try {
            MediaObjectStorage.MediaObject object = mediaObjectStorage.get(objectKey);
            return object == null ? null : object.data();
        } catch (Exception e) {
            log.warn("封面对象读取失败 key={}: {}", objectKey, e.getMessage());
            return null;
        }
    }

    private CoverRow readRow(long id) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT cover_base64, cover_mime_type, cover_url, site_code, cover_object_key "
                        + "FROM novel_article WHERE id = ?", id);
        if (rows.isEmpty()) return null;
        Map<String, Object> row = rows.get(0);
        return new CoverRow(str(row.get("cover_base64")), str(row.get("cover_mime_type")),
                str(row.get("cover_url")), str(row.get("site_code")), str(row.get("cover_object_key")));
    }

    private List<String> listPendingSites() {
        String sql = "SELECT DISTINCT site_code FROM novel_article "
                + "WHERE (cover_base64 IS NULL OR cover_base64 = '') "
                + "AND (cover_object_key IS NULL OR cover_object_key = '') "
                + "AND cover_url IS NOT NULL AND cover_url <> '' "
                + (siteFilter == null ? "" : "AND site_code = ? ") + "ORDER BY site_code";
        return siteFilter == null
                ? jdbcTemplate.queryForList(sql, String.class)
                : jdbcTemplate.queryForList(sql, String.class, siteFilter);
    }

    private long countPending() {
        String sql = "SELECT COUNT(*) FROM novel_article WHERE (cover_base64 IS NULL OR cover_base64 = '') "
                + "AND (cover_object_key IS NULL OR cover_object_key = '') "
                + "AND cover_url IS NOT NULL AND cover_url <> '' "
                + (siteFilter == null ? "" : "AND site_code = ?");
        Long count = siteFilter == null
                ? jdbcTemplate.queryForObject(sql, Long.class)
                : jdbcTemplate.queryForObject(sql, Long.class, siteFilter);
        return count == null ? 0 : count;
    }

    private List<Candidate> findPending(long afterId, int size) {
        String sql = "SELECT id, cover_url, site_code FROM novel_article WHERE id > ? "
                + "AND (cover_base64 IS NULL OR cover_base64 = '') AND (cover_object_key IS NULL OR cover_object_key = '') "
                + "AND cover_url IS NOT NULL AND cover_url <> '' "
                + (siteFilter == null ? "" : "AND site_code = ? ") + "ORDER BY id LIMIT ?";
        List<Object> args = new ArrayList<>();
        args.add(afterId);
        if (siteFilter != null) args.add(siteFilter);
        args.add(size);
        return jdbcTemplate.query(sql,
                (rs, rowNum) -> new Candidate(rs.getLong("id"), rs.getString("cover_url"), rs.getString("site_code")),
                args.toArray());
    }

    private int writeBack(long id, Downloaded image) {
        String mime = mimeOf(image.mime(), image.bytes());
        String hash = image.hash() == null ? sha256(image.bytes()) : image.hash();
        // 有对象存储就写 silo（只存 object key），避免把几 MB 的 base64 又灌回 PG；
        // 没启用时退回 base64（历史口径）。
        if (mediaObjectStorage.enabled()) {
            try {
                String key = mediaObjectStorage.put(image.bytes(), mime, "novel-cover",
                        String.valueOf(id), extensionOf(mime));
                return jdbcTemplate.update(
                        "UPDATE novel_article SET cover_object_key = ?, cover_mime_type = ?, "
                                + "cover_size_bytes = ?, cover_hash = ?, cover_base64 = NULL "
                                + "WHERE id = ? AND (cover_object_key IS NULL OR cover_object_key = '')",
                        key, mime, image.bytes().length, hash, id);
            } catch (Exception e) {
                log.warn("封面上传对象存储失败，退回 base64 articleId={}: {}", id, e.getMessage());
            }
        }
        return jdbcTemplate.update(
                "UPDATE novel_article SET cover_base64 = ?, cover_mime_type = ?, cover_size_bytes = ?, cover_hash = ? "
                        + "WHERE id = ? AND (cover_base64 IS NULL OR cover_base64 = '') "
                                + "AND (cover_object_key IS NULL OR cover_object_key = '')",
                Base64.getEncoder().encodeToString(image.bytes()), mime,
                image.bytes().length, hash, id);
    }

    /** MIME → 对象 key 扩展名；未知按 jpg（封面几乎都是这几种）。 */
    private static String extensionOf(String mime) {
        String lower = mime == null ? "" : mime.toLowerCase();
        if (lower.contains("webp")) return "webp";
        if (lower.contains("png")) return "png";
        if (lower.contains("gif")) return "gif";
        if (lower.contains("avif")) return "avif";
        if (lower.contains("bmp")) return "bmp";
        return "jpg";
    }

    private static byte[] decode(String raw) {        if (raw == null || raw.isBlank()) return null;
        String pure = raw;
        if (pure.startsWith("data:")) {
            int comma = pure.indexOf(',');
            if (comma < 0) return null;
            pure = pure.substring(comma + 1);
        }
        try {
            return Base64.getDecoder().decode(pure.replaceAll("\\s", ""));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** 存量数据 MIME 可能缺失或是 application/octet-stream，按文件头兜底识别。 */
    private static String mimeOf(String stored, byte[] b) {
        if (stored != null && stored.toLowerCase().startsWith("image/")) {
            return stored.split(";")[0].trim().toLowerCase();
        }
        if (b.length >= 3 && (b[0] & 0xff) == 0xFF && (b[1] & 0xff) == 0xD8 && (b[2] & 0xff) == 0xFF) {
            return "image/jpeg";
        }
        if (b.length >= 8 && (b[0] & 0xff) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') {
            return "image/png";
        }
        if (b.length >= 6 && b[0] == 'G' && b[1] == 'I' && b[2] == 'F') return "image/gif";
        if (b.length >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') return "image/webp";
        if (b.length >= 2 && b[0] == 'B' && b[1] == 'M') return "image/bmp";
        if (b.length >= 12 && b[4] == 'f' && b[5] == 't' && b[6] == 'y' && b[7] == 'p') return "image/avif";
        return "image/jpeg";
    }

    private static String sha256(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
    }

    private static String str(Object value) {
        return value == null ? null : String.valueOf(value);
    }
}
