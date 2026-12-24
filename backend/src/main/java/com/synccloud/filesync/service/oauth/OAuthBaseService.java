package com.synccloud.filesync.service.oauth;

import com.synccloud.filesync.entity.OAuthToken;
import com.synccloud.filesync.repository.OAuthTokenRepository;
import com.synccloud.filesync.storage.StorageProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * OAuth 基础服务：Token 存储、查询、通用工具
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OAuthBaseService {

    private final OAuthTokenRepository tokenRepository;
    private final Cloud115OAuthService cloud115OAuthService;
    private final BaiduPanOAuthService baiduPanOAuthService;
    private final OAuthAccountIdHelper accountIdHelper;

    /**
     * 获取当前活跃令牌
     */
    public Optional<OAuthToken> getActiveToken() {
        return getActiveToken(StorageProvider.CLOUD115);
    }

    public Optional<OAuthToken> getActiveToken(StorageProvider provider) {
        StorageProvider p = provider != null ? provider : StorageProvider.CLOUD115;
        List<OAuthToken> activeTokens = tokenRepository.findAllByProviderAndActiveTrue(p);
        if (activeTokens == null || activeTokens.isEmpty()) return Optional.empty();

        OAuthToken latest = activeTokens.stream()
                .max(Comparator.comparing(OAuthToken::getUpdatedAt, Comparator.nullsLast(Comparator.naturalOrder())))
                .orElse(activeTokens.get(0));

        for (OAuthToken t : activeTokens) {
            if (t.getId() != null && latest.getId() != null && !t.getId().equals(latest.getId())) {
                t.setActive(false);
            }
        }
        tokenRepository.saveAll(activeTokens);

        return Optional.of(latest);
    }

    /**
     * 获取所有账号令牌
     */
    public List<OAuthToken> getAllTokens() {
        return tokenRepository.findAll();
    }

    public List<OAuthToken> getAllTokens(StorageProvider provider) {
        StorageProvider p = provider != null ? provider : StorageProvider.CLOUD115;
        return tokenRepository.findAllByProvider(p);
    }

    public Optional<OAuthToken> getToken(String accountId) {
        try {
            Long dbId = Long.parseLong(accountId);
            Optional<OAuthToken> byId = tokenRepository.findById(dbId);
            if (byId.isPresent()) {
                OAuthToken token = byId.get();
                if (!token.isActive() && !token.needs115Reauth()) {
                    log.info("自动激活令牌：dbId={}, accountId={}", dbId, token.getAccountId());
                    token.setActive(true);
                    tokenRepository.save(token);
                }
                if (token.isExpired() && token.getRefreshToken() != null && !token.getRefreshToken().isBlank()) {
                    log.debug("令牌已过期，自动刷新：dbId={}", dbId);
                    refreshToken(token);
                    return tokenRepository.findById(dbId);
                }
                return byId;
            }
            log.warn("通过数据库 ID 未找到令牌：dbId={}", dbId);
            return byId;
        } catch (NumberFormatException ignored) {
        }

        Optional<OAuthToken> result = tokenRepository.findByAccountId(accountId);
        if (result.isPresent()) {
            OAuthToken token = result.get();
            if (token.isExpired() && token.getRefreshToken() != null && !token.getRefreshToken().isBlank()) {
                log.debug("令牌已过期，自动刷新：accountId={}", accountId);
                refreshToken(token);
                return tokenRepository.findByAccountId(accountId);
            }
            return result;
        }
        log.warn("未找到令牌：accountId={}", accountId);
        return Optional.empty();
    }

    private void refreshToken(OAuthToken token) {
        if (token == null) return;
        StorageProvider provider = token.getProvider() != null ? token.getProvider() : StorageProvider.CLOUD115;
        if (provider == StorageProvider.BAIDU_PAN) {
            baiduPanOAuthService.refreshToken(token);
        } else {
            cloud115OAuthService.refreshToken(token);
        }
    }

    public Optional<OAuthToken> getTokenByDbId(Long id) {
        if (id == null) return Optional.empty();
        return tokenRepository.findById(id);
    }

    @Transactional
    public OAuthToken updateAccountName(String accountId, String accountName) {
        OAuthToken token = tokenRepository.findByAccountId(accountId)
                .orElseThrow(() -> new IllegalArgumentException("账号不存在: " + accountId));
        log.info("更新账号名称: accountId={}, oldName={}, newName={}", accountId, token.getAccountName(), accountName);
        token.setAccountName(accountName);
        return tokenRepository.save(token);
    }

    /**
     * 设置活跃账号
     */
    @Transactional
    public void setActiveAccount(String accountId) {
        OAuthToken token = tokenRepository.findByAccountId(accountId).orElse(null);
        if (token == null) return;
        log.info("切换活跃账号: accountId={}, provider={}", accountId, token.getProvider());
        setActiveAccount(token.getProvider() != null ? token.getProvider() : StorageProvider.CLOUD115, token.getAccountId());
    }

    @Transactional
    public void setActiveAccount(StorageProvider provider, String accountId) {
        StorageProvider p = provider != null ? provider : StorageProvider.CLOUD115;
        String normalizedAccountId = normalizeAccountId(p, accountId);

        List<OAuthToken> tokens = tokenRepository.findAllByProvider(p);
        List<OAuthToken> changed = new java.util.ArrayList<>();
        for (OAuthToken t : tokens) {
            boolean shouldActive = normalizedAccountId != null && normalizedAccountId.equals(t.getAccountId());
            if (shouldActive && t.needs115Reauth()) {
                throw new IllegalArgumentException("115 账号需要重新授权");
            }
            if (t.isActive() != shouldActive) {
                t.setActive(shouldActive);
                changed.add(t);
            }
        }
        if (!changed.isEmpty()) {
            tokenRepository.saveAll(changed);
            log.info("切换活跃账号: provider={}, accountId={}, 变更账号数={}", p, normalizedAccountId, changed.size());
        }
    }

    /**
     * 删除账号令牌
     */
    @Transactional
    public void deleteToken(String accountId) {
        log.info("开始删除账号令牌，accountId={}", accountId);
        try {
            int deleted = tokenRepository.deleteByAccountIdNative(accountId);
            if (deleted > 0) {
                log.info("成功删除账号令牌，accountId={}", accountId);
            } else {
                log.warn("未找到要删除的令牌，accountId={}", accountId);
            }
        } catch (Exception e) {
            log.error("删除令牌失败，accountId={}", accountId, e);
            throw e;
        }
    }

    public String sanitizeAccountId(String input) {
        return accountIdHelper.sanitizeAccountId(input);
    }

    public String ensureUniqueAccountId(String base) {
        return accountIdHelper.ensureUniqueAccountId(base);
    }

    public String normalizeAccountId(StorageProvider provider, String accountId) {
        StorageProvider p = provider != null ? provider : StorageProvider.CLOUD115;
        String id = accountId != null ? accountId.trim() : "";
        if (id.isEmpty()) {
            return p == StorageProvider.BAIDU_PAN ? "baidu_default" : "";
        }
        if (p == StorageProvider.BAIDU_PAN && "default".equalsIgnoreCase(id)) {
            return "baidu_default";
        }
        return id;
    }


}
