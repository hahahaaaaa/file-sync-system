package com.synccloud.filesync.service;

import com.synccloud.filesync.config.BaiduPanProperties;
import com.synccloud.filesync.config.Cloud115Properties;
import com.synccloud.filesync.entity.OAuthToken;
import com.synccloud.filesync.repository.OAuthTokenRepository;
import com.synccloud.filesync.service.oauth.AccountActivationService;
import com.synccloud.filesync.service.oauth.BaiduPanOAuthService;
import com.synccloud.filesync.service.oauth.Cloud115OAuthService;
import com.synccloud.filesync.service.oauth.OAuthBaseService;
import com.synccloud.filesync.storage.StorageProvider;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * OAuth2.0认证服务（门面）
 * 已拆分为 oauth 子包中的专项服务，此类保留以兼容现有调用方。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OAuthService {

    private final Cloud115Properties cloud115Properties;
    private final BaiduPanProperties baiduPanProperties;
    private final OAuthTokenRepository tokenRepository;
    private final ObjectMapper objectMapper;
    private final EmailAlertNotificationService emailAlertNotificationService;

    private final OAuthBaseService oauthBaseService;
    private final Cloud115OAuthService cloud115OAuthService;
    private final BaiduPanOAuthService baiduPanOAuthService;
    private final AccountActivationService accountActivationService;

    /**
     * 生成授权URL
     */
    public String getAuthorizationUrl(String state, String clientId, String redirectUri) {
        return getAuthorizationUrl(StorageProvider.CLOUD115, state, clientId, redirectUri);
    }

    public String getAuthorizationUrl(StorageProvider provider, String state, String clientId, String redirectUri) {
        StorageProvider p = provider != null ? provider : StorageProvider.CLOUD115;
        String s = state != null ? state : "filesync";

        if (p == StorageProvider.BAIDU_PAN) {
            String finalClientId = (clientId != null && !clientId.isEmpty()) ? clientId : baiduPanProperties.getClientId();
            String finalRedirectUri = (redirectUri != null && !redirectUri.isEmpty()) ? redirectUri : baiduPanProperties.getRedirectUri();
            if (finalClientId == null || finalClientId.isBlank()) {
                throw new RuntimeException("百度网盘clientId未配置");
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

            StringBuilder params = new StringBuilder();
            params.append("response_type=code");
            params.append("&client_id=").append(URLEncoder.encode(finalClientId, StandardCharsets.UTF_8));
            params.append("&redirect_uri=").append(URLEncoder.encode(finalRedirectUri, StandardCharsets.UTF_8));
            params.append("&scope=").append(URLEncoder.encode(baiduPanProperties.getScope(), StandardCharsets.UTF_8));
            params.append("&state=").append(URLEncoder.encode(s, StandardCharsets.UTF_8));
            if (baiduPanProperties.getDeviceId() != null && !baiduPanProperties.getDeviceId().isBlank()) {
                params.append("&device_id=").append(URLEncoder.encode(baiduPanProperties.getDeviceId(), StandardCharsets.UTF_8));
            }
            return baiduPanProperties.getAuthBaseUrl() + "/authorize?" + params;
        }

        String finalClientId = (clientId != null && !clientId.isEmpty()) ? clientId : cloud115Properties.getClientId();
        String finalRedirectUri = (redirectUri != null && !redirectUri.isEmpty()) ? redirectUri : cloud115Properties.getRedirectUri();

        String params = String.format(
                "client_id=%s&response_type=code&redirect_uri=%s&state=%s",
                finalClientId,
                URLEncoder.encode(finalRedirectUri, StandardCharsets.UTF_8),
                URLEncoder.encode(s, StandardCharsets.UTF_8)
        );
        return cloud115Properties.getAuthBaseUrl() + "/open/authorize?" + params;
    }

    /**
     * 使用授权码获取访问令牌
     */
    @Transactional
    public OAuthToken exchangeCodeForToken(String code, String accountId, String accountName, String clientId, String clientSecret, String redirectUri) throws Exception {
        return exchangeCodeForToken(StorageProvider.CLOUD115, code, accountId, accountName, clientId, clientSecret, redirectUri);
    }

    @Transactional
    public OAuthToken exchangeCodeForToken(StorageProvider provider, String code, String accountId, String accountName, String clientId, String clientSecret, String redirectUri) throws Exception {
        StorageProvider p = provider != null ? provider : StorageProvider.CLOUD115;
        String normalizedAccountId = oauthBaseService.normalizeAccountId(p, accountId);
        if (p == StorageProvider.BAIDU_PAN) {
            return baiduPanOAuthService.exchangeCodeForToken(code, normalizedAccountId, accountName, clientId, clientSecret, redirectUri);
        }
        return cloud115OAuthService.exchangeCodeForToken(code, normalizedAccountId, accountName, clientId, clientSecret, redirectUri);
    }

    /**
     * 刷新访问令牌
     */
    @Transactional
    public boolean refreshToken(OAuthToken token) {
        if (token == null) return false;
        StorageProvider provider = token.getProvider() != null ? token.getProvider() : StorageProvider.CLOUD115;
        if (provider == StorageProvider.BAIDU_PAN) {
            return baiduPanOAuthService.refreshToken(token);
        }
        return cloud115OAuthService.refreshToken(token);
    }

    @Transactional
    public boolean refreshTokenWithNotify(OAuthToken token, String reason) {
        boolean success = refreshToken(token);
        if (emailAlertNotificationService != null) {
            String msg = reason != null && !reason.isBlank() ? reason : "刷新令牌";
            emailAlertNotificationService.notifyTokenRefresh(success, msg);
        }
        return success;
    }

    public Optional<OAuthToken> getActiveToken() {
        return oauthBaseService.getActiveToken();
    }

    public Optional<OAuthToken> getActiveToken(StorageProvider provider) {
        return oauthBaseService.getActiveToken(provider);
    }

    public List<OAuthToken> getAllTokens() {
        return oauthBaseService.getAllTokens();
    }

    public List<OAuthToken> getAllTokens(StorageProvider provider) {
        return oauthBaseService.getAllTokens(provider);
    }

    public Optional<OAuthToken> getToken(String accountId) {
        return oauthBaseService.getToken(accountId);
    }

    public Optional<OAuthToken> getTokenByDbId(Long id) {
        return oauthBaseService.getTokenByDbId(id);
    }

    @Transactional
    public OAuthToken updateAccountName(String accountId, String accountName) {
        return oauthBaseService.updateAccountName(accountId, accountName);
    }

    @Transactional
    public void setActiveAccount(String accountId) {
        oauthBaseService.setActiveAccount(accountId);
    }

    @Transactional
    public void setActiveAccount(StorageProvider provider, String accountId) {
        oauthBaseService.setActiveAccount(provider, accountId);
    }

    @Transactional
    public void deleteToken(String accountId) {
        oauthBaseService.deleteToken(accountId);
    }

    @Transactional
    public Map<String, Object> reactivateAccount(String accountId) {
        return accountActivationService.reactivateAccount(accountId);
    }

    @Transactional
    public void autoActivateAllAccounts() {
        accountActivationService.autoActivateAllAccounts();
    }

    @Transactional
    public void activateAllAccountsForProvider(StorageProvider provider) {
        accountActivationService.activateAllAccountsForProvider(provider);
    }

    @Transactional
    public void ensureAccountsActivated() {
        accountActivationService.ensureAccountsActivated();
    }

    @Transactional
    public void ensureProviderAccountsActivated(StorageProvider provider) {
        accountActivationService.ensureProviderAccountsActivated(provider);
    }

    /**
     * 定时令牌协调任务（已迁移至 AccountActivationService）
     */
    @Transactional
    public void reconcileAllTokens() {
        accountActivationService.reconcileAllTokens();
    }
}
