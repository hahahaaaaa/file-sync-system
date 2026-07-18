package com.synccloud.filesync.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "progress")
public class ProgressProperties {
    private String store = "redis";
    private RedisProperties redis = new RedisProperties();

    @Data
    public static class RedisProperties {
        private String keyPrefix = "filesync";
        private long syncTtlHours = 24;
        private long transferTtlDays = 7;
        private long checkpointTtlDays = 14;
    }
}
