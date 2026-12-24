package com.synccloud.filesync.reader.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.synccloud.filesync.backup.BackupAccountRef;
import com.synccloud.filesync.backup.BackupAccountResolver;
import com.synccloud.filesync.backup.BackupPathPolicy;
import com.synccloud.filesync.backup.BackupRestorePlanner;
import com.synccloud.filesync.backup.BackupRetentionService;
import com.synccloud.filesync.backup.dto.RemotePackage;
import com.synccloud.filesync.backup.dto.RemotePackagePage;
import com.synccloud.filesync.backup.dto.RestorePreview;
import com.synccloud.filesync.backup.dto.RestoreSelection;
import com.synccloud.filesync.entity.BackupRecord;
import com.synccloud.filesync.reader.dto.ReaderBackupReport;
import com.synccloud.filesync.repository.BackupRecordRepository;
import com.synccloud.filesync.service.CrawlerRuleService;
import com.synccloud.filesync.storage.StorageAccount;
import com.synccloud.filesync.storage.StorageClientFactory;
import com.synccloud.filesync.storage.StorageListResult;
import com.synccloud.filesync.storage.StorageObject;
import com.synccloud.filesync.storage.StorageProvider;
import com.synccloud.filesync.storage.StorageProviderClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 备份 / 恢复服务（v3）。
 *
 * <p>相较旧版的三处变化：
 * <ol>
 *   <li>远端目标不再硬编码 WEBDAV：所有已启用云账户（115 / 百度 / OSS / COS / S3 / WebDAV）统一下拉任选；</li>
 *   <li>备份包升级到 version=3，新增「采集规则」与 meta.contentHash，向前兼容 v2 / 旧对象 / legado 数组；</li>
 *   <li>恢复改为「差异预览 + 逐类 / 逐组 / 逐条勾选」，未勾选的类别默认不写入。</li>
 * </ol>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReaderBackupService {

    public static final String FORMAT = "fss-reader-backup";
    public static final int CURRENT_VERSION = 3;
    public static final int MIN_SUPPORTED_VERSION = 1;
    private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    private static final List<String> RULE_GROUPS = List.of("REPLACE", "TOC", "PATTERN");

    private final JdbcTemplate jdbcTemplate;
    private final StorageClientFactory clientFactory;
    private final BackupAccountResolver accountResolver;
    private final BackupPathPolicy pathPolicy;
    private final BackupRetentionService retentionService;
    private final BackupRestorePlanner restorePlanner;
    private final CrawlerRuleService crawlerRuleService;
    private final BackupRecordRepository backupRecordRepository;
    private final ObjectMapper mapper = new ObjectMapper();

    // ------------------------------------------------------------------ 导出

    /** 导出 v2 兼容入口：默认按手动、无分类导出。 */
    public String exportJson() {
        return exportJson("MANUAL", null);
    }

    public String exportJson(String triggerType, String category) {
        ObjectNode root = buildPackage(triggerType, category);
        try {
            return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(root);
        } catch (Exception e) {
            throw new ReaderEngineException(ReaderEngineErrorCode.PARSE, "备份包序列化失败: " + e.getMessage(), e);
        }
    }

    public byte[] exportBytes(String triggerType, String category) {
        return exportJson(triggerType, category).getBytes(StandardCharsets.UTF_8);
    }

    private ObjectNode buildPackage(String triggerType, String category) {
        ObjectNode root = mapper.createObjectNode();
        root.put("format", FORMAT);
        root.put("version", CURRENT_VERSION);
        root.put("exportedAt", Instant.now().toString());

        ObjectNode bookSourcesHolder = mapper.createObjectNode();
        ArrayNode bookSources = bookSourcesHolder.putArray("bookSources");
        for (String rule : jdbcTemplate.queryForList(
                "SELECT rule_json FROM crawler_book_source ORDER BY id", String.class)) {
            if (rule == null || rule.isBlank()) continue;
            try {
                bookSources.add(mapper.readTree(rule));
            } catch (Exception ignored) {
                // 单条历史规则损坏不影响整体导出
            }
        }

        ObjectNode rssHolder = mapper.createObjectNode();
        ArrayNode rssSources = rssHolder.putArray("rssSources");
        for (Map<String, Object> row : jdbcTemplate.queryForList(
                "SELECT source_url, name, source_json, enabled FROM rss_source ORDER BY id")) {
            ObjectNode node = rssSources.addObject();
            node.put("sourceUrl", str(row.get("source_url")));
            node.put("name", str(row.get("name")));
            node.put("sourceJson", str(row.get("source_json")));
            node.put("enabled", truthy(row.get("enabled")));
        }

        ObjectNode shelfHolder = mapper.createObjectNode();
        ArrayNode shelf = shelfHolder.putArray("shelf");
        for (Map<String, Object> row : jdbcTemplate.queryForList(
                "SELECT book_url, book_source_id, article_id, group_name, sort_order, "
                        + "custom_cover_url, use_replace_rule FROM novel_online_shelf ORDER BY id")) {
            ObjectNode node = shelf.addObject();
            node.put("bookUrl", str(row.get("book_url")));
            node.put("bookSourceId", number(row.get("book_source_id")));
            node.put("articleId", number(row.get("article_id")));
            node.put("groupName", str(row.get("group_name")));
            node.put("sortOrder", number(row.get("sort_order")));
            node.put("customCoverUrl", str(row.get("custom_cover_url")));
            node.put("useReplaceRule", truthy(row.get("use_replace_rule")));
        }

        ObjectNode engineConfig = mapper.createObjectNode();
        List<String> profiles = jdbcTemplate.queryForList(
                "SELECT browser_profile_id FROM reader_engine_config WHERE id = 1", String.class);
        if (!profiles.isEmpty()) engineConfig.put("browserProfileId", profiles.get(0));

        ObjectNode crawlerRules = buildCrawlerRules();

        root.set("bookSources", bookSources);
        root.set("rssSources", rssSources);
        root.set("shelf", shelf);
        root.set("engineConfig", engineConfig);
        root.set("crawlerRules", crawlerRules);

        String contentHash = contentHash(bookSources, rssSources, shelf, engineConfig, crawlerRules);
        ObjectNode meta = root.putObject("meta");
        meta.put("schemaVersion", CURRENT_VERSION);
        meta.put("contentHash", "sha256:" + contentHash);
        meta.put("category", category == null || category.isBlank() ? "FULL" : category);
        meta.put("triggerType", triggerType == null || triggerType.isBlank() ? "MANUAL" : triggerType);
        meta.put("exportedBy", "file-sync-system");
        return root;
    }

    /** 采集规则来自 CrawlerRuleService 管理的 3 个本地 JSON（不是 DB 表）。 */
    private ObjectNode buildCrawlerRules() {
        ObjectNode rules = mapper.createObjectNode();
        for (String group : RULE_GROUPS) {
            ObjectNode node = rules.putObject(group);
            node.put("file", crawlerRuleService.exportFilename(group));
            ArrayNode array = node.putArray("rules");
            try {
                for (Map<String, Object> rule : crawlerRuleService.listRules(group)) {
                    array.add(mapper.valueToTree(rule));
                }
            } catch (Exception e) {
                log.warn("读取采集规则失败 group={}: {}", group, e.getMessage());
            }
        }
        return rules;
    }

    private String contentHash(JsonNode... nodes) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (JsonNode node : nodes) {
                digest.update(mapper.writeValueAsBytes(node));
            }
            byte[] bytes = digest.digest();
            StringBuilder hex = new StringBuilder();
            for (byte b : bytes) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (Exception e) {
            return "0".repeat(64);
        }
    }

    // ------------------------------------------------------------------ 账户与远端

    public List<BackupAccountRef> accounts() {
        return accountResolver.listAllEnabled();
    }

    /**
     * 导出并上传到选定账户。key 为空时由路径策略生成：默认 {@code reader-backups/}、不分目录。
     * 上传成功后执行保留策略（保留最近 N 份）。
     */
    public ReaderBackupReport.UploadResult upload(String accountRef, String key, String prefix,
                                                  Boolean accountSegmentEnabled, Boolean dateSegmentEnabled,
                                                  Integer retentionCount) {
        BackupAccountRef ref = accountResolver.require(accountRef);
        StorageProvider provider = accountResolver.providerOf(ref);
        StorageAccount account = accountResolver.resolve(ref);
        StorageProviderClient client = clientFactory.get(provider);

        byte[] bytes = exportBytes("MANUAL", null);
        String hash = sha256(bytes);
        LocalDateTime now = LocalDateTime.now();
        String normalizedPrefix = pathPolicy.normalizePrefix(prefix);
        String target = key == null || key.isBlank()
                ? pathPolicy.buildKey(normalizedPrefix,
                Boolean.TRUE.equals(accountSegmentEnabled), Boolean.TRUE.equals(dateSegmentEnabled),
                pathPolicy.safeSegment(ref.displayName(), ref.accountRef()), now, hash)
                : key.trim();

        List<String> warnings = new ArrayList<>();
        try {
            uploadWithRetry(client, account, bytes, target, 3, 2000);
        } catch (Exception e) {
            saveRecord(ref, provider, target, (long) bytes.length, hash, "MANUAL", "FAILED", e.getMessage());
            throw new ReaderEngineException(ReaderEngineErrorCode.NETWORK,
                    "备份上传失败（" + provider + "）: " + e.getMessage(), e);
        }

        int retention = retentionCount == null ? 10 : Math.max(0, retentionCount);
        List<String> deleted = retentionService.apply(ref, normalizedPrefix, retention, warnings);
        saveRecord(ref, provider, target, (long) bytes.length, hash, "MANUAL", "SUCCESS", null);

        String message = "已上传到 " + provider + "（" + ref.displayName() + "）";
        if (!deleted.isEmpty()) {
            message += "，已清理 " + deleted.size() + " 份旧包";
        }
        return new ReaderBackupReport.UploadResult(target, bytes.length, message, warnings);
    }

    private void uploadWithRetry(StorageProviderClient client, StorageAccount account, byte[] bytes,
                                 String key, int maxAttempts, long baseBackoffMs) throws Exception {
        Exception last = null;
        int attempts = Math.max(1, maxAttempts);
        for (int i = 0; i < attempts; i++) {
            try {
                client.uploadStream(account, new ByteArrayInputStream(bytes), bytes.length, key);
                return;
            } catch (Exception e) {
                last = e;
                if (i < attempts - 1) {
                    long sleep = baseBackoffMs * (1L << i);
                    log.warn("备份上传失败，{}ms 后重试（{}/{}）: {}", sleep, i + 1, attempts, e.getMessage());
                    try {
                        Thread.sleep(sleep);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw e;
                    }
                }
            }
        }
        throw last == null ? new IllegalStateException("上传失败") : last;
    }

    public RemotePackagePage listRemote(String accountRef, String prefix, int page, int size, String marker) {
        BackupAccountRef ref = accountResolver.require(accountRef);
        StorageProvider provider = accountResolver.providerOf(ref);
        StorageAccount account = accountResolver.resolve(ref);
        StorageProviderClient client = clientFactory.get(provider);

        int safePage = Math.max(1, page);
        int safeSize = Math.min(100, Math.max(1, size));
        String normalizedPrefix = pathPolicy.normalizePrefix(prefix);
        try {
            StorageListResult result = client.list(account, normalizedPrefix, "/", marker, safeSize);
            List<RemotePackage> items = new ArrayList<>();
            if (result != null && result.getObjects() != null) {
                List<StorageObject> objects = new ArrayList<>(result.getObjects());
                objects.sort((a, b) -> {
                    LocalDateTime ta = a.getLastModified() == null ? LocalDateTime.MIN : a.getLastModified();
                    LocalDateTime tb = b.getLastModified() == null ? LocalDateTime.MIN : b.getLastModified();
                    return tb.compareTo(ta);
                });
                for (StorageObject object : objects) {
                    if (object.getKey() == null || !object.getKey().toLowerCase().endsWith(".json")) {
                        continue;
                    }
                    items.add(toRemotePackage(client, account, object, ref, provider));
                }
            }
            String nextMarker = result == null ? null : result.getNextMarker();
            boolean hasMore = result != null && result.isTruncated();
            long total = hasMore ? -1 : (long) safePage * safeSize - safeSize + items.size();
            return new RemotePackagePage(items, safePage, safeSize, total, nextMarker, hasMore);
        } catch (Exception e) {
            throw new ReaderEngineException(ReaderEngineErrorCode.NETWORK,
                    "列远端备份包失败（" + provider + "）: " + e.getMessage(), e);
        }
    }

    private RemotePackage toRemotePackage(StorageProviderClient client, StorageAccount account,
                                          StorageObject object, BackupAccountRef ref, StorageProvider provider) {
        String fileName = object.getKey().contains("/")
                ? object.getKey().substring(object.getKey().lastIndexOf('/') + 1)
                : object.getKey();
        String lastModified = object.getLastModified() == null ? null : object.getLastModified().toString();
        String format = FORMAT;
        Integer version = null;
        String contentHash = null;
        String category = null;
        String status = "AVAILABLE";
        Long size = object.getSize();
        // 轻量探测：只解析小于 8MB 的包，避免列表页把大文件全量拉下来
        if (size != null && size > 0 && size <= 8L * 1024 * 1024) {
            try (InputStream in = client.downloadStream(account, object.getKey())) {
                JsonNode root = mapper.readTree(in.readAllBytes());
                format = root.path("format").asText(FORMAT);
                version = root.path("version").isNumber() ? root.path("version").asInt() : null;
                contentHash = trimHash(root.path("meta").path("contentHash").asText(null));
                category = root.path("meta").path("category").asText(null);
            } catch (Exception e) {
                status = "UNREADABLE";
            }
        }
        return new RemotePackage(object.getKey(), fileName, size, humanSize(size), lastModified,
                provider.name(), ref.encode(), ref.displayName(), format, version, contentHash, category, status);
    }

    // ------------------------------------------------------------------ 预览与恢复

    public RestorePreview previewRemote(String accountRef, String key) {
        return preview(downloadPackage(accountRef, key));
    }

    public RestorePreview preview(String json) {
        JsonNode root = normalizeRoot(parsePackage(json));
        String format = detectFormat(parsePackage(json));
        int version = root.path("version").asInt(1);
        return restorePlanner.preview(root, version, format);
    }

    /** legado 顶层数组包：把数组本身当作 bookSources，其它类别为空。 */
    private JsonNode normalizeRoot(JsonNode root) {
        if (root == null || !root.isArray()) {
            return root;
        }
        ObjectNode wrapper = mapper.createObjectNode();
        wrapper.put("format", "legacy-array");
        wrapper.set("bookSources", root);
        return wrapper;
    }

    /** 兼容旧调用方（测试 / 旧接口）：未传逐类选择时按全类合并执行。 */
    public ReaderBackupReport.Restore restore(String json) {
        return restore(json, null);
    }

    public ReaderBackupReport.Restore restore(String json, RestoreSelection selection) {
        JsonNode parsed = parsePackage(json);
        String format = detectFormat(parsed);
        JsonNode root = normalizeRoot(parsed);
        int version = root.path("version").asInt(1);
        List<String> warnings = new ArrayList<>();
        if (version > CURRENT_VERSION) {
            warnings.add("备份包版本 " + version + " 高于当前程序支持的 " + CURRENT_VERSION + "，已按兼容模式恢复");
        }
        String expectedHash = trimHash(root.path("meta").path("contentHash").asText(null));
        if (expectedHash != null && !expectedHash.equals(contentHashOfSections(root))) {
            warnings.add("备份包内容校验不一致（contentHash），请确认包完整性");
        }
        RestoreSelection effective = selection == null ? restoreSelectionLegacy(root) : selection;
        if (selection == null) {
            warnings.add("未提供逐类选择，已按旧行为全类合并恢复");
        }
        Map<String, Integer> applied = restorePlanner.apply(root, effective, warnings);
        return new ReaderBackupReport.Restore(format,
                applied.getOrDefault(RestoreSelection.CAT_BOOK_SOURCES, 0),
                applied.getOrDefault(RestoreSelection.CAT_RSS_SOURCES, 0),
                applied.getOrDefault(RestoreSelection.CAT_SHELF, 0),
                applied.getOrDefault(RestoreSelection.CAT_ENGINE_CONFIG, 0) > 0,
                applied.getOrDefault(RestoreSelection.CAT_CRAWLER_RULES, 0),
                applied, warnings);
    }

    public ReaderBackupReport.Restore restoreRemote(String accountRef, String key, RestoreSelection selection) {
        return restore(downloadPackage(accountRef, key), selection);
    }

    public String downloadPackage(String accountRef, String key) {
        if (key == null || key.isBlank()) {
            throw new ReaderEngineException(ReaderEngineErrorCode.UNSUPPORTED, "请选择要恢复的备份包");
        }
        BackupAccountRef ref = accountResolver.require(accountRef);
        StorageAccount account = accountResolver.resolve(ref);
        StorageProviderClient client = clientFactory.get(accountResolver.providerOf(ref));
        try (InputStream in = client.downloadStream(account, key)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (ReaderEngineException e) {
            throw e;
        } catch (Exception e) {
            throw new ReaderEngineException(ReaderEngineErrorCode.NETWORK, "下载备份包失败: " + e.getMessage(), e);
        }
    }

    // ------------------------------------------------------------------ 内部工具

    private JsonNode parsePackage(String json) {
        JsonNode root;
        try {
            root = mapper.readTree(json == null ? "" : json);
        } catch (Exception e) {
            throw new ReaderEngineException(ReaderEngineErrorCode.PARSE, "备份包 JSON 解析失败: " + e.getMessage(), e);
        }
        if (root == null || root.isMissingNode() || root.isNull()) {
            throw new ReaderEngineException(ReaderEngineErrorCode.PARSE, "备份包内容为空");
        }
        if (!root.isArray() && !root.has("bookSources")) {
            throw new ReaderEngineException(ReaderEngineErrorCode.PARSE,
                    "无法识别的备份包格式（缺少 bookSources）");
        }
        return root;
    }

    private String detectFormat(JsonNode root) {
        if (root.isArray()) {
            return "legacy-array";
        }
        return root.path("format").asText("legacy-object");
    }

    /** 旧调用方未传选择时保持原有「全类幂等 upsert」行为，避免旧接口静默变成不恢复。 */
    private RestoreSelection restoreSelectionLegacy(JsonNode root) {
        List<String> warnings = new ArrayList<>();
        Map<String, RestoreSelection.Category> categories = new LinkedHashMap<>();
        for (String category : List.of(RestoreSelection.CAT_BOOK_SOURCES, RestoreSelection.CAT_RSS_SOURCES,
                RestoreSelection.CAT_SHELF, RestoreSelection.CAT_ENGINE_CONFIG)) {
            categories.put(category, new RestoreSelection.Category(
                    RestoreSelection.MODE_MERGE, null, null, null));
        }
        if (root.path("crawlerRules").isObject() && !root.path("crawlerRules").isEmpty()) {
            categories.put(RestoreSelection.CAT_CRAWLER_RULES, new RestoreSelection.Category(
                    RestoreSelection.MODE_MERGE, null, null, null));
        }
        return new RestoreSelection(categories);
    }

    private String contentHashOfSections(JsonNode root) {
        JsonNode bookSources = root.path("bookSources");
        JsonNode rss = root.path("rssSources");
        JsonNode shelf = root.path("shelf");
        JsonNode engine = root.path("engineConfig");
        JsonNode rules = root.path("crawlerRules");
        return contentHash(bookSources, rss, shelf, engine, rules);
    }

    private void saveRecord(BackupAccountRef ref, StorageProvider provider, String key, Long size,
                            String hash, String triggerType, String status, String error) {
        try {
            backupRecordRepository.save(BackupRecord.builder()
                    .accountRef(ref.encode())
                    .provider(provider.name())
                    .remoteKey(key)
                    .sizeBytes(size)
                    .contentHash(hash)
                    .packageVersion(CURRENT_VERSION)
                    .category("FULL")
                    .triggerType(triggerType)
                    .status(status)
                    .errorMessage(error == null ? null : truncate(error, 1000))
                    .build());
        } catch (Exception e) {
            log.warn("写备份记录失败: {}", e.getMessage());
        }
    }

    static String sha256(byte[] bytes) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] out = digest.digest(bytes);
            StringBuilder hex = new StringBuilder();
            for (byte b : out) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (Exception e) {
            return "0000000000000000";
        }
    }

    private static String trimHash(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.startsWith("sha256:") ? value.substring(7) : value;
    }

    static String humanSize(Long bytes) {
        if (bytes == null || bytes <= 0) {
            return "0 B";
        }
        String[] units = {"B", "KB", "MB", "GB"};
        double size = bytes;
        int unit = 0;
        while (size >= 1024 && unit < units.length - 1) {
            size /= 1024;
            unit++;
        }
        return String.format("%.1f %s", size, units[unit]);
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static String str(Object value) {
        return value == null ? "" : value.toString();
    }

    private static long number(Object value) {
        if (value == null) return 0L;
        if (value instanceof Number n) return n.longValue();
        try {
            return Long.parseLong(value.toString());
        } catch (Exception e) {
            return 0L;
        }
    }

    private static boolean truthy(Object value) {
        if (value == null) return false;
        if (value instanceof Boolean b) return b;
        if (value instanceof Number n) return n.intValue() != 0;
        String text = value.toString();
        return "true".equalsIgnoreCase(text) || "1".equals(text) || "t".equalsIgnoreCase(text);
    }
}
