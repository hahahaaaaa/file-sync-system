package com.synccloud.filesync.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CrawlerTaskRuntimeConfigDTO {
    private Long taskId;
    private String siteCode;
    private String sessionProfileId;
    private String proxyMode;
    private Map<String, Object> options;
    private BrowserInstance browserInstance;
    private ProxyConfig proxy;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class BrowserInstance {
        private String name;
        private String managerProfileId;
        private String status;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ProxyConfig {
        private Long id;
        private String name;
        private String type;
        private String server;
        private String summary;
    }
}
