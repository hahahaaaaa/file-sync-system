package com.synccloud.filesync.reader.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.reader.spi.BookSourceRecord;
import com.synccloud.filesync.reader.spi.BookSourceStore;
import com.synccloud.filesync.reader.spi.ReaderCacheStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * G02/A9: 幂等导入工具。863 条 JSON 与样本清单放在仓库根 .tmp/（被 gitignore，不提交）；
 * 导入后以 crawler_book_source 为唯一真源，环境重建时重新放置文件并重跑导入。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BookSourceImportService {

    public static final String DEFAULT_FILE = ".tmp/bookSource.json";
    /** 前端上传 / 网络下载的 JSON 上限：20MB，足够容纳 863 条（约 6.5MB）与更大的整合包。 */
    public static final int MAX_IMPORT_BYTES = 20 * 1024 * 1024;

    public record ImportReport(int total, int inserted, int updated, int duplicateUrls,
                               int skipped, List<String> errors) {
    }

    private final BookSourceStore store;
    private final ReaderCacheStore cache;

    public ImportReport importFrom(String path) {
        String target = (path == null || path.isBlank()) ? DEFAULT_FILE : path;
        File file = Path.of(target).toFile();
        if (!file.isFile()) {
            throw new ReaderEngineException(ReaderEngineErrorCode.UNSUPPORTED,
                    "书源文件不存在: " + file.getAbsolutePath() + "（按 A9 放到仓库根 .tmp/ 下）");
        }
        ObjectMapper mapper = new ObjectMapper();
        JsonNode root;
        try {
            root = mapper.readTree(file);
        } catch (Exception e) {
            throw new ReaderEngineException(ReaderEngineErrorCode.PARSE, "书源 JSON 解析失败: " + e.getMessage(), e);
        }
        return importNodes(root, file.getAbsolutePath());
    }

    /** G33 + 前端上传/网络下载：直接导入一段书源 JSON；兼容顶层数组与含 bookSources 的旧备份包。 */
    public ImportReport importJson(String json) {
        if (json == null || json.isBlank()) {
            throw new ReaderEngineException(ReaderEngineErrorCode.PARSE, "书源内容为空");
        }
        // 去掉 UTF-8 BOM，否则 Windows 导出的 JSON 会在 readTree 处直接失败
        String text = json.charAt(0) == '\uFEFF' ? json.substring(1) : json;
        if (text.length() > MAX_IMPORT_BYTES) {
            throw new ReaderEngineException(ReaderEngineErrorCode.UNSUPPORTED,
                    "书源内容超过 20MB 上限，请先精简后再导入");
        }
        JsonNode root;
        try {
            root = new ObjectMapper().readTree(text);
        } catch (Exception e) {
            throw new ReaderEngineException(ReaderEngineErrorCode.PARSE, "书源 JSON 解析失败: " + e.getMessage(), e);
        }
        if (root.isObject() && root.has("bookSources")) root = root.get("bookSources");
        return importNodes(root, "backup");
    }

    private ImportReport importNodes(JsonNode root, String label) {
        if (root == null || !root.isArray()) {
            throw new ReaderEngineException(ReaderEngineErrorCode.PARSE, "书源根节点必须是数组");
        }

        List<BookSourceRecord> records = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        List<String> errors = new ArrayList<>();
        int duplicateUrls = 0;
        int skipped = 0;
        for (JsonNode node : root) {
            String url = text(node, "bookSourceUrl");
            if (url == null || url.isBlank()) {
                skipped++;
                errors.add("缺少 bookSourceUrl 的规则已跳过");
                continue;
            }
            if (!seen.add(url)) duplicateUrls++;
            records.add(BookSourceRecord.builder()
                    .bookSourceUrl(url)
                    .name(text(node, "bookSourceName"))
                    // V15: 内核 bookSourceGroup 落结构化列，rule_json 仍保留原始 JSON
                    .bookSourceGroup(normalizeGroup(text(node, "bookSourceGroup")))
                    .bookSourceType(normalizeType(node.get("bookSourceType")))
                    // 单一开关口径：导入即启用，上游 JSON 的 enabled=false 不作为灰度依据；
                    // 需要停用的书源在列表里单独关掉即可。
                    .enabled(true)
                    .enabledForReader(true)
                    .status("IMPORTED")
                    .lastError(null)
                    .version(0L)
                    .searchUrl(text(node, "searchUrl"))
                    .exploreUrl(text(node, "exploreUrl"))
                    .ruleSearch(field(node, "ruleSearch"))
                    .ruleBookInfo(field(node, "ruleBookInfo"))
                    .ruleToc(field(node, "ruleToc"))
                    .ruleContent(field(node, "ruleContent"))
                    .header(field(node, "header"))
                    .loginUrl(text(node, "loginUrl"))
                    .bookUrlPattern(text(node, "bookUrlPattern"))
                    .concurrentRate(text(node, "concurrentRate"))
                    // G10/A7: 原始 JSON 保留，供回放、上游对比与未识别字段兜底
                    .ruleJson(node.toString())
                    .build());
        }
        int inserted = store.upsertAll(records);
        cache.bumpVersion(0L);
        log.info("书源导入 source={} total={} inserted={} duplicateUrls={} skipped={}",
                label, root.size(), inserted, duplicateUrls, skipped);
        return new ImportReport(root.size(), inserted, records.size() - inserted,
                duplicateUrls, skipped, errors);
    }

    private static String text(JsonNode node, String name) {
        JsonNode value = node.get(name);
        if (value == null || value.isNull()) return null;
        return value.isTextual() ? value.asText() : value.toString();
    }

    private static String field(JsonNode node, String name) {
        JsonNode value = node.get(name);
        if (value == null || value.isNull()) return null;
        // 规则可能是对象、字符串或已转义的 JSON 字符串，统一保存为文本
        return value.isTextual() ? value.asText() : value.toString();
    }

    /** V15: 分组名规范化（去空白、空串视为未分组、按列宽截断），供导入与分组删除共用。 */
    public static String normalizeGroup(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        if (trimmed.isEmpty()) return null;
        return trimmed.length() > 128 ? trimmed.substring(0, 128) : trimmed;
    }

    private static String normalizeType(JsonNode value) {
        if (value == null || value.isNull()) return "text";
        if (value.isNumber()) {
            return switch (value.asInt()) {
                case 1 -> "audio";
                case 2 -> "image";
                case 3 -> "download";
                default -> "text";
            };
        }
        String text = value.asText();
        return text.isBlank() ? "text" : text;
    }
}
