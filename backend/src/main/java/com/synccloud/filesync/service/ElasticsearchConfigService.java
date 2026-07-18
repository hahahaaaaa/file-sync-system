package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.ElasticsearchConfig;
import com.synccloud.filesync.repository.ElasticsearchConfigRepository;
import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.json.jackson.JacksonJsonpMapper;
import co.elastic.clients.transport.ElasticsearchTransport;
import co.elastic.clients.transport.rest_client.RestClientTransport;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.http.HttpHost;
import org.apache.http.auth.AuthScope;
import org.apache.http.auth.UsernamePasswordCredentials;
import org.apache.http.conn.ssl.NoopHostnameVerifier;
import org.apache.http.impl.client.BasicCredentialsProvider;
import org.apache.http.ssl.SSLContextBuilder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.elasticsearch.client.RestClient;
import org.elasticsearch.client.RestClientBuilder;

import java.util.List;
import java.util.Optional;

@Service
@Slf4j
@RequiredArgsConstructor
public class ElasticsearchConfigService {

    private final ElasticsearchConfigRepository repository;
    private final ElasticsearchLogService elasticsearchLogService;

    public List<ElasticsearchConfig> findAll() {
        return repository.findAll();
    }

    public Optional<ElasticsearchConfig> findById(Long id) {
        return repository.findById(id);
    }

    public Optional<ElasticsearchConfig> findActive() {
        return repository.findFirstByEnabledTrue();
    }

    @Transactional
    public ElasticsearchConfig save(ElasticsearchConfig config) {
        if (config.getEnabled() != null && config.getEnabled()) {
            repository.findByEnabledTrue().forEach(c -> {
                if (!c.getId().equals(config.getId())) {
                    c.setEnabled(false);
                    repository.save(c);
                }
            });
        }
        ElasticsearchConfig saved = repository.save(config);
        log.info("保存ES配置: id={}, hosts={}, enabled={}", saved.getId(), saved.getHosts(), saved.getEnabled());
        elasticsearchLogService.loadConfig();
        return saved;
    }

    @Transactional
    public void deleteById(Long id) {
        log.info("删除ES配置: id={}", id);
        repository.deleteById(id);
        elasticsearchLogService.loadConfig();
    }

    @Transactional
    public void setActive(Long id) {
        log.info("切换激活ES配置: id={}", id);
        repository.findAll().forEach(c -> {
            c.setEnabled(c.getId().equals(id));
            repository.save(c);
        });
        elasticsearchLogService.loadConfig();
    }

    public boolean testConnection(ElasticsearchConfig config) {
        if (config == null || config.getHosts() == null || config.getHosts().isBlank()) {
            throw new IllegalArgumentException("hosts不能为空");
        }
        String[] hostArray = config.getHosts().split(",");
        HttpHost[] hosts = java.util.Arrays.stream(hostArray)
                .map(String::trim)
                .map(this::parseHttpHost)
                .toArray(HttpHost[]::new);

        RestClientBuilder builder = RestClient.builder(hosts);
        if (config.getApiKey() != null && !config.getApiKey().isBlank()) {
            builder.setDefaultHeaders(new org.apache.http.Header[]{
                    new org.apache.http.message.BasicHeader("Authorization", "ApiKey " + config.getApiKey())
            });
        }
        int timeoutSeconds = config.getTimeout() != null && config.getTimeout() > 0 ? config.getTimeout() : 30;
        int timeoutMs = timeoutSeconds * 1000;
        builder.setRequestConfigCallback(requestConfigBuilder ->
                requestConfigBuilder
                        .setConnectTimeout(timeoutMs)
                        .setConnectionRequestTimeout(timeoutMs)
                        .setSocketTimeout(timeoutMs)
        );
        builder.setHttpClientConfigCallback(httpClientBuilder -> {
            if (config.getUsername() != null && !config.getUsername().isBlank()) {
                BasicCredentialsProvider credentialsProvider = new BasicCredentialsProvider();
                credentialsProvider.setCredentials(AuthScope.ANY,
                        new UsernamePasswordCredentials(config.getUsername(), config.getPassword()));
                httpClientBuilder.setDefaultCredentialsProvider(credentialsProvider);
            }
            if (config.getVerifyCerts() != null && !config.getVerifyCerts()) {
                try {
                    var sslContext = SSLContextBuilder.create()
                            .loadTrustMaterial((chain, authType) -> true)
                            .build();
                    httpClientBuilder.setSSLContext(sslContext);
                    httpClientBuilder.setSSLHostnameVerifier(NoopHostnameVerifier.INSTANCE);
                } catch (Exception ignored) {
                }
            }
            return httpClientBuilder;
        });

        try (RestClient restClient = builder.build()) {
            ElasticsearchTransport transport = new RestClientTransport(restClient, new JacksonJsonpMapper());
            ElasticsearchClient client = new ElasticsearchClient(transport);
            boolean ok = client.ping().value();
            transport.close();
            return ok;
        } catch (Exception e) {
            log.warn("ES连接测试失败: {}", e.getMessage());
            return false;
        }
    }

    private HttpHost parseHttpHost(String hostStr) {
        String h = hostStr.trim();
        if (h.startsWith("https://")) {
            String[] parts = h.substring(8).split(":");
            int port = parts.length > 1 ? Integer.parseInt(parts[1]) : 443;
            return new HttpHost(parts[0], port, "https");
        } else if (h.startsWith("http://")) {
            String[] parts = h.substring(7).split(":");
            int port = parts.length > 1 ? Integer.parseInt(parts[1]) : 80;
            return new HttpHost(parts[0], port, "http");
        } else {
            String[] parts = h.split(":");
            int port = parts.length > 1 ? Integer.parseInt(parts[1]) : 9200;
            return new HttpHost(parts[0], port, "http");
        }
    }
}
