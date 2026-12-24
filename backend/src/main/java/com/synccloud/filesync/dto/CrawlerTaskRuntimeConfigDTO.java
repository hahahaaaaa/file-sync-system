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
    /** 有效代理来源：TASK / SITE / LEGACY_SITE / DIRECT。 */
    private String proxySource;
    /** 代理不可用时的错误码（例如 TASK_PROXY_DELETED）；正常为 null。 */
    private String proxyError;
    private Map<String, Object> options;
    private BrowserInstance browserInstance;
    private ProxyConfig proxy;

    /** 额度配置（每章前重读，改上限 / 冷却分钟无需重启即对运行中任务生效）。 */
    private Integer dailyChapterLimit;
    private Integer quotaCooldownMinutes;
    private Long quotaConfigVersion;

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
