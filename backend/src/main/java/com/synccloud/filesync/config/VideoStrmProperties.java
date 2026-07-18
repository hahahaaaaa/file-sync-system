package com.synccloud.filesync.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Data
@Configuration
@ConfigurationProperties(prefix = "video-strm")
public class VideoStrmProperties {
    private String outputRoot;
    private int defaultConcurrency = 5;
    private Integer defaultUrlExpiryHours;
    private Integer defaultUrlExpiryDays = 10;
    private boolean defaultRealTimeWatchEnabled = true;
    private int watchDeleteDebounceSeconds = 5;
    private Emby emby = new Emby();
    private Redirect redirect = new Redirect();
    private Cache cache = new Cache();
    private Cloud cloud = new Cloud();
    private Prefetch prefetch = new Prefetch();
    private Probe probe = new Probe();

    @Data
    public static class Emby {
        private int debounceSeconds = 10;
        private String refreshMode = "LIBRARY";
    }

    @Data
    public static class Redirect {
        private boolean enabled = true;
        private String baseUrl = "http://localhost:8080";
    }

    @Data
    public static class Cache {
        private int ttlMinutes = 10;
        private int maxSize = 10000;
    }

    @Data
    public static class Cloud {
        private int rateLimitQps = 3;
        private int timeoutSeconds = 3;
        private int retryMax = 2;
        private CircuitBreaker circuitBreaker = new CircuitBreaker();
    }

    @Data
    public static class CircuitBreaker {
        private int failureThreshold = 10;
        private int openSeconds = 60;
    }

    @Data
    public static class Prefetch {
        private boolean enabled = false;
    }

    @Data
    public static class Probe {
        private int threads = 2;
        private int timeoutSeconds = 6;
        private int sampleBytes = 2048;
    }

    public int getEffectiveDefaultUrlExpiryHours() {
        if (defaultUrlExpiryHours != null && defaultUrlExpiryHours > 0) {
            return defaultUrlExpiryHours;
        }
        int days = defaultUrlExpiryDays > 0 ? defaultUrlExpiryDays : 10;
        return days * 24;
    }
}
