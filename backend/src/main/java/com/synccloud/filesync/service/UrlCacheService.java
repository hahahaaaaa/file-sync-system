package com.synccloud.filesync.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.synccloud.filesync.config.VideoStrmProperties;
import com.synccloud.filesync.dto.VideoUrl;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.concurrent.TimeUnit;

@Slf4j
@Service
@ConditionalOnProperty(prefix = "video-strm.redirect", name = "enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
public class UrlCacheService {

    private final VideoStrmProperties properties;
    private volatile Cache<String, VideoUrl> urlCache;

    private Cache<String, VideoUrl> getCache() {
        if (urlCache == null) {
            synchronized (this) {
                if (urlCache == null) {
                    long ttlMinutes = properties.getCache().getTtlMinutes();
                    urlCache = Caffeine.newBuilder()
                            .expireAfterWrite(ttlMinutes, TimeUnit.MINUTES)
                            .maximumSize(10000)
                            .build();
                }
            }
        }
        return urlCache;
    }

    public VideoUrl getUrl(String mappingId) {
        VideoUrl result = getCache().getIfPresent(mappingId);
        if (result != null) {
            log.debug("URL cache hit for mappingId: {}", mappingId);
        }
        return result;
    }

    public void putUrl(String mappingId, VideoUrl url) {
        getCache().put(mappingId, url);
        log.debug("Cached URL for mappingId: {}, TTL: {} minutes", mappingId, properties.getCache().getTtlMinutes());
    }

    public void invalidate(String mappingId) {
        getCache().invalidate(mappingId);
        log.debug("Invalidated cache for mappingId: {}", mappingId);
    }

    public void clear() {
        getCache().invalidateAll();
        log.info("Cleared all cached URLs");
    }

    public long size() {
        return getCache().estimatedSize();
    }
}
