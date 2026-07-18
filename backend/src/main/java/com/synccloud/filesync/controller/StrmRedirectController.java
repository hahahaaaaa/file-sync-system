package com.synccloud.filesync.controller;

import com.synccloud.filesync.config.VideoStrmProperties;
import com.synccloud.filesync.dto.VideoUrl;
import com.synccloud.filesync.repository.VideoStrmMappingRepository;
import com.synccloud.filesync.service.CloudUrlService;
import com.synccloud.filesync.service.UrlCacheService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.net.URI;

@Slf4j
@RestController
@RequestMapping({"/strm", "/api/strm"})
@ConditionalOnProperty(prefix = "video-strm.redirect", name = "enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
public class StrmRedirectController {

    private final UrlCacheService urlCacheService;
    private final CloudUrlService cloudUrlService;
    private final VideoStrmProperties properties;
    private final VideoStrmMappingRepository mappingRepository;

    @GetMapping("/redirect/{mappingId}")
    public ResponseEntity<Void> redirect(
            @PathVariable Long mappingId,
            @RequestHeader(value = "Range", required = false) String rangeHeader,
            @RequestHeader(value = "User-Agent", required = false) String userAgent) {
        long startTime = System.currentTimeMillis();
        log.info("STRM redirect request for mappingId: {}, Range: {}, User-Agent: {}",
                mappingId, rangeHeader != null ? "present" : "none", userAgent);

        if (!mappingRepository.existsById(mappingId)) {
            log.warn("Mapping not found: {}", mappingId);
            return ResponseEntity.notFound().build();
        }

        VideoUrl videoUrl = urlCacheService.getUrl(String.valueOf(mappingId));
        boolean cacheHit = videoUrl != null;
        
        if (!cacheHit) {
            log.info("Cache miss for mappingId: {}, fetching from cloud", mappingId);
            try {
                videoUrl = cloudUrlService.getVideoUrl(String.valueOf(mappingId));
                urlCacheService.putUrl(String.valueOf(mappingId), videoUrl);
            } catch (Exception e) {
                log.error("Failed to fetch video URL for mappingId: {}", mappingId, e);
                return ResponseEntity.status(HttpStatus.BAD_GATEWAY).build();
            }
        }

        if (videoUrl == null || videoUrl.getUrl() == null) {
            log.error("Video URL is null for mappingId: {}", mappingId);
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).build();
        }

        String url = videoUrl.getUrl();
        long durationMs = System.currentTimeMillis() - startTime;
        
        // 提取 URL 信息用于日志
        String domain = extractDomain(url);
        String urlType = detectUrlType(url);
        
        log.info("Redirecting to cloud URL for mappingId: {}, cacheHit={}, urlLength={}, domain={}, type={}, durationMs={}",
                mappingId, cacheHit, url.length(), domain, urlType, durationMs);

        // 构建响应，添加必要的头信息
        HttpHeaders headers = new HttpHeaders();
        headers.setLocation(URI.create(url));
        
        // 添加 CORS 头以支持跨域播放
        headers.add("Access-Control-Allow-Origin", "*");
        headers.add("Access-Control-Allow-Methods", "GET, HEAD, OPTIONS");
        headers.add("Access-Control-Allow-Headers", "Range, Accept-Encoding, User-Agent");
        headers.add("Access-Control-Expose-Headers", "Content-Length, Content-Range, Accept-Ranges");
        
        // 添加缓存控制头
        headers.add("Cache-Control", "no-cache, no-store, must-revalidate");
        headers.add("Pragma", "no-cache");
        headers.add("Expires", "0");
        
        // 告诉客户端支持范围请求（如果客户端请求了 Range）
        if (rangeHeader != null) {
            headers.add("Accept-Ranges", "bytes");
        }
        
        // 添加内容类型提示（基于 URL 扩展名）
        String contentType = detectContentType(url);
        if (contentType != null) {
            headers.add("Content-Type", contentType);
        }

        return new ResponseEntity<>(headers, HttpStatus.FOUND);
    }
    
    private String extractDomain(String url) {
        try {
            URI uri = URI.create(url);
            return uri.getHost();
        } catch (Exception e) {
            return "unknown";
        }
    }
    
    private String detectUrlType(String url) {
        if (url.contains("m3u8") || url.contains(".m3u8")) {
            return "HLS";
        } else if (url.contains("mp4")) {
            return "MP4";
        } else if (url.contains("flv")) {
            return "FLV";
        } else {
            return "OTHER";
        }
    }
    
    private String detectContentType(String url) {
        String lowerUrl = url.toLowerCase();
        if (lowerUrl.contains(".m3u8")) {
            return "application/vnd.apple.mpegurl";
        } else if (lowerUrl.contains(".mp4")) {
            return "video/mp4";
        } else if (lowerUrl.contains(".mkv")) {
            return "video/x-matroska";
        } else if (lowerUrl.contains(".avi")) {
            return "video/x-msvideo";
        } else if (lowerUrl.contains(".mov")) {
            return "video/quicktime";
        } else if (lowerUrl.contains(".flv")) {
            return "video/x-flv";
        }
        return "video/*";
    }
}
