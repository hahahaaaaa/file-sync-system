package com.synccloud.filesync.service;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import co.elastic.clients.elasticsearch.core.BulkRequest;
import co.elastic.clients.elasticsearch.core.BulkResponse;
import co.elastic.clients.elasticsearch.core.bulk.BulkResponseItem;
import co.elastic.clients.json.jackson.JacksonJsonpMapper;
import co.elastic.clients.transport.ElasticsearchTransport;
import co.elastic.clients.transport.rest_client.RestClientTransport;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.synccloud.filesync.entity.ElasticsearchConfig;
import com.synccloud.filesync.repository.ElasticsearchConfigRepository;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.http.HttpHost;
import org.apache.http.auth.AuthScope;
import org.apache.http.auth.UsernamePasswordCredentials;
import org.apache.http.conn.ssl.NoopHostnameVerifier;
import org.apache.http.impl.client.BasicCredentialsProvider;
import org.apache.http.impl.nio.client.HttpAsyncClientBuilder;
import org.apache.http.ssl.SSLContextBuilder;
import org.elasticsearch.client.RestClient;
import org.elasticsearch.client.RestClientBuilder;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;

@Service
@Slf4j
@RequiredArgsConstructor
public class ElasticsearchLogService {

    private final ElasticsearchConfigRepository configRepository;

    private volatile ElasticsearchClient client;
    private volatile ElasticsearchConfig currentConfig;
    private final BlockingQueue<LogEntry> logBuffer = new ArrayBlockingQueue<>(10000);
    private volatile boolean enabled = false;
    private volatile long lastFlushMillis = 0L;
    private final ObjectMapper objectMapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @PostConstruct
    public void init() {
        loadConfig();
    }

    @PreDestroy
    public void destroy() {
        flush(true);
        closeClient();
    }

    public synchronized void loadConfig() {
        Optional<ElasticsearchConfig> configOpt = configRepository.findFirstByEnabledTrue();
        if (configOpt.isPresent()) {
            ElasticsearchConfig config = configOpt.get();
            if (currentConfig == null || !config.getHosts().equals(currentConfig.getHosts())) {
                closeClient();
                initClient(config);
            }
            currentConfig = config;
            enabled = true;
            log.info("Elasticsearch日志服务已启用: {}", config.getHosts());
        } else {
            enabled = false;
            log.info("Elasticsearch日志服务未配置或已禁用");
        }
    }

    private void initClient(ElasticsearchConfig config) {
        try {
            String[] hostArray = config.getHosts().split(",");
            HttpHost[] hosts = Arrays.stream(hostArray)
                    .map(String::trim)
                    .map(this::parseHttpHost)
                    .toArray(HttpHost[]::new);

            RestClientBuilder builder = RestClient.builder(hosts);

            int timeoutSeconds = config.getTimeout() != null && config.getTimeout() > 0 ? config.getTimeout() : 30;
            int timeoutMs = timeoutSeconds * 1000;
            builder.setRequestConfigCallback(requestConfigBuilder ->
                    requestConfigBuilder
                            .setConnectTimeout(timeoutMs)
                            .setConnectionRequestTimeout(timeoutMs)
                            .setSocketTimeout(timeoutMs)
            );

            if (config.getApiKey() != null && !config.getApiKey().isEmpty()) {
                builder.setDefaultHeaders(new org.apache.http.Header[] {
                    new org.apache.http.message.BasicHeader("Authorization", "ApiKey " + config.getApiKey())
                });
            }

            boolean verifyCerts = config.getVerifyCerts() != null ? config.getVerifyCerts() : false;

            builder.setHttpClientConfigCallback(httpClientBuilder -> configureHttpClient(
                    httpClientBuilder,
                    config.getUsername(),
                    config.getPassword(),
                    verifyCerts
            ));

            RestClient restClient = builder.build();
            ElasticsearchTransport transport = new RestClientTransport(
                    restClient, new JacksonJsonpMapper(objectMapper));
            client = new ElasticsearchClient(transport);

            log.info("Elasticsearch客户端初始化成功");
        } catch (Exception e) {
            log.error("Elasticsearch客户端初始化失败: {}", e.getMessage());
            enabled = false;
        }
    }

    private HttpHost parseHttpHost(String hostStr) {
        hostStr = hostStr.trim();
        if (hostStr.startsWith("https://")) {
            String[] parts = hostStr.substring(8).split(":");
            int port = parts.length > 1 ? Integer.parseInt(parts[1]) : 443;
            return new HttpHost(parts[0], port, "https");
        } else if (hostStr.startsWith("http://")) {
            String[] parts = hostStr.substring(7).split(":");
            int port = parts.length > 1 ? Integer.parseInt(parts[1]) : 80;
            return new HttpHost(parts[0], port, "http");
        } else {
            String[] parts = hostStr.split(":");
            int port = parts.length > 1 ? Integer.parseInt(parts[1]) : 9200;
            return new HttpHost(parts[0], port, "http");
        }
    }

    private void closeClient() {
        if (client != null) {
            try {
                client._transport().close();
            } catch (Exception e) {
                log.warn("关闭Elasticsearch客户端失败: {}", e.getMessage());
            }
            client = null;
        }
    }

