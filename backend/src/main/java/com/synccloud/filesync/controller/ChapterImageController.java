package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.media.MediaObjectStorage;
import com.synccloud.filesync.service.ComicService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.Map;

/**
 * 章节图片接口。
 *
 * <ul>
 *   <li>C4 {@code /novels/{articleId}/chapters/{chapterId}/images}：返回 object key 解析后的图片地址列表；</li>
 *   <li>{@code /media/object}：按 object key 读对象存储字节（阅读页 img src 直接引用）。</li>
 * </ul>
 * 对象缺失返回 404，前端显示占位；**不回退 CDN 外链**。
 */
@RestController
@RequiredArgsConstructor
public class ChapterImageController {

    /** 阅读页取图前缀：前端在返回的 url 上直接使用。 */
    public static final String OBJECT_URL_PREFIX = "/api/media/object?key=";

    private final ComicService comicService;
    private final MediaObjectStorage mediaObjectStorage;

    @GetMapping("/novels/{articleId}/chapters/{chapterId}/images")
    public ApiResponse<Map<String, Object>> chapterImages(@PathVariable Long articleId,
                                                          @PathVariable Long chapterId) {
        return ApiResponse.success(comicService.chapterImages(articleId, chapterId, OBJECT_URL_PREFIX));
    }

    @GetMapping("/media/object")
    public ResponseEntity<byte[]> object(@RequestParam("key") String key) {
        MediaObjectStorage.MediaObject object = mediaObjectStorage.get(key);
        if (object == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(object.contentType()))
                .cacheControl(CacheControl.maxAge(Duration.ofDays(7)).cachePublic())
                .body(object.data());
    }
}
