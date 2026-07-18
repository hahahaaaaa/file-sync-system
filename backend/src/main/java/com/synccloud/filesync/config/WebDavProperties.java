package com.synccloud.filesync.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * WebDAV 服务端配置
 */
@Data
@Component
@ConfigurationProperties(prefix = "webdav.server")
public class WebDavProperties {

    /**
     * 是否启用 WebDAV 服务端
     */
    private boolean enabled = false;

    /**
     * Basic Auth 用户名
     */
    private String username = "admin";

    /**
     * Basic Auth 密码
     */
    private String password = "";

    /**
     * 是否支持 Range 请求（用于视频流）
     */
    private boolean rangeRequestsEnabled = true;
}
