package com.synccloud.filesync.service;

import com.synccloud.filesync.config.Cloud115Properties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 网络状态检测服务
 * 检测是否能够访问云端服务
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NetworkStatusService {
    
    private final EmailAlertNotificationService emailAlertNotificationService;
    private final Cloud115Properties cloud115Properties;
    private final AtomicBoolean online = new AtomicBoolean(true);
    private final AtomicLong lastCheckTime = new AtomicLong(0);
    private final AtomicLong lastOnlineTime = new AtomicLong(System.currentTimeMillis());
    
    /**
     * 检查间隔（毫秒）
     */
    private static final long CHECK_INTERVAL = 30000; // 30秒
    
    /**
     * 连接超时（毫秒）
     */
    private static final int CONNECT_TIMEOUT = 5000; // 5秒
    
    /**
     * 检测URL列表（按优先级）
     */
    private static final String[] CHECK_URLS = {
        "https://www.baidu.com",          // 备用检测地址
        "https://www.qq.com"              // 备用检测地址
    };
    
    /**
     * 定时检查网络状态
     * 每5秒执行一次
     */
    @Scheduled(fixedRate = 5000)
    public void scheduledCheck() {
        isOnline(true);
    }

    /**
     * 检查网络是否在线
     * @param forceCheck 是否强制检查（忽略缓存）
     * @return true=在线，false=离线
     */
    public boolean isOnline(boolean forceCheck) {
        long now = System.currentTimeMillis();
        long lastCheck = lastCheckTime.get();
        
        // 如果不强制检查且距离上次检查不到CHECK_INTERVAL，返回缓存结果
        if (!forceCheck && (now - lastCheck) < CHECK_INTERVAL) {
            return online.get();
        }
        
        // 执行网络检查
        boolean currentStatus = checkNetworkConnectivity();
        
        boolean previousStatus = online.get();
        if (currentStatus != previousStatus) {
            if (currentStatus) {
                long offlineDuration = now - lastOnlineTime.get();
                log.info("网络状态变更: 离线 -> 在线");
                if (emailAlertNotificationService != null) {
                    emailAlertNotificationService.notifyNetworkStatusChanged(true, offlineDuration);
                }
                lastOnlineTime.set(now);
            } else {
                log.warn("网络状态变更: 在线 -> 离线");
                if (emailAlertNotificationService != null) {
                    emailAlertNotificationService.notifyNetworkStatusChanged(false, 0);
                }
            }
        }
        
        online.set(currentStatus);
        lastCheckTime.set(now);
        
        return currentStatus;
    }
    
    /**
     * 检查网络是否在线（使用缓存）
     */
    public boolean isOnline() {
        return isOnline(false);
    }
    
    /**
     * 执行实际的网络连接检查
     */
    private boolean checkNetworkConnectivity() {
        for (String urlString : getCheckUrls()) {
            try {
                URL url = new URL(urlString);
                HttpURLConnection connection = (HttpURLConnection) url.openConnection();
                connection.setConnectTimeout(CONNECT_TIMEOUT);
                connection.setReadTimeout(CONNECT_TIMEOUT);
                connection.setRequestMethod("HEAD");
                connection.setInstanceFollowRedirects(false);
                
                int responseCode = connection.getResponseCode();
                connection.disconnect();
                
                if (responseCode >= 200 && responseCode < 500) {
                    log.debug("网络检查成功: {} (HTTP {})", urlString, responseCode);
                    return true;
                }
                
            } catch (IOException e) {
                log.debug("网络检查失败: {} - {}", urlString, e.getMessage());
            }
        }
        
        log.warn("所有网络检查点均失败，判定为离线");
        return false;
    }

    private List<String> getCheckUrls() {
        List<String> urls = new ArrayList<>();
        if (cloud115Properties != null) {
            String apiBase = cloud115Properties.getApiBaseUrl();
            if (apiBase != null && !apiBase.isBlank()) {
                urls.add(apiBase);
            }
            String authBase = cloud115Properties.getAuthBaseUrl();
            if (authBase != null && !authBase.isBlank()) {
                urls.add(authBase);
            }
        }
        for (String u : CHECK_URLS) {
            urls.add(u);
        }
        return urls;
    }
    
    /**
     * 获取离线时长（毫秒）
     */
    public long getOfflineDuration() {
        if (online.get()) {
            return 0;
        }
        return System.currentTimeMillis() - lastOnlineTime.get();
    }
    
    /**
     * 手动设置网络状态（用于测试）
     */
    public void setOnlineStatus(boolean status) {
        boolean previousStatus = online.get();
        long now = System.currentTimeMillis();
        if (status != previousStatus) {
            log.info("手动设置网络状态: {} -> {}", previousStatus ? "在线" : "离线", status ? "在线" : "离线");
            if (status) {
                long offlineDuration = now - lastOnlineTime.get();
                if (emailAlertNotificationService != null) {
                    emailAlertNotificationService.notifyNetworkStatusChanged(true, offlineDuration);
                }
                lastOnlineTime.set(now);
            } else if (emailAlertNotificationService != null) {
                emailAlertNotificationService.notifyNetworkStatusChanged(false, 0);
            }
        }
        online.set(status);
        lastCheckTime.set(now);
    }
    
    /**
     * 获取网络状态信息
     */
    public NetworkStatus getStatus() {
        return NetworkStatus.builder()
                .online(online.get())
                .lastCheckTime(lastCheckTime.get())
                .lastOnlineTime(lastOnlineTime.get())
                .offlineDuration(getOfflineDuration())
                .build();
    }
    
    /**
     * 网络状态信息
     */
    @lombok.Data
    @lombok.Builder
    public static class NetworkStatus {
        private boolean online;
        private long lastCheckTime;
        private long lastOnlineTime;
        private long offlineDuration;
        
        public String getOfflineDurationFormatted() {
            if (online || offlineDuration == 0) {
                return "在线";
            }
            
            long seconds = offlineDuration / 1000;
            if (seconds < 60) {
                return seconds + "秒";
            } else if (seconds < 3600) {
                return (seconds / 60) + "分" + (seconds % 60) + "秒";
            } else {
                return (seconds / 3600) + "小时" + ((seconds % 3600) / 60) + "分";
            }
        }
    }
}