    public void log(String level, String logger, String message, String thread, String stackTrace, Map<String, Object> extra) {
        LogEntry entry = new LogEntry();
        entry.setTimestamp(LocalDateTime.now(ZoneOffset.UTC));
        entry.setLevel(level);
        entry.setLogger(logger);
        entry.setMessage(message);
        entry.setThread(thread);
        entry.setStackTrace(stackTrace);
        if (extra != null) {
            entry.setExtra(extra);
        }

        if (!logBuffer.offer(entry)) {
            log.warn("日志缓冲区已满，丢弃日志: {}", message);
        }

        if (currentConfig != null && logBuffer.size() >= currentConfig.getBufferSize()) {
            flush(false);
        }
    }

    public void logInfo(String logger, String message, Map<String, Object> extra) {
        log("INFO", logger, message, Thread.currentThread().getName(), null, extra);
    }

    public void logWarn(String logger, String message, Map<String, Object> extra) {
        log("WARN", logger, message, Thread.currentThread().getName(), null, extra);
    }

    public void logError(String logger, String message, String stackTrace, Map<String, Object> extra) {
        log("ERROR", logger, message, Thread.currentThread().getName(), stackTrace, extra);
    }

    public void logDebug(String logger, String message, Map<String, Object> extra) {
        log("DEBUG", logger, message, Thread.currentThread().getName(), null, extra);
    }

    @Scheduled(fixedRateString = "${elasticsearch.flush-interval-ms:10000}")
    public void scheduledFlush() {
        if (enabled && !logBuffer.isEmpty() && shouldFlushByInterval()) {
            flush(false);
        }
    }

    public synchronized void flush(boolean force) {
        if (!enabled || client == null || logBuffer.isEmpty()) {
            return;
        }
        if (!force && !shouldFlushByInterval()) {
            return;
        }

        List<LogEntry> entries = new ArrayList<>();
        logBuffer.drainTo(entries);

        if (entries.isEmpty()) {
            return;
        }

        try {
            String indexName = getIndexNameFor(LocalDateTime.now());
            BulkResponse response = bulkIndex(indexName, entries);
            if (response != null && response.errors()) {
                for (BulkResponseItem item : response.items()) {
                    if (item.error() != null) {
                        log.error("ES写入失败: {}", item.error().reason());
                    }
                }
            } else if (response != null) {
                log.debug("成功写入 {} 条日志到ES索引 {}", entries.size(), indexName);
            }
            lastFlushMillis = System.currentTimeMillis();
        } catch (ElasticsearchException | IOException e) {
            log.error("ES批量写入失败: {}", e.getMessage());
        }
    }

    private boolean shouldFlushByInterval() {
        ElasticsearchConfig cfg = currentConfig;
        int intervalSeconds = cfg != null && cfg.getFlushIntervalSeconds() != null && cfg.getFlushIntervalSeconds() > 0
                ? cfg.getFlushIntervalSeconds()
                : 10;
        long intervalMs = intervalSeconds * 1000L;
        long now = System.currentTimeMillis();
        return lastFlushMillis == 0L || now - lastFlushMillis >= intervalMs;
    }

    private HttpAsyncClientBuilder configureHttpClient(
            HttpAsyncClientBuilder httpClientBuilder,
            String username,
            String password,
            boolean verifyCerts
    ) {
        if (username != null && !username.isEmpty()) {
            BasicCredentialsProvider credentialsProvider = new BasicCredentialsProvider();
            credentialsProvider.setCredentials(AuthScope.ANY, new UsernamePasswordCredentials(username, password));
            httpClientBuilder.setDefaultCredentialsProvider(credentialsProvider);
        }

        if (!verifyCerts) {
            try {
                var sslContext = SSLContextBuilder.create()
                        .loadTrustMaterial((chain, authType) -> true)
                        .build();
                httpClientBuilder.setSSLContext(sslContext);
                httpClientBuilder.setSSLHostnameVerifier(NoopHostnameVerifier.INSTANCE);
            } catch (Exception e) {
                log.warn("ES SSL配置失败: {}", e.getMessage());
            }
        }

        return httpClientBuilder;
    }

    public String getIndexNameFor(LocalDateTime time) {
        LocalDateTime t = time != null ? time : LocalDateTime.now();
        String date = t.format(DateTimeFormatter.ofPattern("yyyy.MM.dd"));
        if (currentConfig != null && currentConfig.getIndexPrefix() != null && !currentConfig.getIndexPrefix().isBlank()) {
            return currentConfig.getIndexPrefix() + "-" + date;
        }
        return "filesync-" + date;
    }

    public BulkResponse bulkIndex(String indexName, List<LogEntry> entries) throws IOException {
        if (!enabled || client == null || entries == null || entries.isEmpty()) {
            return null;
        }
        BulkRequest.Builder bulkBuilder = new BulkRequest.Builder();
        for (LogEntry entry : entries) {
            bulkBuilder.operations(op -> op.index(idx -> {
                idx.index(indexName);
                if (entry.getEventId() != null && !entry.getEventId().isBlank()) {
                    idx.id(entry.getEventId());
                }
                idx.document(entry);
                return idx;
            }));
        }
        return client.bulk(bulkBuilder.build());
    }

    public boolean isEnabled() {
        return enabled && client != null;
    }

    public int getBufferSize() {
        return logBuffer.size();
    }

    @Data
    public static class LogEntry {
        private String eventId;
        private LocalDateTime timestamp;
        private String level;
        private String logger;
        private String message;
        private String thread;
        private String stackTrace;
        private Map<String, Object> extra;
    }
}
