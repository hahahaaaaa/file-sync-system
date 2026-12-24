package com.synccloud.filesync.service.oauth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.config.Cloud115Properties;
import com.synccloud.filesync.entity.OAuthToken;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.OAuthTokenRepository;
import com.synccloud.filesync.storage.StorageProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Map;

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

    private static final Duration TOKEN_REQUEST_TIMEOUT = Duration.ofSeconds(30);
    private static final int MAX_RESPONSE_LOG_LENGTH = 500;

    /**
     * 115 开放平台错误码说明（authCodeToToken 场景），用于把 115 的原始错误翻译成可操作的提示。
     * 参考：https://open.115.com
     */
    private static final Map<Integer, String> ERROR_HINTS = Map.ofEntries(
            Map.entry(40100000, "参数错误：请检查 client_id / client_secret / redirect_uri 是否已配置，授权码是否为空"),
            Map.entry(40140107, "应用不存在：client_id 错误"),
            Map.entry(40140108, "应用未审核通过"),
            Map.entry(40140109, "应用已被停用"),
            Map.entry(40140110, "应用已过期"),
            Map.entry(40140111, "AppSecret 错误"),
            Map.entry(40140122, "超出授权应用个数上限"),
            Map.entry(40140128, "redirect_uri 缺少协议（需以 http:// 或 https:// 开头）"),
            Map.entry(40140129, "redirect_uri 缺少域名"),
            Map.entry(40140130, "没有配置重定向域名，请到 115 应用管理中配置域名"),
            Map.entry(40140131, "redirect_uri 非法域名，必须与 115 应用管理中配置的域名一致"),
            Map.entry(40140132, "grant_type 错误"),
            Map.entry(40140133, "client_secret 验证失败（AppSecret 与 115 开放平台不一致）"),
            Map.entry(40140134, "授权码无效、已过期或已被使用（授权码一次性有效，请重新获取；并确认授权链接与提交使用的是同一个 115 应用）"),
            Map.entry(40140135, "client_id 验证失败"),
            Map.entry(40140136, "redirect_uri 验证失败（必须与生成授权链接时完全一致，并与 115 应用配置的域名一致）")
    );

    private final HttpClient httpClient = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(30))
            .build();

    @Transactional
    public OAuthToken exchangeCodeForToken(String code, String accountId, String accountName,
                                           String clientId, String clientSecret, String redirectUri) throws Exception {
        String normalizedCode = normalizeAuthCode(code);
        log.info("使用授权码获取访问令牌(provider=CLOUD115)，授权码长度: {}", normalizedCode.length());

        String finalClientId = firstNonBlank(clientId, cloud115Properties.getClientId());
        String finalClientSecret = firstNonBlank(clientSecret, cloud115Properties.getClientSecret());
        String finalRedirectUri = firstNonBlank(redirectUri, cloud115Properties.getRedirectUri());

        if (normalizedCode.isEmpty()) {
            throw new BusinessException("115 授权码为空，请重新获取授权码后再提交");
        }
        if (finalClientId.isEmpty()) {
            throw new BusinessException("115 client_id 未配置，请在「设置 → 账号配置」页面填写 Client ID");
        }
        if (finalClientSecret.isEmpty()) {
            throw new BusinessException("115 client_secret 未配置，请在「设置 → 账号配置」页面填写 Client Secret");
        }
        if (finalRedirectUri.isEmpty()) {
            throw new BusinessException("115 redirect_uri 未配置，请在「设置 → 账号配置」页面填写回调地址（需与 115 应用配置的域名一致）");
        }

        String tokenUrl = cloud115Properties.getAuthBaseUrl() + "/open/authCodeToToken";

        // 所有表单参数统一做 URL 编码，避免 secret/code 中的 +、&、= 等字符破坏表单。
        String formData = "client_id=" + encode(finalClientId)
                + "&client_secret=" + encode(finalClientSecret)
                + "&code=" + encode(normalizedCode)
                + "&redirect_uri=" + encode(finalRedirectUri)
                + "&grant_type=authorization_code";

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(tokenUrl))
                .timeout(TOKEN_REQUEST_TIMEOUT)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(formData))
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() != 200) {
            log.error("获取令牌失败，状态码: {}, 响应: {}", response.statusCode(), abbreviate(response.body()));
            throw new BusinessException("115 授权接口返回 HTTP " + response.statusCode() + ": " + abbreviate(response.body()));
        }

        JsonNode jsonNode = parseTokenResponse(response.body());
        // 115 失败时同样返回 HTTP 200，必须根据 state/code 判断，否则 data 为空会触发 NPE。
        throwIfTokenError(jsonNode, finalClientId, finalRedirectUri);
        JsonNode dataNode = jsonNode.has("data") && jsonNode.get("data").isObject()
                ? jsonNode.get("data") : jsonNode;

        String accessToken = getText(dataNode, "access_token", "accessToken", "token");
        if (accessToken == null || accessToken.isBlank()) {
            throw new BusinessException("115 授权响应中缺少 access_token: " + abbreviate(response.body()));
        }
        String refreshToken = getText(dataNode, "refresh_token", "refreshToken");
        int expiresIn = getInt(dataNode, 3600, "expires_in", "expiresIn");

        String resolvedAccountId = resolveCloud115AccountId(accountId, accountName);
        OAuthToken token = tokenRepository.findByAccountId(resolvedAccountId)
                .orElse(OAuthToken.builder().accountId(resolvedAccountId).build());

        token.setProvider(StorageProvider.CLOUD115);
        token.setAccessToken(accessToken);
        // 新授权不能沿用上一次授权的刷新凭证。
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
        if (Boolean.TRUE.equals(token.getRequiresReauth())) return false;
        if (token.getRefreshToken() == null || token.getRefreshToken().isBlank()) {
            if (token.isExpired()) requireReauth(token);
            return false;
        }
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
                    .timeout(TOKEN_REQUEST_TIMEOUT)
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

            int code = jsonNode.path("code").asInt(-1);
            if (code == 40140120 || jsonNode.path("errno").asInt() == 40140120
                    || (jsonNode.has("state") && !jsonNode.get("state").asBoolean())) {
                String errMsg = jsonNode.has("message") ? jsonNode.get("message").asText() : "unknown error";
                log.warn("刷新令牌返回失败: code={}, message={}", code, errMsg);
                String rt = getText(dataNode, "refresh_token", "refreshToken");
                if (rt != null && !rt.isBlank() && !rt.equals(token.getRefreshToken())) {
                    token.setRefreshToken(rt);
                    tokenRepository.save(token);
                    log.info("已更新新的 refresh_token");
                } else if (code == 40140120 || jsonNode.path("errno").asInt() == 40140120) {
                    requireReauth(token);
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
            if (accessToken == null || accessToken.isBlank() || expiresInVal <= 0) {
                log.error("刷新令牌响应缺少有效访问令牌或有效期");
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

            token.setRequiresReauth(false);
            tokenRepository.save(token);
            log.info("成功刷新访问令牌");
            return true;
        } catch (Exception e) {
            log.error("刷新令牌异常: {}", e.getMessage(), e);
            return false;
        }
    }

    private void requireReauth(OAuthToken token) {
        token.setActive(false);
        token.setRequiresReauth(true);
        tokenRepository.save(token);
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

    /**
     * 规范化用户粘贴的授权码：支持直接粘贴 code、完整回调 URL 或 "code=xxx&state=xxx" 查询串。
     */
    static String normalizeAuthCode(String raw) {
        if (raw == null) {
            return "";
        }
        String value = raw.trim();
        if (value.isEmpty()) {
            return "";
        }
        int codeIndex = value.indexOf("code=");
        if (codeIndex >= 0) {
            value = value.substring(codeIndex + "code=".length());
            int end = value.length();
            for (char delimiter : new char[]{'&', '#', ' ', '\r', '\n', '\t'}) {
                int idx = value.indexOf(delimiter);
                if (idx >= 0 && idx < end) {
                    end = idx;
                }
            }
            value = value.substring(0, end);
            try {
                value = URLDecoder.decode(value, StandardCharsets.UTF_8);
            } catch (IllegalArgumentException ignored) {
                // 保留原值，交给 115 判定
            }
            value = value.trim();
        }
        if (value.length() >= 2) {
            boolean quoted = (value.startsWith("\"") && value.endsWith("\""))
                    || (value.startsWith("'") && value.endsWith("'"));
            if (quoted) {
                value = value.substring(1, value.length() - 1).trim();
            }
        }
        return value;
    }

    private static String firstNonBlank(String preferred, String fallback) {
        if (preferred != null && !preferred.isBlank()) {
            return preferred.trim();
        }
        return fallback != null ? fallback.trim() : "";
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private JsonNode parseTokenResponse(String body) {
        try {
            return objectMapper.readTree(body);
        } catch (Exception e) {
            throw new BusinessException("115 授权响应不是合法 JSON: " + abbreviate(body), e);
        }
    }

    /**
     * 115 的业务错误也走 HTTP 200，这里按 state/code 判定并转换成带错误码说明的业务异常。
     */
    void throwIfTokenError(JsonNode root, String clientId, String redirectUri) {
        if (root == null || root.isNull()) {
            throw new BusinessException("115 授权响应为空");
        }
        int code = root.hasNonNull("code") ? root.get("code").asInt(0) : 0;
        JsonNode stateNode = root.get("state");
        boolean stateFailed = false;
        if (stateNode != null && !stateNode.isNull()) {
            stateFailed = stateNode.isBoolean() ? !stateNode.asBoolean() : stateNode.asInt(1) == 0;
        }
        boolean codeSuccess = code == 0 || code == 200;
        if (codeSuccess && !stateFailed) {
            return;
        }

        String message = getText(root, "message", "error", "msg");
        if (message == null || message.isBlank()) {
            message = "未知错误";
        }
        String hint = ERROR_HINTS.get(code);
        String detail = (hint == null || hint.equals(message)) ? message : message + "；" + hint;

        log.warn("115 授权码换取令牌失败: state={}, code={}, message={}, client_id={}, redirect_uri={}",
                stateNode != null ? stateNode.asText() : null, code, message, clientId, redirectUri);

        throw new BusinessException("115 授权失败(code=" + code + "): " + detail
                + "（本次 client_id=" + clientId + "，redirect_uri=" + redirectUri + "）");
    }

    private static String abbreviate(String body) {
        if (body == null) {
            return "";
        }
        String oneLine = body.replaceAll("\\s+", " ").trim();
        if (oneLine.length() <= MAX_RESPONSE_LOG_LENGTH) {
            return oneLine;
        }
        return oneLine.substring(0, MAX_RESPONSE_LOG_LENGTH) + "...";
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
