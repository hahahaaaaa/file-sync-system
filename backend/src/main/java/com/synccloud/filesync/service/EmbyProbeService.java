package com.synccloud.filesync.service;

import com.synccloud.filesync.dto.EmbyAccountDTO;
import com.synccloud.filesync.entity.EmbyAccount;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class EmbyProbeService {

    private final EmbyAccountService embyAccountService;
    private final EmbyClient embyClient;

    /**
     * 每30分钟探测一次所有启用的Emby账号
     */
    @Scheduled(fixedRate = 1800000)
    public void probeAccounts() {
        log.debug("开始探测Emby账号可用性...");
        List<EmbyAccountDTO> accounts = embyAccountService.listSafe(true);
        if (accounts == null || accounts.isEmpty()) return;

        for (EmbyAccountDTO dto : accounts) {
            try {
                EmbyAccount account = embyAccountService.getById(dto.getId());
                probeAccount(account);
            } catch (Exception e) {
                log.error("探测流程异常: id={}", dto.getId(), e);
            }
        }
    }
    
    public void probeAccount(Long id) {
        try {
            EmbyAccount account = embyAccountService.getById(id);
            probeAccount(account);
        } catch (Exception e) {
            log.error("探测指定账号失败: id={}", id, e);
        }
    }

    private void probeAccount(EmbyAccount account) {
        if (account == null) return;
        
        String key = embyAccountService.resolveApiKey(account);
        if (key == null || key.isBlank()) {
            embyAccountService.updateStatus(account.getId(), "OFFLINE", "未配置API Key");
            return;
        }

        try {
            // 使用 listUsers 接口验证服务器连通性及API Key有效性
            embyClient.listUsers(account.getServerUrl(), key);
            
            embyAccountService.updateStatus(account.getId(), "ONLINE", null);
            log.debug("Emby账号探测在线: {}", account.getName());
        } catch (Exception e) {
            String errorMsg = e.getClass().getSimpleName() + ": " + e.getMessage();
            if (e.getCause() != null) {
                errorMsg += " (" + e.getCause().getMessage() + ")";
            }
            embyAccountService.updateStatus(account.getId(), "OFFLINE", errorMsg);
            log.warn("Emby账号探测离线: {} - {}", account.getName(), errorMsg);
        }
    }
}
