package com.synccloud.filesync.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.config.BaiduPanProperties;
import com.synccloud.filesync.entity.OAuthToken;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.service.OAuthService;
import com.synccloud.filesync.service.RateLimitService;
import com.synccloud.filesync.storage.StorageProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.StringJoiner;
import java.util.concurrent.CompletableFuture;

@Slf4j
@Service
@RequiredArgsConstructor
public class BaiduPanApiClient {
    private final BaiduPanProperties properties;
    private final OAuthService oAuthService;
    private final RateLimitService rateLimitService;
    private final ObjectMapper objectMapper;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(30))
            .build();

    public JsonNode uinfo(boolean vipV2) throws Exception {
        return uinfo(vipV2, null);
    }

    public JsonNode uinfo(boolean vipV2, Long accountId) throws Exception {
        Map<String, String> query = new LinkedHashMap<>();
        query.put("method", "uinfo");
        if (vipV2) query.put("vip_version", "v2");
        return makeApiRequest("GET", "/rest/2.0/xpan/nas", query, null, accountId);
    }

    public JsonNode quota(Integer checkfree, Integer checkexpire) throws Exception {
        return quota(checkfree, checkexpire, null);
    }

    public JsonNode quota(Integer checkfree, Integer checkexpire, Long accountId) throws Exception {
        Map<String, String> query = new LinkedHashMap<>();
        if (checkfree != null) query.put("checkfree", String.valueOf(checkfree));
        if (checkexpire != null) query.put("checkexpire", String.valueOf(checkexpire));
        return makeApiRequest("GET", "/api/quota", query, null, accountId);
    }

    public JsonNode categoryInfo(int category, String parentPath, Integer recursion) throws Exception {
        Map<String, String> query = new LinkedHashMap<>();
        query.put("category", String.valueOf(category));
        if (parentPath != null && !parentPath.isBlank()) query.put("parent_path", parentPath);
        if (recursion != null) query.put("recursion", String.valueOf(recursion));
        return makeApiRequest("GET", "/api/categoryinfo", query, null);
    }

    public JsonNode xpanFileGet(String method, Map<String, String> query) throws Exception {
        return xpanFileGet(method, query, null);
    }

    public JsonNode xpanFileGet(String method, Map<String, String> query, Long accountId) throws Exception {
        Map<String, String> q = new LinkedHashMap<>();
        q.put("method", method);
        if (query != null) q.putAll(query);
        return makeApiRequest("GET", "/rest/2.0/xpan/file", q, null, accountId);
    }

    public JsonNode xpanFilePost(String method, Map<String, String> query, Map<String, String> form) throws Exception {
        return xpanFilePost(method, query, form, null);
    }

    public JsonNode xpanFilePost(String method, Map<String, String> query, Map<String, String> form, Long accountId) throws Exception {
        Map<String, String> q = new LinkedHashMap<>();
        q.put("method", method);
        if (query != null) q.putAll(query);
        return makeApiRequest("POST", "/rest/2.0/xpan/file", q, form, accountId);
    }

    public JsonNode xpanMultimediaGet(String method, Map<String, String> query) throws Exception {
        return xpanMultimediaGet(method, query, null);
    }

    public JsonNode xpanMultimediaGet(String method, Map<String, String> query, Long accountId) throws Exception {
        Map<String, String> q = new LinkedHashMap<>();
        q.put("method", method);
        if (query != null) q.putAll(query);
        return makeApiRequest("GET", "/rest/2.0/xpan/multimedia", q, null, accountId);
    }

    public JsonNode pcsLocateUpload(String path, String uploadId) throws Exception {
        return pcsLocateUpload(path, uploadId, null);
    }

    public JsonNode pcsLocateUpload(String path, String uploadId, Long accountId) throws Exception {
        Map<String, String> q = new LinkedHashMap<>();
        q.put("method", "locateupload");
        q.put("appid", "250528");
        q.put("path", path);
        q.put("uploadid", uploadId);
        q.put("upload_version", "2.0");
        return makeApiRequest("GET", "https://d.pcs.baidu.com/rest/2.0/pcs/file", q, null, accountId);
    }

    private JsonNode makeApiRequest(String httpMethod, String endpoint, Map<String, String> query, Map<String, String> form) throws Exception {
        return makeApiRequest(httpMethod, endpoint, query, form, null);
    }

    private JsonNode makeApiRequest(String httpMethod, String endpoint, Map<String, String> query, Map<String, String> form, Long accountId) throws Exception {
        return makeApiRequest(httpMethod, endpoint, query, form, false, accountId);
    }

    private JsonNode makeApiRequest(String httpMethod, String endpoint, Map<String, String> query, Map<String, String> form, boolean isRetry) throws Exception {
        return makeApiRequest(httpMethod, endpoint, query, form, isRetry, null);
    }

    private JsonNode makeApiRequest(String httpMethod, String endpoint, Map<String, String> query, Map<String, String> form, boolean isRetry, Long targetAccountId) throws Exception {
        OAuthToken token;
        if (targetAccountId != null && targetAccountId > 0) {
            token = oAuthService.getTokenByDbId(targetAccountId)
                    .orElseThrow(() -> new BusinessException("指定的百度网盘账号不存在: " + targetAccountId));
            if (token.getProvider() != StorageProvider.BAIDU_PAN) {
                throw new BusinessException("指定的账号不是百度网盘账号: " + targetAccountId);
            }
        } else {
            token = oAuthService.getActiveToken(StorageProvider.BAIDU_PAN)
                    .orElseThrow(() -> new BusinessException("没有可用的百度网盘授权账号，请先在系统设置中授权"));
        }
        String accountId = token.getAccountId();

        if (rateLimitService.isRateLimited(StorageProvider.BAIDU_PAN, accountId, null)) {
            long remaining = rateLimitService.getRemainingWaitSeconds(StorageProvider.BAIDU_PAN, accountId, null);
            if (!isRetry) {
                CompletableFuture<JsonNode> future = new CompletableFuture<>();
                String requestId = "baidu-pan-" + httpMethod + "-" + System.currentTimeMillis();
                String description = "百度网盘请求(风控入队): " + httpMethod + " " + endpoint;
                rateLimitService.addPendingRequest(
                        StorageProvider.BAIDU_PAN,
                        accountId,
                        null,
                        requestId,
                        description,
                        () -> makeApiRequest(httpMethod, endpoint, query, form, true, targetAccountId),
                        future
                );
                try {
                    return future.get();
                } catch (Exception e) {
                    throw new BusinessException("百度网盘请求入队失败: " + e.getMessage());
                }
            }
            throw new BusinessException("百度网盘API风控中，请稍后重试（剩余 " + remaining + " 秒）");
        }

        if (token.needsRefresh(properties.getTokenRefreshMinutes())) {
            boolean refreshed = oAuthService.refreshTokenWithNotify(token, "百度网盘AccessToken即将过期自动刷新");
            if (refreshed) {
                if (targetAccountId != null && targetAccountId > 0) {
                     token = oAuthService.getTokenByDbId(targetAccountId).orElse(token);
                } else {
                     token = oAuthService.getActiveToken(StorageProvider.BAIDU_PAN).orElse(token);
                }
            } else if (token.isExpired()) {
                throw new BusinessException("百度网盘令牌已过期且无法刷新，需要重新授权");
            }
        }

        Map<String, String> q = new LinkedHashMap<>();
        if (query != null) q.putAll(query);
        q.put("access_token", token.getAccessToken());

        String requestUrl = buildUrl(endpoint, q);

        HttpRequest.Builder rb = HttpRequest.newBuilder()
                .uri(URI.create(requestUrl))
                .timeout(Duration.ofSeconds(60))
                .header("User-Agent", "pan.baidu.com");

        if ("POST".equalsIgnoreCase(httpMethod)) {
            String body = buildFormBody(form);
            rb.header("Content-Type", "application/x-www-form-urlencoded");
            rb.POST(HttpRequest.BodyPublishers.ofString(body));
        } else {
            rb.GET();
        }

        HttpResponse<String> response = httpClient.send(rb.build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            if (response.statusCode() == 429) {
                rateLimitService.triggerRateLimit(StorageProvider.BAIDU_PAN, accountId, null, "HTTP 429");
                if (!isRetry) {
                    CompletableFuture<JsonNode> future = new CompletableFuture<>();
                    String requestId = "baidu-pan-429-" + httpMethod + "-" + System.currentTimeMillis();
                    String description = "百度网盘请求(HTTP429风控入队): " + httpMethod + " " + endpoint;
                    rateLimitService.addPendingRequest(
                            StorageProvider.BAIDU_PAN,
                            accountId,
                            null,
                            requestId,
                            description,
                            () -> makeApiRequest(httpMethod, endpoint, query, form, true, targetAccountId),
                            future
                    );
                    try {
                        return future.get();
                    } catch (Exception e) {
                        throw new BusinessException("百度网盘请求入队失败: " + e.getMessage());
                    }
                }
                throw new BusinessException("百度网盘API风控中(HTTP 429)，请稍后重试");
            }
            String body = response.body();
            String detail = "";
            if (body != null && !body.isBlank()) {
                String trimmed = body.trim();
                if (trimmed.length() > 800) trimmed = trimmed.substring(0, 800) + "...";
                detail = "，响应: " + trimmed;
            }
            throw new BusinessException("百度网盘请求失败: HTTP " + response.statusCode() + "，URL=" + requestUrl + detail);
        }

        JsonNode json = objectMapper.readTree(response.body());
        if (isRateLimitJson(json)) {
            rateLimitService.triggerRateLimit(StorageProvider.BAIDU_PAN, accountId, null, "百度网盘命中频控");
            if (!isRetry) {
                CompletableFuture<JsonNode> future = new CompletableFuture<>();
                String requestId = "baidu-pan-rate-" + System.currentTimeMillis();
                String description = "百度网盘请求(频控入队): " + httpMethod + " " + endpoint;
                rateLimitService.addPendingRequest(
                        StorageProvider.BAIDU_PAN,
                        accountId,
                        null,
                        requestId,
                        description,
                        () -> makeApiRequest(httpMethod, endpoint, query, form, true, targetAccountId),
                        future
                );
                return future.get();
            }
            throw new BusinessException("百度网盘触发频控，请稍后重试");
        }

        if (json.has("error")) {
            String err = json.get("error").asText();
            // 自动刷新逻辑：处理Token失效
            if (!isRetry && ("invalid_token".equals(err) || "expired_token".equals(err))) {
                log.warn("百度网盘Token失效({})，尝试自动刷新", err);
                if (oAuthService.refreshTokenWithNotify(token, "API返回" + err)) {
                    return makeApiRequest(httpMethod, endpoint, query, form, true, targetAccountId);
                }
            }
            String desc = json.has("error_description") ? json.get("error_description").asText() : "";
            throw new BusinessException("百度网盘OAuth错误: " + err + (desc != null && !desc.isBlank() ? (", " + desc) : ""));
        }

        if (json.has("errno") && json.get("errno").asInt() != 0) {
            int errno = json.get("errno").asInt();
            // errno -6: Invalid token
            if (!isRetry && errno == -6) {
                log.warn("百度网盘Token失效(errno=-6)，尝试自动刷新");
                if (oAuthService.refreshTokenWithNotify(token, "API返回errno=-6")) {
                    return makeApiRequest(httpMethod, endpoint, query, form, true, targetAccountId);
                }
            }
            String msg = json.has("errmsg") ? json.get("errmsg").asText() : ("errno=" + errno);
            throw new BusinessException("百度网盘接口错误: " + msg + " (errno=" + errno + ")");
        }

        return json;
    }

    private boolean isRateLimitJson(JsonNode json) {
        if (json == null) return false;
        if (json.has("errno")) {
            int errno = json.get("errno").asInt();
            return errno == 31034;
        }
        if (json.has("error_code")) {
            int code = json.get("error_code").asInt();
            return code == 31034;
        }
        String text = json.toString();
        return text.contains("31034") || text.contains("频控") || text.toLowerCase().contains("rate");
    }

    private String buildUrl(String endpoint, Map<String, String> query) {
        String base;
        if (endpoint.startsWith("http://") || endpoint.startsWith("https://")) {
            base = endpoint;
        } else {
            String apiBase = properties.getApiBaseUrl();
            if (apiBase.endsWith("/") && endpoint.startsWith("/")) {
                base = apiBase + endpoint.substring(1);
            } else if (!apiBase.endsWith("/") && !endpoint.startsWith("/")) {
                base = apiBase + "/" + endpoint;
            } else {
                base = apiBase + endpoint;
            }
        }

        if (query == null || query.isEmpty()) return base;
        StringJoiner joiner = new StringJoiner("&");
        for (Map.Entry<String, String> e : query.entrySet()) {
            if (e.getKey() == null) continue;
            String v = e.getValue() != null ? e.getValue() : "";
            joiner.add(e.getKey() + "=" + URLEncoder.encode(v, StandardCharsets.UTF_8));
        }
        return base + (base.contains("?") ? "&" : "?") + joiner;
    }

    private String buildFormBody(Map<String, String> form) {
        if (form == null || form.isEmpty()) return "";
        StringJoiner joiner = new StringJoiner("&");
        for (Map.Entry<String, String> e : form.entrySet()) {
            if (e.getKey() == null) continue;
            String v = e.getValue() != null ? e.getValue() : "";
            joiner.add(e.getKey() + "=" + URLEncoder.encode(v, StandardCharsets.UTF_8));
        }
        return joiner.toString();
    }
}
