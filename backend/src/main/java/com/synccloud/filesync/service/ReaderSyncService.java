package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.client.ReaderClient;
import com.synccloud.filesync.entity.NovelArticle;
import com.synccloud.filesync.entity.ReaderConnectionConfig;
import com.synccloud.filesync.entity.ReaderSyncHistory;
import com.synccloud.filesync.entity.ReaderSyncState;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.NovelArticleRepository;
import com.synccloud.filesync.repository.ReaderSyncStateRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executor;

@Slf4j
@Service
public class ReaderSyncService {

    private final ReaderConfigService configService;
    private final ReaderSyncStateRepository syncStateRepository;
    private final ReaderSyncHistoryService syncHistoryService;
    private final NovelArticleRepository articleRepository;
    private final ObjectMapper objectMapper;
    private final Executor readerSyncExecutor;

    public ReaderSyncService(ReaderConfigService configService,
                              ReaderSyncStateRepository syncStateRepository,
                              ReaderSyncHistoryService syncHistoryService,
                              NovelArticleRepository articleRepository,
                              ObjectMapper objectMapper,
                              @Qualifier("readerSyncExecutor") Executor readerSyncExecutor) {
        this.configService = configService;
        this.syncStateRepository = syncStateRepository;
        this.syncHistoryService = syncHistoryService;
        this.articleRepository = articleRepository;
        this.objectMapper = objectMapper;
        this.readerSyncExecutor = readerSyncExecutor;
    }

    /**
     * 确保 Reader 书源已导入，未导入或规则变化时自动导入。
     * baseUrl 应为已规范化的地址（不带末尾 /api 和斜杠）。
     */
    public boolean ensureBookSource(ReaderClient client, ReaderConnectionConfig config, String baseUrl) {
        try {
            JsonNode sources = client.getBookSources();
            String targetUrl = baseUrl + "/api/public/reader";
            boolean found = false;
            if (sources != null && sources.isArray()) {
                for (JsonNode source : sources) {
                    String sourceUrl = source.has("bookSourceUrl") ? source.get("bookSourceUrl").asText() : "";
                    if (targetUrl.equals(sourceUrl)) {
                        found = true;
                        break;
                    }
                }
            }
            if (!found) {
                log.info("Reader 书源不存在，开始导入: {}", targetUrl);
                Map<String, Object> bookSource = buildBookSource(config, baseUrl);
                boolean ok = client.saveBookSource(bookSource);
                if (ok) {
                    configService.updateBookSourceStatus("IMPORTED", config.getBookSourceVersion());
                    log.info("Reader 书源导入成功");
                } else {
                    configService.updateBookSourceStatus("IMPORT_FAILED", null);
                    return false;
                }
            }
            return true;
        } catch (Exception e) {
            log.error("确保 Reader 书源失败: {}", e.getMessage());
            configService.updateBookSourceStatus("IMPORT_FAILED", null);
            return false;
        }
    }

    /**
     * 同步单本小说到 Reader（新增小说推送流程）。
     */
    @Transactional
    public void syncArticle(Long articleId, String triggerType) {
        Optional<ReaderConnectionConfig> configOpt = configService.getConfig();
        if (configOpt.isEmpty() || !configOpt.get().isEnabled()) {
            log.info("Reader 未启用，跳过同步: articleId={}", articleId);
            return;
        }
        ReaderConnectionConfig config = configOpt.get();
        NovelArticle article = articleRepository.findById(articleId).orElse(null);
        if (article == null) {
            log.warn("小说不存在，跳过同步: articleId={}", articleId);
            return;
        }

        ReaderClient client = buildClient(config);
        ReaderSyncState state = syncStateRepository
                .findByArticleIdAndReaderBaseUrl(articleId, config.getReaderBaseUrl())
                .orElseGet(() -> ReaderSyncState.builder()
                        .articleId(articleId)
                        .readerBaseUrl(config.getReaderBaseUrl())
                        .status("NEVER_SYNCED")
                        .build());

        try {
            state.setStatus("SYNCING");
            syncStateRepository.save(state);

            // 1. 确保书源已导入
            String rawBaseUrl = config.getBackendPublicBaseUrl();
            if (rawBaseUrl == null || rawBaseUrl.isBlank()) {
                throw new RuntimeException("backendPublicBaseUrl 未配置");
            }
            String baseUrl = normalizeBaseUrl(rawBaseUrl);
            if (!ensureBookSource(client, config, baseUrl)) {
                throw new RuntimeException("书源导入失败");
            }

            // 2. 通过书源搜索本系统书籍
            String bookSourceUrl = baseUrl + "/api/public/reader";
            JsonNode searchResults = client.searchBookMulti(article.getTitle());
            // searchBookMulti 单个结果返回对象、多个结果返回数组，做兼容处理
            JsonNode bookNode = findMatchingBook(searchResults, articleId, baseUrl);
            if (bookNode == null) {
                String shortKeyword = article.getTitle().length() > 6
                        ? article.getTitle().substring(0, 6) : article.getTitle();
                log.info("searchBookMulti 未匹配，尝试短关键词: {}", shortKeyword);
                searchResults = client.searchBookMulti(shortKeyword);
                bookNode = findMatchingBook(searchResults, articleId, baseUrl);
            }
            if (bookNode == null) {
                throw new RuntimeException("书源搜索无结果，请在 Reader 中确认该书源可手动搜索到此小说");
            }

            // 3. 加入书架
            Map<String, Object> bookObj = objectMapper.convertValue(bookNode, Map.class);
            if (!client.saveBook(bookObj)) {
                throw new RuntimeException("加入书架失败");
            }

            // 4. 保存同步状态
            String bookUrl = baseUrl + "/api/public/reader/novels/" + articleId + "/info";
            state.setStatus("SUCCESS");
            state.setLastSyncedAt(LocalDateTime.now());
            state.setReaderBookUrl(bookUrl);
            state.setLastSyncedChapterCount(state.getPendingChapterCount());
            syncStateRepository.save(state);

            recordHistory(article, config, triggerType, "SUCCESS", null);
            log.info("Reader 同步成功: articleId={}, title={}", articleId, article.getTitle());

        } catch (Exception e) {
            log.error("Reader 同步失败: articleId={}, error={}", articleId, e.getMessage());
            state.setStatus("FAILED");
            state.setErrorMessage(e.getMessage());
            state.setRetryCount(state.getRetryCount() + 1);
            syncStateRepository.save(state);

            recordHistory(article, config, triggerType, "FAILED", e.getMessage());
        }
    }

