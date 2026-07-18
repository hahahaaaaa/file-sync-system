package com.synccloud.filesync.service.oauth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.config.BaiduPanProperties;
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
 * 百度网盘 OAuth 服务
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BaiduPanOAuthService {

    private final BaiduPanProperties baiduPanProperties;
    private final OAuthTokenRepository tokenRepository;
    private final ObjectMapper objectMapper;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(30))
            .build();

    @Transactional
    public OAuthToken exchangeCodeForToken(String code, String accountId, String accountName,
                                           String clientId, String clientSecret, String redirectUri) throws Exception {
        log.info("使用授权码获取访问令牌(provider=BAIDU_PAN)，授权码长度: {}", code != null ? code.length() : 0);

        String finalClientId = (clientId != null && !clientId.isEmpty()) ? clientId : baiduPanProperties.getClientId();
        String finalClientSecret = (clientSecret != null && !clientSecret.isEmpty()) ? clientSecret : baiduPanProperties.getClientSecret();
        String finalRedirectUri = (redirectUri != null && !redirectUri.isEmpty()) ? redirectUri : baiduPanProperties.getRedirectUri();
        if (finalClientId == null || finalClientId.isBlank()) {
            throw new RuntimeException("百度网盘clientId未配置");
        }
        if (finalClientSecret == null || finalClientSecret.isBlank()) {
            throw new RuntimeException("百度网盘clientSecret未配置");
        }
        if (finalRedirectUri == null || finalRedirectUri.isBlank()) {
            throw new RuntimeException("百度网盘redirectUri未配置，请在系统设置中填写或设置 BAIDU_PAN_REDIRECT_URI/baidu-pan.redirect-uri");
        }
        if (!finalRedirectUri.startsWith("http://") && !finalRedirectUri.startsWith("https://")) {
            throw new RuntimeException("百度网盘redirectUri必须是完整URL（包含http/https），例如：https://open.voltmonkey.com.cn/api/auth/baidu/callback");
        }
        if (finalRedirectUri.contains("#")) {
            throw new RuntimeException("百度网盘redirectUri不能包含#片段，请使用不带#的URL");
        }

        StringBuilder url = new StringBuilder();
        url.append(baiduPanProperties.getAuthBaseUrl()).append("/token?");
        url.append("grant_type=authorization_code");
        url.append("&code=").append(URLEncoder.encode(code, StandardCharsets.UTF_8));
        url.append("&client_id=").append(URLEncoder.encode(finalClientId, StandardCharsets.UTF_8));
        url.append("&client_secret=").append(URLEncoder.encode(finalClientSecret, StandardCharsets.UTF_8));
        url.append("&redirect_uri=").append(URLEncoder.encode(finalRedirectUri, StandardCharsets.UTF_8));

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url.toString()))
                .header("User-Agent", "pan.baidu.com")
                .GET()
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            log.error("获取令牌失败(provider=BAIDU_PAN)，状态码: {}, 响应: {}", response.statusCode(), response.body());
            throw new RuntimeException("获取访问令牌失败: " + response.body());
        }

        JsonNode jsonNode = objectMapper.readTree(response.body());
        if (jsonNode.has("error")) {
            String err = jsonNode.get("error").asText();
            String desc = jsonNode.has("error_description") ? jsonNode.get("error_description").asText() : "";
            throw new RuntimeException("获取访问令牌失败: " + err + (desc != null && !desc.isBlank() ? (", " + desc) : ""));
        }

        String accessToken = getText(jsonNode, "access_token");
        String refreshToken = getText(jsonNode, "refresh_token");
        Integer expiresInVal = getInt(jsonNode, null, "expires_in");
        int expiresIn = expiresInVal != null ? expiresInVal : 3600;

        if (accessToken == null || refreshToken == null) {
            throw new RuntimeException("获取访问令牌响应解析失败: " + response.body());
        }

        OAuthToken token = tokenRepository.findByAccountId(accountId)
                .orElse(OAuthToken.builder().accountId(accountId).build());

        token.setProvider(StorageProvider.BAIDU_PAN);
        token.setAccessToken(accessToken);
        token.setRefreshToken(refreshToken);
        token.setExpiresAt(LocalDateTime.now().plusSeconds(expiresIn));
        token.setActive(true);
        token.setRequiresReauth(false);
        token.setClientId(finalClientId);
        token.setClientSecret(finalClientSecret);
        token.setRedirectUri(finalRedirectUri);
        String finalAccountName = (accountName != null && !accountName.isBlank()) ? accountName : accountId;
        token.setAccountName(finalAccountName);

        return tokenRepository.save(token);
    }

    public boolean refreshToken(OAuthToken token) {
        try {
            String clientId = (token.getClientId() != null && !token.getClientId().isBlank()) ? token.getClientId() : baiduPanProperties.getClientId();
            String clientSecret = (token.getClientSecret() != null && !token.getClientSecret().isBlank()) ? token.getClientSecret() : baiduPanProperties.getClientSecret();

            StringBuilder url = new StringBuilder();
            url.append(baiduPanProperties.getAuthBaseUrl()).append("/token?");
            url.append("grant_type=refresh_token");
            url.append("&refresh_token=").append(URLEncoder.encode(token.getRefreshToken(), StandardCharsets.UTF_8));
            url.append("&client_id=").append(URLEncoder.encode(clientId, StandardCharsets.UTF_8));
            url.append("&client_secret=").append(URLEncoder.encode(clientSecret, StandardCharsets.UTF_8));

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(url.toString()))
                    .header("User-Agent", "pan.baidu.com")
                    .GET()
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                log.error("刷新令牌失败(provider=BAIDU_PAN)，状态码: {}, 响应: {}", response.statusCode(), response.body());
                token.setActive(false);
                token.setRequiresReauth(true);
                tokenRepository.save(token);
                return false;
            }

            JsonNode jsonNode = objectMapper.readTree(response.body());
            if (jsonNode.has("error")) {
                String err = jsonNode.get("error").asText();
                String desc = jsonNode.has("error_description") ? jsonNode.get("error_description").asText() : "";
                log.warn("刷新令牌返回失败(provider=BAIDU_PAN): {}, {}", err, desc);
                token.setActive(false);
                token.setRequiresReauth(true);
                tokenRepository.save(token);
                return false;
            }

            String accessToken = getText(jsonNode, "access_token");
            String refreshToken = getText(jsonNode, "refresh_token");
            Integer expiresInVal = getInt(jsonNode, null, "expires_in");
            int expiresIn = expiresInVal != null ? expiresInVal : 3600;

            if (accessToken == null || refreshToken == null) {
                log.error("刷新令牌响应解析失败(provider=BAIDU_PAN): {}", response.body());
                token.setActive(false);
                token.setRequiresReauth(true);
                tokenRepository.save(token);
                return false;
            }

            token.setAccessToken(accessToken);
            token.setRefreshToken(refreshToken);
            token.setExpiresAt(LocalDateTime.now().plusSeconds(expiresIn));
            token.setActive(true);
            token.setRequiresReauth(false);
            tokenRepository.save(token);
            return true;
        } catch (Exception e) {
            log.error("刷新令牌异常(provider=BAIDU_PAN): {}", e.getMessage(), e);
            token.setActive(false);
            token.setRequiresReauth(true);
            tokenRepository.save(token);
            return false;
        }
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
