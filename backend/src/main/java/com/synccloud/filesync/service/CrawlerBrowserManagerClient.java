package com.synccloud.filesync.service;

import com.synccloud.filesync.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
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
    private final RestTemplate restTemplate;
    private final String managerUrl;
    private final String token;

    public CrawlerBrowserManagerClient(
            RestTemplateBuilder builder,
            @Value("${crawler.cloak.manager-url:${CRAWLER_CLOAK_MANAGER_URL:http://cloakbrowser-manager:8080}}") String managerUrl,
            @Value("${crawler.cloak.manager-token:${CRAWLER_CLOAK_MANAGER_TOKEN:}}") String token) {
        this.restTemplate = builder
                .connectTimeout(Duration.ofSeconds(3))
                .readTimeout(Duration.ofSeconds(10))
                .build();
        this.managerUrl = managerUrl == null ? "" : managerUrl.strip().replaceAll("/+$", "");
        this.token = token == null ? "" : token.strip();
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

    @SuppressWarnings("unchecked")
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