    public void syncArticlesAsync(List<Long> articleIds, String triggerType) {
        for (Long articleId : articleIds) {
            if (articleId == null) {
                continue;
            }
            try {
                syncArticle(articleId, triggerType);
            } catch (Exception e) {
                log.warn("批量 Reader 推送失败: articleId={}, error={}", articleId, e.getMessage());
            }
        }
    }

    public int syncAllArticles(String triggerType) {
        List<Long> articleIds = articleRepository.findAllIds();
        if (articleIds.isEmpty()) {
            throw new BusinessException("小说库为空，无法全部推送");
        }
        readerSyncExecutor.execute(() -> syncArticlesAsync(articleIds, triggerType));
        return articleIds.size();
    }

    /**
     * 规范化 base URL：去掉末尾斜杠和 /api 后缀。
     * 例如 "http://host/api" → "http://host"，"http://host/" → "http://host"
     */
    static String normalizeBaseUrl(String url) {
        String base = url.replaceAll("/+$", "");
        if (base.endsWith("/api")) {
            base = base.substring(0, base.length() - 4).replaceAll("/+$", "");
        }
        return base;
    }

    /**
     * 从 searchBookMulti 结果中匹配目标小说。
     * Reader 的 searchBookMulti 单个结果返回对象、多个结果返回数组。
     */
    static JsonNode findMatchingBook(JsonNode results, Long articleId, String baseUrl) {
        if (results == null) return null;
        String expectedBookUrl = baseUrl + "/api/public/reader/novels/" + articleId + "/info";
        // 单个结果：对象
        if (results.isObject()) {
            String bookUrl = results.has("bookUrl") ? results.get("bookUrl").asText() : "";
            if (expectedBookUrl.equals(bookUrl) || bookUrl.contains("/novels/" + articleId + "/")) {
                return results;
            }
            // 对象但不匹配 bookUrl，回退使用第一个（可能 bookUrl 格式不同）
            return results;
        }
        // 多个结果：数组
        if (results.isArray()) {
            for (JsonNode book : results) {
                String bookUrl = book.has("bookUrl") ? book.get("bookUrl").asText() : "";
                if (expectedBookUrl.equals(bookUrl) || bookUrl.contains("/novels/" + articleId + "/")) {
                    return book;
                }
            }
            if (results.size() > 0) return results.get(0);
        }
        return null;
    }

    private Map<String, Object> buildBookSource(ReaderConnectionConfig config, String baseUrl) {
        String sourceUrl = baseUrl + "/api/public/reader";
        Map<String, Object> source = new HashMap<>();
        source.put("bookSourceName", config.getBookSourceName());
        source.put("bookSourceUrl", sourceUrl);
        source.put("bookSourceType", 0);
        source.put("enabled", true);
        source.put("searchUrl", sourceUrl + "/search?keyword={{key}}");
        // 规则定义 —— 基于《Reader 书源方式推送验证总结》验证通过的 JSONPath
        source.put("ruleSearch", Map.of(
                "bookList", "$.data[*]",
                "name", "$.name",
                "author", "$.author",
                "kind", "$.kind",
                "intro", "$.intro",
                "lastChapter", "$.latestChapterTitle",
                "bookUrl", "$.bookUrl",
                "coverUrl", "$.coverUrl"
        ));
        source.put("ruleBookInfo", Map.of(
                "name", "$.name",
                "author", "$.author",
                "kind", "$.kind",
                "intro", "$.intro",
                "lastChapter", "$.latestChapterTitle",
                "tocUrl", "$.tocUrl",
                "coverUrl", "$.coverUrl"
        ));
        source.put("ruleToc", Map.of(
                "chapterList", "$.chapters[*]",
                "chapterName", "$.title",
                "chapterUrl", "$.url"
        ));
        source.put("ruleContent", Map.of(
                "content", "$.content"
        ));
        return source;
    }

    private ReaderClient buildClient(ReaderConnectionConfig config) {
        return new ReaderClient(
                config.getReaderBaseUrl(),
                config.getApiPrefix(),
                config.getAuthMode(),
                config.getUsername(),
                config.getEncryptedPassword(),
                config.getCustomHeader(),
                objectMapper
        );
    }

    private void recordHistory(NovelArticle article, ReaderConnectionConfig config,
                                String triggerType, String status, String errorMessage) {
        try {
            ReaderSyncHistory history = ReaderSyncHistory.builder()
                    .source("READER_SYNC")
                    .operationType(triggerType != null ? triggerType : "AUTO_PUSH")
                    .status(status)
                    .articleId(article.getId())
                    .readerBaseUrl(config.getReaderBaseUrl())
                    .readerBookUrl(null)
                    .title(article.getTitle())
                    .triggerType(triggerType)
                    .errorMessage(errorMessage)
                    .build();
            syncHistoryService.record(history);
        } catch (Exception e) {
            log.warn("记录 Reader 同步历史失败: {}", e.getMessage());
        }
    }
}
