package com.synccloud.filesync.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * 115网盘API配置
 */
@Data
@Configuration
@ConfigurationProperties(prefix = "cloud115")
public class Cloud115Properties {
    
    private String clientId;
    private String clientSecret;
    private String redirectUri;
    private String authBaseUrl;
    private String apiBaseUrl;
    private int tokenRefreshMinutes = 30;
}
