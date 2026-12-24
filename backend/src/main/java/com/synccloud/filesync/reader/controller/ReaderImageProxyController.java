package com.synccloud.filesync.reader.controller;

import com.synccloud.filesync.reader.service.ReaderImageProxyService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;

/**
 * G31 图片代理入口。
 *
 * 双路径：清单原文的 {@code /images?url=} 与 reader 统一前缀 {@code /reader/images?url=}。
 * 前端统一使用后者（见 api/readerExtra.js 的 imageProxyUrl），旧路径保留兼容。
 * A8：不做鉴权、仅内网使用；调用方传 chapterId 时启用章节内白名单。
 */
@RestController
@RequiredArgsConstructor
public class ReaderImageProxyController {

    private final ReaderImageProxyService imageProxyService;

    @GetMapping({"/reader/images", "/images"})
    public ResponseEntity<byte[]> image(
            @RequestParam String url,
            @RequestParam(required = false) Long chapterId,
            @RequestParam(required = false) String referer,
            @RequestParam(required = false) String cookie,
            @RequestParam(required = false) String siteCode,
            @RequestHeader(value = "If-None-Match", required = false) String ifNoneMatch) {
        ReaderImageProxyService.ImageResult result = imageProxyService.fetch(url, chapterId, referer, cookie, siteCode);
        if (ifNoneMatch != null && ifNoneMatch.contains(result.etag())) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED)
                    .eTag(result.etag())
                    .cacheControl(CacheControl.maxAge(Duration.ofHours(1)))
                    .build();
        }
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(result.contentType()))
                .eTag(result.etag())
                .cacheControl(CacheControl.maxAge(Duration.ofHours(1)))
                .body(result.bytes());
    }
}
