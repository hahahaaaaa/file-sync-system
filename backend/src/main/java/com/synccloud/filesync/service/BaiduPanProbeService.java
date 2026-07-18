package com.synccloud.filesync.service;

import com.synccloud.filesync.client.BaiduPanApiClient;
import com.synccloud.filesync.entity.OAuthToken;
import com.synccloud.filesync.repository.OAuthTokenRepository;
import com.synccloud.filesync.storage.StorageProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 百度网盘账号可用性探测服务
 * 定时探测账号有效性，触发自动刷新或报警
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BaiduPanProbeService {

    private final OAuthService oAuthService;
    private final BaiduPanApiClient baiduPanApiClient;
    private final OAuthTokenRepository tokenRepository;

    /**
     * 每30分钟探测一次所有活跃的百度网盘账号
     */
    @Scheduled(fixedRate = 1800000) 
    public void probeAccounts() {
        log.debug("开始探测百度网盘账号可用性...");
        List<OAuthToken> tokens = oAuthService.getAllTokens(StorageProvider.BAIDU_PAN);
        if (tokens == null || tokens.isEmpty()) return;

        for (OAuthToken token : tokens) {
            if (!token.isActive()) continue;
            
            try {
                baiduPanApiClient.quota(1, 1, token.getId());
                if (Boolean.TRUE.equals(token.getRequiresReauth())) {
                    token.setRequiresReauth(false);
                    tokenRepository.save(token);
                }
                
                log.debug("百度网盘账号探测成功: {} ({})", token.getAccountName(), token.getAccountId());
            } catch (Exception e) {
                log.warn("百度网盘账号探测失败: {} ({}) - {}", token.getAccountName(), token.getAccountId(), e.getMessage());
                if (!Boolean.TRUE.equals(token.getRequiresReauth())) {
                    token.setRequiresReauth(true);
                    tokenRepository.save(token);
                }
                // 如果连续失败多次，可以考虑标记为 inactive，目前先依赖日志和邮件报警
            }
        }
    }
}
