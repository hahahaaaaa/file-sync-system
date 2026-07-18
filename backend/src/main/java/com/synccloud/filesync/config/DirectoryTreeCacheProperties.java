package com.synccloud.filesync.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Data
@Configuration
@ConfigurationProperties(prefix = "cache.directory-tree")
public class DirectoryTreeCacheProperties {
    private boolean enabled = true;
    private int refreshIntervalSeconds = 600;
    private int staleAfterSeconds = 1800;
    private int maxRefreshFailuresBeforeRebuild = 3;
}

