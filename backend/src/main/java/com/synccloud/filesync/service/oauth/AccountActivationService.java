package com.synccloud.filesync.service.oauth;

import com.synccloud.filesync.config.BaiduPanProperties;
import com.synccloud.filesync.config.Cloud115Properties;
import com.synccloud.filesync.entity.OAuthToken;
import com.synccloud.filesync.repository.OAuthTokenRepository;
import com.synccloud.filesync.service.EmailAlertNotificationService;
import com.synccloud.filesync.storage.StorageProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 账户激活与调和服务
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AccountActivationService {

    private final OAuthTokenRepository tokenRepository;
    private final Cloud115OAuthService cloud115OAuthService;
    private final BaiduPanOAuthService baiduPanOAuthService;
    private final OAuthBaseService oauthBaseService;
    private final EmailAlertNotificationService emailAlertNotificationService;
    private final Cloud115Properties cloud115Properties;
    private final BaiduPanProperties baiduPanProperties;

    /**
     * 定时令牌协调任务：刷新即将过期的令牌 + 确认所有有效账户激活状态
     */
    @Scheduled(fixedRate = 300000)
    @Transactional
    public void reconcileAllTokens() {
        List<OAuthToken> allTokens = tokenRepository.findAll();
        if (allTokens == null || allTokens.isEmpty()) return;

        for (OAuthToken token : allTokens) {
            if (skipInvalid115Account(token)) continue;
            StorageProvider provider = token.getProvider() != null ? token.getProvider() : StorageProvider.CLOUD115;

            if (token.isExpired() && (token.getRefreshToken() == null || token.getRefreshToken().isBlank())) {
                if (token.isActive()) {
                    token.setActive(false);
                    log.warn("账户令牌已失效，停用：provider={}, accountId={}", provider, token.getAccountId());
                }
                continue;
            }

            int minutesBefore = provider == StorageProvider.BAIDU_PAN
                    ? baiduPanProperties.getTokenRefreshMinutes()
                    : cloud115Properties.getTokenRefreshMinutes();
            if (token.needsRefresh(minutesBefore)) {
                log.info("令牌即将过期，自动刷新，provider={}, accountId={}", provider, token.getAccountId());
                boolean success = provider == StorageProvider.BAIDU_PAN
                        ? baiduPanOAuthService.refreshToken(token)
                        : cloud115OAuthService.refreshToken(token);
                if (emailAlertNotificationService != null) {
                    String reason = "定时自动刷新，provider=" + provider + ", 账号ID=" + token.getAccountId();
                    emailAlertNotificationService.notifyTokenRefresh(success, reason);
                }
                if (!success && provider == StorageProvider.CLOUD115) continue;
            }

            if (!token.isActive()) {
                token.setActive(true);
                log.info("自动激活账户：provider={}, accountId={}", provider, token.getAccountId());
            }
        }
    }

    /**
     * 重新激活账号（包含令牌刷新）
     */
    @Transactional
    public Map<String, Object> reactivateAccount(String accountId) {
        Map<String, Object> result = new HashMap<>();

        OAuthToken token = tokenRepository.findByAccountId(accountId).orElse(null);

        if (token == null) {
            result.put("success", false);
            result.put("message", "账号不存在");
            return result;
        }

        if (skipInvalid115Account(token)) {
            return Map.of("success", false, "requiresReauth", true, "message", "115 账号需要重新授权");
        }

        if (token.isExpired()) {
            log.info("账号令牌已过期，尝试刷新，账号ID: {}", accountId);
            boolean refreshSuccess = token.getProvider() == StorageProvider.BAIDU_PAN
                    ? baiduPanOAuthService.refreshToken(token)
                    : cloud115OAuthService.refreshToken(token);

            if (!refreshSuccess) {
                boolean reauth = token.getProvider() == StorageProvider.BAIDU_PAN || token.needs115Reauth();
                result.put("success", false);
                result.put("message", reauth ? "令牌已过期且无法自动刷新，需要重新授权" : "115 令牌刷新失败，请稍后重试或重新授权");
                result.put("requiresReauth", reauth);
                return result;
            }
        }

        oauthBaseService.setActiveAccount(accountId);

        result.put("success", true);
        result.put("message", "账号重新激活成功");
        result.put("expired", token.isExpired());
        result.put("expiresAt", token.getExpiresAt());

        log.info("账号重新激活成功，账号ID: {}", accountId);
        return result;
    }

    /**
     * 应用启动时自动激活所有账户
     */
    @Transactional
    public void autoActivateAllAccounts() {
        log.info("开始自动激活所有账户...");
        activateAllAccountsForProvider(StorageProvider.CLOUD115);
        activateAllAccountsForProvider(StorageProvider.BAIDU_PAN);
        log.info("账户自动激活完成");
    }

    /**
     * 激活指定 provider 的所有账户
     */
    @Transactional
    public void activateAllAccountsForProvider(StorageProvider provider) {
        if (provider == null) return;

        List<OAuthToken> tokens = tokenRepository.findAllByProvider(provider);
        if (tokens == null || tokens.isEmpty()) {
            log.debug("Provider {} 没有配置的账户", provider);
            return;
        }

        int activatedCount = 0;
        for (OAuthToken token : tokens) {
            if (skipInvalid115Account(token)) continue;
            if (token.isExpired() && (token.getRefreshToken() == null || token.getRefreshToken().isBlank())) {
                log.warn("账户 {} 的令牌已过期且无法刷新，跳过激活", token.getAccountId());
                continue;
            }

            if (!token.isActive()) {
                token.setActive(true);
                tokenRepository.save(token);
                activatedCount++;
                log.info("激活账户：provider={}, accountId={}", provider, token.getAccountId());
            } else {
                log.debug("账户已激活：provider={}, accountId={}, 过期={}, 有刷新令牌={}",
                        provider, token.getAccountId(), token.isExpired(),
                        token.getRefreshToken() != null && !token.getRefreshToken().isBlank());
            }
        }

        log.info("Provider {} 激活了 {} 个账户，共 {} 个账户", provider, activatedCount, tokens.size());
    }

    /**
     * 定时检查并确保所有有效账户都处于激活状态
     */
    @Transactional
    public void ensureAccountsActivated() {
        ensureProviderAccountsActivated(StorageProvider.CLOUD115);
        ensureProviderAccountsActivated(StorageProvider.BAIDU_PAN);
    }

    /**
     * 确保指定 provider 的所有有效账户都处于激活状态
     */
    @Transactional
    public void ensureProviderAccountsActivated(StorageProvider provider) {
        if (provider == null) return;

        List<OAuthToken> tokens = tokenRepository.findAllByProvider(provider);
        if (tokens == null || tokens.isEmpty()) return;

        for (OAuthToken token : tokens) {
            if (skipInvalid115Account(token)) continue;
            if (!token.isActive() && (!token.isExpired() || (token.getRefreshToken() != null && !token.getRefreshToken().isBlank()))) {
                token.setActive(true);
                tokenRepository.save(token);
                log.info("自动激活账户：provider={}, accountId={}", provider, token.getAccountId());
            }

            if (token.isActive() && token.isExpired() && (token.getRefreshToken() == null || token.getRefreshToken().isBlank())) {
                token.setActive(false);
                tokenRepository.save(token);
                log.warn("账户令牌已失效，停用：provider={}, accountId={}", provider, token.getAccountId());
            }
        }
    }

    private boolean skipInvalid115Account(OAuthToken token) {
        if (!token.needs115Reauth()) return false;
        token.setActive(false);
        token.setRequiresReauth(true);
        return true;
    }
}
