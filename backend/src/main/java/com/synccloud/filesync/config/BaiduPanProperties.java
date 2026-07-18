package com.synccloud.filesync.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Data
@Configuration
@ConfigurationProperties(prefix = "baidu-pan")
public class BaiduPanProperties {
    private String clientId;
    private String clientSecret;
    private String redirectUri;
    private String authBaseUrl = "https://openapi.baidu.com/oauth/2.0";
    private String apiBaseUrl = "https://pan.baidu.com";
    private int tokenRefreshMinutes = 60 * 24;
    private String scope = "basic,netdisk";
    private String deviceId;
    private String appName;
}
