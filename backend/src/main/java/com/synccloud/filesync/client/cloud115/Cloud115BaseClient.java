package com.synccloud.filesync.client.cloud115;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.config.Cloud115Properties;
import com.synccloud.filesync.entity.OAuthToken;
import com.synccloud.filesync.entity.SyncHistory;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.exception.Cloud115AccountIssueException;
import com.synccloud.filesync.repository.SyncHistoryRepository;
import com.synccloud.filesync.service.Cloud115AccountIssueService;
import com.synccloud.filesync.service.EmailAlertNotificationService;
import com.synccloud.filesync.service.OAuthService;
import com.synccloud.filesync.service.RateLimitService;
import com.synccloud.filesync.service.TaskPauseCoordinatorService;
import com.synccloud.filesync.storage.StorageProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.StringJoiner;
import java.util.concurrent.CompletableFuture;

/**
 * 115网盘API基础客户端
 * 负责HTTP基础请求、Token获取、RateLimit控制
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class Cloud115BaseClient {

    private final Cloud115Properties properties;
    private final OAuthService oAuthService;
    private final ObjectMapper objectMapper;
    private final RateLimitService rateLimitService;
    private final Cloud115AccountIssueService accountIssueService;
    private final EmailAlertNotificationService emailService;
    private final ObjectProvider<TaskPauseCoordinatorService> taskPauseCoordinatorProvider;
    private final SyncHistoryRepository syncHistoryRepository;

    // 请求间隔控制（毫秒）
    private static final long REQUEST_INTERVAL_MS = 200;
    private volatile long lastRequestTime = 0;

    public OAuthToken requireToken(String targetAccountId) {
        if (targetAccountId != null && !targetAccountId.isBlank()) {
            return oAuthService.getToken(targetAccountId)
                    .orElseThrow(() -> new RuntimeException("没有可用的访问令牌"));
        }
        return oAuthService.getActiveToken()
                .orElseThrow(() -> new RuntimeException("没有可用的访问令牌"));
    }

    public JsonNode makeApiRequest(String method, String endpoint, Map<String, String> params, Map<String, String> data) throws Exception {
        return makeApiRequest(method, endpoint, params, data, false, null);
    }

    public JsonNode makeApiRequest(String method, String endpoint, Map<String, String> params, Map<String, String> data, boolean isRetry) throws Exception {
        return makeApiRequest(method, endpoint, params, data, isRetry, null);
    }

    public JsonNode makeApiRequest(String method, String endpoint, Map<String, String> params, Map<String, String> data, boolean isRetry, String targetAccountId) throws Exception {
        if (accountIssueService != null && accountIssueService.isBlocked()) {
            var st = accountIssueService.getStatus();
            throw new Cloud115AccountIssueException(
                    "115账号异常：请在手机App完成验证/激活后，在系统设置页点击\"已完成验证，继续运行\"",
                    st != null ? st.getErrorCode() : null,
                    st != null ? st.getCaptchaUrl() : null
            );
        }
        OAuthToken token = requireToken(targetAccountId);
        String accountId = token.getAccountId();

        // 检查是否处于风控状态
        if (rateLimitService.isRateLimited(StorageProvider.CLOUD115, accountId, null)) {
            long remaining = rateLimitService.getRemainingWaitSeconds(StorageProvider.CLOUD115, accountId, null);
            log.warn("当前API处于风控状态，等待 {} 秒", remaining);
            if (!isRetry) {
                CompletableFuture<JsonNode> future = new CompletableFuture<>();
                String requestId = "cloud115-" + method + "-" + endpoint + "-" + System.currentTimeMillis();
                String description = "115 API请求(风控入队): " + method + " " + endpoint;
                rateLimitService.addPendingRequest(
                        StorageProvider.CLOUD115,
                        accountId,
                        null,
                        requestId,
                        description,
                        () -> makeApiRequest(method, endpoint, params, data, true, targetAccountId),
                        future
                );
                try {
                    return future.get();
                } catch (Exception e) {
                    throw new RuntimeException("API风控入队请求执行失败: " + e.getMessage(), e);
                }
            }
            throw new RuntimeException("API风控中，请稍后重试（剩余 " + remaining + " 秒）");
        }

        // 请求间隔控制，避免请求过于密集
        synchronized (this) {
            long now = System.currentTimeMillis();
            long elapsed = now - lastRequestTime;
            if (elapsed < REQUEST_INTERVAL_MS) {
                try {
                    Thread.sleep(REQUEST_INTERVAL_MS - elapsed);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            lastRequestTime = System.currentTimeMillis();
        }

        // 检查令牌是否需要刷新
        if (token.needsRefresh(properties.getTokenRefreshMinutes())) {
            log.info("访问令牌即将过期，尝试刷新");
            if (oAuthService.refreshTokenWithNotify(token, "访问令牌即将过期自动刷新")) {
                token = requireToken(targetAccountId);
                accountId = token.getAccountId();
            } else {
                log.error("刷新访问令牌失败");
                // 如果令牌已经过期，则必须抛出异常
                if (token.isExpired()) {
                    throw new RuntimeException("刷新访问令牌失败且令牌已过期");
                }
                log.warn("虽然刷新失败，但令牌尚未过期，尝试使用旧令牌继续请求");
            }
        }

        String baseUrl = properties.getApiBaseUrl();
        StringBuilder urlBuilder = new StringBuilder(baseUrl);

        // 确保baseUrl和endpoint之间有且仅有一个斜杠
        if (baseUrl.endsWith("/") && endpoint.startsWith("/")) {
            urlBuilder.append(endpoint.substring(1));
        } else if (!baseUrl.endsWith("/") && !endpoint.startsWith("/")) {
            urlBuilder.append("/").append(endpoint);
        } else {
            urlBuilder.append(endpoint);
        }

        if (params != null && !params.isEmpty()) {
            urlBuilder.append("?");
            StringJoiner joiner = new StringJoiner("&");
            for (Map.Entry<String, String> entry : params.entrySet()) {
                if (entry.getValue() != null) {
                    joiner.add(entry.getKey() + "=" + URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8));
                }
            }
            urlBuilder.append(joiner);
        }

        String requestUrl = urlBuilder.toString();
        log.info("发送API请求: {} {} 参数: {}", method, requestUrl, data);

        String postBody = null;
        if ("POST".equalsIgnoreCase(method) && data != null && !data.isEmpty()) {
            StringJoiner joiner = new StringJoiner("&");
            for (Map.Entry<String, String> entry : data.entrySet()) {
                if (entry.getValue() != null) {
                    joiner.add(entry.getKey() + "=" + URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8));
                }
            }
            if (joiner.length() > 0) {
                postBody = joiner.toString();
            }
        }

        try {
            if (rateLimitService.isRateLimited(StorageProvider.CLOUD115, accountId, null)) {
                long remaining = rateLimitService.getRemainingWaitSeconds(StorageProvider.CLOUD115, accountId, null);
                log.warn("当前API处于风控状态，等待 {} 秒", remaining);
                if (!isRetry) {
                    CompletableFuture<JsonNode> future = new CompletableFuture<>();
                    String requestId = "cloud115-" + method + "-" + endpoint + "-" + System.currentTimeMillis();
                    String description = "115 API请求(风控入队): " + method + " " + endpoint;
                    rateLimitService.addPendingRequest(
                            StorageProvider.CLOUD115,
                            accountId,
                            null,
                            requestId,
                            description,
                            () -> makeApiRequest(method, endpoint, params, data, true, targetAccountId),
                            future
                    );
                    try {
                        return future.get();
                    } catch (Exception e) {
                        throw new RuntimeException("API风控入队请求执行失败: " + e.getMessage(), e);
                    }
                }
                throw new RuntimeException("API风控中，请稍后重试（剩余 " + remaining + " 秒）");
            }
            // 使用 HttpURLConnection 避免 java.net.http.HttpClient 的 SSL 死循环 bug
            ApiResult response = sendApiRequest(requestUrl, method, token.getAccessToken(), postBody);

            log.debug("API响应状态码: {}", response.statusCode);

            if (response.statusCode == 200) {
                rateLimitService.confirmCleared(StorageProvider.CLOUD115, accountId, null);

                JsonNode result = objectMapper.readTree(response.body);
                if (result.has("state") && !result.get("state").asBoolean()) {
                    int errCode = result.has("code") ? result.get("code").asInt() : 0;
                    if ((errCode == 40140125 || errCode == 990001) && !isRetry) {
                        log.warn("检测到Token失效(code={})，尝试刷新Token...", errCode);
                        TaskPauseCoordinatorService coord = taskPauseCoordinatorProvider != null ? taskPauseCoordinatorProvider.getIfAvailable() : null;
                        if (coord != null) {
                            coord.pauseAllRunningCloud115Tasks("115 Access Token 无效", String.valueOf(errCode), null);
                        }
                        try {
                            Optional<OAuthToken> tokenOpt = (targetAccountId != null && !targetAccountId.isBlank())
                                    ? oAuthService.getToken(targetAccountId)
                                    : oAuthService.getActiveToken();
                            if (tokenOpt.isPresent()) {
                                boolean refreshed = oAuthService.refreshTokenWithNotify(tokenOpt.get(), "Token失效(code=" + errCode + ")自动刷新");
                                if (refreshed) {
                                    return makeApiRequest(method, endpoint, params, data, true, targetAccountId);
                                }
                            } else {
                                emailService.notifyTokenRefresh(false, "Token失效 (code=" + errCode + ")，且未找到活跃Token");
                            }
                        } catch (Exception e) {
                            log.error("自动刷新Token异常", e);
                            emailService.notifyTokenRefresh(false, "自动刷新Token异常: " + e.getMessage());
                        }
                    }

                    log.error("API返回错误: {}", response.body);
                    if (errCode == 770004) {
                        rateLimitService.triggerRateLimit(
                                StorageProvider.CLOUD115,
                                accountId,
                                null,
                                "115接口访问上限",
                                "115 API请求(770004): " + method + " " + endpoint
                        );
                        if (!isRetry) {
                            CompletableFuture<JsonNode> future = new CompletableFuture<>();
                            String requestId = "cloud115-770004-" + method + "-" + endpoint + "-" + System.currentTimeMillis();
                            String description = "115 API请求(770004风控入队): " + method + " " + endpoint;
                            rateLimitService.addPendingRequest(
                                    StorageProvider.CLOUD115,
                                    accountId,
                                    null,
                                    requestId,
                                    description,
                                    () -> makeApiRequest(method, endpoint, params, data, true, targetAccountId),
                                    future
                            );
                            try {
                                return future.get();
                            } catch (Exception e) {
                                throw new RuntimeException("API风控入队请求执行失败: " + e.getMessage(), e);
                            }
                        }
                        throw new RuntimeException("115接口访问上限(770004)，请稍后重试");
                    }
                    handleAccountIssueIfNeeded(result);
                    String message = result.has("message") ? result.get("message").asText() : "115 API返回错误";
                    String codeText = result.has("code") ? result.get("code").asText() : "";
                    String detail = codeText != null && !codeText.isBlank() ? (message + " (code=" + codeText + ")") : message;
                    throw new BusinessException(detail);
                }
                return result;
            } else if (response.statusCode == 405) {
                log.warn("收到405错误，可能是API风控：{} {}", method, endpoint);
                rateLimitService.triggerRateLimit(
                        StorageProvider.CLOUD115,
                        accountId,
                        null,
                        "API请求触发风控(405)",
                        "115 API请求(405): " + method + " " + endpoint
                );
                if (!isRetry) {
                    CompletableFuture<JsonNode> future = new CompletableFuture<>();
                    String requestId = "cloud115-405-" + method + "-" + endpoint + "-" + System.currentTimeMillis();
                    String description = "115 API请求(405风控入队): " + method + " " + endpoint;
                    rateLimitService.addPendingRequest(
                            StorageProvider.CLOUD115,
                            accountId,
                            null,
                            requestId,
                            description,
                            () -> makeApiRequest(method, endpoint, params, data, true, targetAccountId),
                            future
                    );
                    try {
                        return future.get();
                    } catch (Exception e) {
                        throw new RuntimeException("API风控入队请求执行失败: " + e.getMessage(), e);
                    }
                }
                throw new RuntimeException("API请求触发风控(405)，请稍后重试");
            } else if (response.statusCode == 429) {
                log.warn("收到429错误，API请求过多");
                rateLimitService.triggerRateLimit(
                        StorageProvider.CLOUD115,
                        accountId,
                        null,
                        "API请求过多(429)",
                        "115 API请求(429): " + method + " " + endpoint
                );
                if (!isRetry) {
                    CompletableFuture<JsonNode> future = new CompletableFuture<>();
                    String requestId = "cloud115-429-" + method + "-" + endpoint + "-" + System.currentTimeMillis();
                    String description = "115 API请求(429风控入队): " + method + " " + endpoint;
                    rateLimitService.addPendingRequest(
                            StorageProvider.CLOUD115,
                            accountId,
                            null,
                            requestId,
                            description,
                            () -> makeApiRequest(method, endpoint, params, data, true, targetAccountId),
                            future
                    );
                    try {
                        return future.get();
                    } catch (Exception e) {
                        throw new RuntimeException("API风控入队请求执行失败: " + e.getMessage(), e);
                    }
                }
                throw new RuntimeException("API请求过多(429)，请稍后重试");
            }

            log.error("API请求失败: {} - {}", response.statusCode, response.body);
            return null;
        } catch (java.net.ConnectException e) {
            log.error("无法连接到115 API服务器: {} - 请检查网络连接或防火墙设置", requestUrl);
            throw new RuntimeException("无法连接到115 API服务器，请检查网络连接: " + e.getMessage(), e);
        }
    }

    /**
     * 使用 HttpURLConnection 发送 API 请求，避免 java.net.http.HttpClient 的 SSL 死循环 bug。
     */
    private ApiResult sendApiRequest(String url, String method, String accessToken, String postBody) throws Exception {
        URI uri = URI.create(url);
        HttpURLConnection conn = (HttpURLConnection) uri.toURL().openConnection();
        conn.setRequestMethod(method);
        conn.setConnectTimeout(30000);
        conn.setReadTimeout(30000);
        conn.setInstanceFollowRedirects(true);
        conn.setUseCaches(false);
        conn.setRequestProperty("Connection", "close");
        conn.setRequestProperty("Authorization", "Bearer " + accessToken);
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36");

        if ("POST".equalsIgnoreCase(method)) {
            conn.setDoOutput(true);
            if (postBody != null && !postBody.isEmpty()) {
                conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                try (OutputStream out = conn.getOutputStream()) {
                    out.write(postBody.getBytes(StandardCharsets.UTF_8));
                }
            }
        }

        int statusCode = conn.getResponseCode();
        String body;
        if (statusCode >= 200 && statusCode < 300) {
            try (InputStream in = conn.getInputStream()) {
                body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
        } else {
            try (InputStream err = conn.getErrorStream()) {
                body = err != null ? new String(err.readAllBytes(), StandardCharsets.UTF_8) : "";
            }
        }
        conn.disconnect();
        return new ApiResult(statusCode, body);
    }

    /**
     * 使用 HttpURLConnection 发送下载请求，返回 InputStream。
     * 用于 Cloud115DownloadClient 下载文件。
     */
    public InputStream sendDownloadRequest(String url, Map<String, String> extraHeaders) throws Exception {
        URI uri = URI.create(url);
        HttpURLConnection conn = (HttpURLConnection) uri.toURL().openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(30000);
        conn.setReadTimeout(30000);
        conn.setInstanceFollowRedirects(true);
        conn.setUseCaches(false);
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36");
        conn.setRequestProperty("Referer", "https://115.com/");
        if (extraHeaders != null) {
            for (Map.Entry<String, String> e : extraHeaders.entrySet()) {
                if (e.getValue() != null) {
                    conn.setRequestProperty(e.getKey(), e.getValue());
                }
            }
        }

        int statusCode = conn.getResponseCode();
        if (statusCode == 200 || statusCode == 206) {
            return conn.getInputStream();
        }
        conn.disconnect();
        return null;
    }

    private static class ApiResult {
        final int statusCode;
        final String body;

        ApiResult(int statusCode, String body) {
            this.statusCode = statusCode;
            this.body = body;
        }
    }

    private void handleAccountIssueIfNeeded(JsonNode result) {
        String code = result.has("code") ? result.get("code").asText() : null;
        String error = result.has("error") ? result.get("error").asText() : null;
        String message = result.has("message") ? result.get("message").asText() : null;
        String captchaUrl = null;
        if (result.has("data") && result.get("data").has("url")) {
            captchaUrl = result.get("data").get("url").asText();
        }
        String combined = (error == null ? "" : error) + " " + (message == null ? "" : message) + " " + (captchaUrl == null ? "" : captchaUrl);
        boolean isCaptcha = combined.contains("captcha.api.115.com") || combined.contains("security_code");
        boolean isAbnormal = "911".equals(code) || combined.contains("账号异常") || combined.contains("验证激活");
        if (!isCaptcha && !isAbnormal) return;

        boolean newlyBlocked = false;
        if (accountIssueService != null) {
            newlyBlocked = accountIssueService.markBlocked("115账号异常，请登录手机App验证激活后继续", code, captchaUrl);
        }
        TaskPauseCoordinatorService coord = taskPauseCoordinatorProvider != null ? taskPauseCoordinatorProvider.getIfAvailable() : null;
        if (coord != null) coord.pauseAllRunningSyncTasks("115账号异常，请登录手机App验证激活后继续", code, captchaUrl);
        if (newlyBlocked) {
            try {
                String msg = "115账号异常：请在手机App完成验证/激活后继续";
                if (code != null && !code.isBlank()) msg = msg + ", code=" + code;
                if (captchaUrl != null && !captchaUrl.isBlank()) msg = msg + ", captchaUrl=" + captchaUrl;
                syncHistoryRepository.save(SyncHistory.builder()
                        .syncTaskId(0L)
                        .operationType(SyncHistory.OperationType.ACCOUNT_ISSUE_PAUSE)
                        .status(SyncHistory.OperationStatus.SKIPPED)
                        .fileName("系统")
                        .errorMessage(msg)
                        .durationMs(0L)
                        .build());
            } catch (Exception ignored) {
            }
        }

        throw new Cloud115AccountIssueException(
                "115账号异常：请在手机App完成验证/激活后，在系统设置页点击\"已完成验证，继续运行\"",
                code,
                captchaUrl
        );
    }
}
