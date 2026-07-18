package com.synccloud.filesync.service.oauth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.config.Cloud115Properties;
import com.synccloud.filesync.entity.OAuthToken;
import com.synccloud.filesync.repository.OAuthTokenRepository;
import com.synccloud.filesync.storage.StorageProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;

/**
 * 115 网盘 OAuth 服务
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class Cloud115OAuthService {

    private final Cloud115Properties cloud115Properties;
    private final OAuthTokenRepository tokenRepository;
    private final ObjectMapper objectMapper;
    private final OAuthAccountIdHelper accountIdHelper;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(30))
            .build();

    @Transactional
    public OAuthToken exchangeCodeForToken(String code, String accountId, String accountName,
                                           String clientId, String clientSecret, String redirectUri) throws Exception {
        log.info("使用授权码获取访问令牌(provider=CLOUD115)，授权码长度: {}", code != null ? code.length() : 0);

        String finalClientId = (clientId != null && !clientId.isEmpty()) ? clientId : cloud115Properties.getClientId();
        String finalClientSecret = (clientSecret != null && !clientSecret.isEmpty()) ? clientSecret : cloud115Properties.getClientSecret();
        String finalRedirectUri = (redirectUri != null && !redirectUri.isEmpty()) ? redirectUri : cloud115Properties.getRedirectUri();

        String tokenUrl = cloud115Properties.getAuthBaseUrl() + "/open/authCodeToToken";

        String formData = String.format(
                "client_id=%s&client_secret=%s&code=%s&redirect_uri=%s&grant_type=authorization_code",
                finalClientId,
                finalClientSecret,
                code,
                URLEncoder.encode(finalRedirectUri, StandardCharsets.UTF_8)
        );

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(tokenUrl))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(formData))
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() != 200) {
            log.error("获取令牌失败，状态码: {}, 响应: {}", response.statusCode(), response.body());
            throw new RuntimeException("获取访问令牌失败: " + response.body());
        }

        JsonNode jsonNode = objectMapper.readTree(response.body());
        JsonNode dataNode = jsonNode.has("data") ? jsonNode.get("data") : jsonNode;

        String accessToken = dataNode.get("access_token").asText();
        String refreshToken = dataNode.get("refresh_token").asText();
        int expiresIn = dataNode.get("expires_in").asInt(3600);

        String resolvedAccountId = resolveCloud115AccountId(accountId, accountName);
        OAuthToken token = tokenRepository.findByAccountId(resolvedAccountId)
                .orElse(OAuthToken.builder().accountId(resolvedAccountId).build());

        token.setProvider(StorageProvider.CLOUD115);
        token.setAccessToken(accessToken);
        token.setRefreshToken(refreshToken);
        token.setExpiresAt(LocalDateTime.now().plusSeconds(expiresIn));
        token.setActive(true);
        token.setRequiresReauth(false);
        token.setClientId(finalClientId);
        token.setClientSecret(finalClientSecret);
        token.setRedirectUri(finalRedirectUri);
        String finalAccountName = (accountName != null && !accountName.isBlank()) ? accountName : resolvedAccountId;
        token.setAccountName(finalAccountName);

        return tokenRepository.save(token);
    }

    public boolean refreshToken(OAuthToken token) {
        try {
            String refreshUrl = cloud115Properties.getAuthBaseUrl() + "/open/refreshToken";

            String clientId = (token.getClientId() != null) ? token.getClientId() : cloud115Properties.getClientId();
            String clientSecret = (token.getClientSecret() != null) ? token.getClientSecret() : cloud115Properties.getClientSecret();

            String formData = new StringBuilder()
                    .append("refresh_token=").append(URLEncoder.encode(token.getRefreshToken(), StandardCharsets.UTF_8))
                    .append("&grant_type=refresh_token")
                    .append(clientId != null && !clientId.isEmpty() ? "&client_id=" + URLEncoder.encode(clientId, StandardCharsets.UTF_8) : "")
                    .append(clientSecret != null && !clientSecret.isEmpty() ? "&client_secret=" + URLEncoder.encode(clientSecret, StandardCharsets.UTF_8) : "")
                    .toString();

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(refreshUrl))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(formData))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() != 200) {
                log.error("刷新令牌失败，状态码: {}", response.statusCode());
                return false;
            }

            JsonNode jsonNode = objectMapper.readTree(response.body());
            JsonNode dataNode = jsonNode.has("data") && jsonNode.get("data").isObject() ? jsonNode.get("data") : jsonNode;

            if (jsonNode.has("state") && !jsonNode.get("state").asBoolean()) {
                int code = jsonNode.has("code") ? jsonNode.get("code").asInt() : -1;
                String errMsg = jsonNode.has("message") ? jsonNode.get("message").asText() : "unknown error";
                log.warn("刷新令牌返回失败: code={}, message={}", code, errMsg);
                if (code == 40140120) {
                    token.setActive(false);
                    tokenRepository.save(token);
                    log.warn("refresh_token 已失效，已将账号标记为非活跃，需要重新授权");
                }
                String rt = getText(dataNode, "refresh_token", "refreshToken");
                if (rt != null && !rt.isEmpty()) {
                    token.setRefreshToken(rt);
                    tokenRepository.save(token);
                    log.info("已更新新的 refresh_token");
                }
                return false;
            }

            String accessToken = getText(dataNode, "access_token", "accessToken", "token");
            if (accessToken == null && dataNode.has("data")) {
                accessToken = getText(dataNode.get("data"), "access_token", "accessToken", "token");
            }
            Integer expiresInVal = getInt(dataNode, 3600, "expires_in", "expiresIn");
            if (expiresInVal == null && dataNode.has("data")) {
                expiresInVal = getInt(dataNode.get("data"), 3600, "expires_in", "expiresIn");
            }
            if (accessToken == null) {
                log.error("刷新令牌响应解析失败: {}", response.body());
                return false;
            }
            int expiresIn = expiresInVal != null ? expiresInVal : 3600;

            token.setAccessToken(accessToken);
            if (dataNode.has("refresh_token")) {
                token.setRefreshToken(getText(dataNode, "refresh_token", "refreshToken"));
            } else if (dataNode.has("data") && dataNode.get("data").has("refresh_token")) {
                token.setRefreshToken(getText(dataNode.get("data"), "refresh_token", "refreshToken"));
            }
            token.setExpiresAt(LocalDateTime.now().plusSeconds(expiresIn));

            tokenRepository.save(token);
            log.info("成功刷新访问令牌");

            token.setRequiresReauth(false);
            return true;
        } catch (Exception e) {
            log.error("刷新令牌异常: {}", e.getMessage(), e);
            return false;
        }
    }

    String resolveCloud115AccountId(String accountId, String accountName) {
        String incoming = accountId != null ? accountId.trim() : "";
        String name = accountName != null ? accountName.trim() : "";

        if ("default".equalsIgnoreCase(incoming)) {
            OAuthToken existing = tokenRepository.findByAccountId("default").orElse(null);
            if (existing != null && !name.isBlank() && (existing.getAccountName() == null || !existing.getAccountName().equals(name))) {
                String base = accountIdHelper.sanitizeAccountId(name);
                if (base.isBlank()) {
                    base = "cloud115_" + System.currentTimeMillis();
                }
                return accountIdHelper.ensureUniqueAccountId(base);
            }
            return "default";
        }

        if (incoming.isBlank()) {
            String base = accountIdHelper.sanitizeAccountId(name);
            if (base.isBlank()) {
                base = "cloud115_" + System.currentTimeMillis();
            }
            return accountIdHelper.ensureUniqueAccountId(base);
        }

        String base = accountIdHelper.sanitizeAccountId(incoming);
        if (base.isBlank()) {
            base = "cloud115_" + System.currentTimeMillis();
        }
        return base;
    }

    private String getText(JsonNode node, String... keys) {
        if (node == null) return null;
        for (String k : keys) {
            if (node.has(k) && node.get(k) != null && !node.get(k).isNull()) {
                return node.get(k).asText(null);
            }
        }
        return null;
    }

    private Integer getInt(JsonNode node, Integer def, String... keys) {
        if (node == null) return def;
        for (String k : keys) {
            if (node.has(k) && node.get(k) != null && !node.get(k).isNull()) {
                try {
                    return node.get(k).asInt();
                } catch (Exception ignored) {}
            }
        }
        return def;
    }
}
