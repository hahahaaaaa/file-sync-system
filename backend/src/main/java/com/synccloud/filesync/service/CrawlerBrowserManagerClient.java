package com.synccloud.filesync.service;

import com.synccloud.filesync.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
public class CrawlerBrowserManagerClient {
    /**
     * Manager 地址与 token 按当前运行部署写死，不再读取 CRAWLER_CLOAK_MANAGER_* 环境变量。
     * 与 crawler-worker-go/internal/config/config.go 的 DefaultCloakManagerURL /
     * DefaultCloakManagerToken 以及 docker-compose.yaml 的 AUTH_TOKEN 保持一致；
     * 如需启用 Manager 鉴权，必须同时修改这三处，不能只改 .env。
     */
    private static final String MANAGER_URL = "http://cloakbrowser-manager:8080";
    private static final String MANAGER_TOKEN = "";

    private final RestTemplate restTemplate;
    private final String managerUrl;
    private final String token;

    public CrawlerBrowserManagerClient(RestTemplateBuilder builder) {
        this.restTemplate = builder
                .connectTimeout(Duration.ofSeconds(3))
                .readTimeout(Duration.ofSeconds(10))
                .build();
        this.managerUrl = MANAGER_URL;
        this.token = MANAGER_TOKEN;
    }

    public void deleteProfileByName(String profileName) {
        if (profileName == null || profileName.isBlank()) {
            return;
        }
        Map<String, Object> profile = findProfile(profileName);
        if (profile == null) {
            log.info("CloakBrowser profile already absent: {}", profileName);
            return;
        }
        Object id = profile.get("id");
        if (id == null || String.valueOf(id).isBlank()) {
            throw new BusinessException("CloakBrowser profile缺少id: " + profileName);
        }
        String profileId = String.valueOf(id);
        try {
            post("/api/profiles/" + profileId + "/stop");
        } catch (Exception e) {
            log.info("停止CloakBrowser profile失败，继续删除: profile={}, {}", profileName, e.getMessage());
        }
        delete("/api/profiles/" + profileId);
        log.info("已删除CloakBrowser profile: name={}, id={}", profileName, profileId);
    }

    /** 列出 CloakBrowser Manager 里的浏览器 profile（站点设置「浏览器会话」的数据源）。 */
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> listProfiles() {
        try {
            HttpHeaders headers = headers();
            ResponseEntity<List> response = restTemplate.exchange(
                    managerUrl + "/api/profiles", HttpMethod.GET, new HttpEntity<>(headers), List.class);
            List<Map<String, Object>> body = response.getBody();
            return body == null ? List.of() : body;
        } catch (RestClientException e) {
            throw new BusinessException("读取 CloakBrowser profile 失败: " + e.getMessage());
        }
    }

    private Map<String, Object> findProfile(String profileName) {
        try {
            ResponseEntity<List> response = restTemplate.exchange(
                    managerUrl + "/api/profiles",
                    HttpMethod.GET,
                    new HttpEntity<>(headers()),
                    List.class);
            List<Object> profiles = response.getBody();
            if (profiles == null) {
                return null;
            }
            for (Object item : profiles) {
                if (item instanceof Map<?, ?> map && profileName.equals(map.get("name"))) {
                    return (Map<String, Object>) map;
                }
            }
            return null;
        } catch (RestClientException e) {
            throw new BusinessException("查询CloakBrowser profile失败: " + e.getMessage(), e);
        }
    }

    private void post(String path) {
        try {
            restTemplate.exchange(managerUrl + path, HttpMethod.POST, new HttpEntity<>(headers()), String.class);
        } catch (RestClientException e) {
            throw new BusinessException("调用CloakBrowser Manager失败: " + e.getMessage(), e);
        }
    }

    private void delete(String path) {
        try {
            restTemplate.exchange(managerUrl + path, HttpMethod.DELETE, new HttpEntity<>(headers()), String.class);
        } catch (RestClientException e) {
            throw new BusinessException("删除CloakBrowser profile失败: " + e.getMessage(), e);
        }
    }

    private HttpHeaders headers() {
        HttpHeaders headers = new HttpHeaders();
        if (!token.isBlank()) {
            headers.setBearerAuth(token);
        }
        return headers;
    }
}
