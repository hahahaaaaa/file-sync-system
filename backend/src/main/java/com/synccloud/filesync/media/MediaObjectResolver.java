package com.synccloud.filesync.media;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 媒体对象两级解析：① MinIO / silo 对象；② 存量内嵌 base64（仅历史兼容）。
 *
 * <p>硬约束：<b>不回退 CDN 外链</b>；对象缺失返回「图片缺失」占位（resolver=MISSING）并记录告警。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MediaObjectResolver {

    private static final Pattern DATA_URL = Pattern.compile(
            "data:(image/[a-zA-Z0-9.+-]+);base64,([A-Za-z0-9+/=\\s]+)");
    private static final TypeReference<List<ImageObjectKey>> KEY_LIST = new TypeReference<>() {
    };

    private final MediaObjectStorage storage;
    private final ObjectMapper objectMapper;

    public boolean storageEnabled() {
        return storage != null && storage.enabled();
    }


    /** 采集 / 入库阶段：上传图片并返回对象引用；失败返回 resolver=MISSING 的引用，不抛异常打断入库。 */
    public ImageObjectKey store(byte[] data, String contentType, String ownerType, String ownerId,
                                String extension, String sourceUrl, int order) {
        if (data == null || data.length == 0) {
            return new ImageObjectKey(null, sourceUrl, null, contentType, 0L, null, order,
                    ImageObjectKey.RESOLVER_MISSING);
        }
        String sha256 = sha256(data);
        if (!storageEnabled()) {
            // 未启用对象存储：沿用存量内嵌口径，由调用方把图片写回 base64
            return new ImageObjectKey(null, sourceUrl, null, contentType, (long) data.length, sha256,
                    order, ImageObjectKey.RESOLVER_INLINE_BASE64);
        }
        try {
            String key = storage.put(data, contentType, ownerType, ownerId, extension);
            return new ImageObjectKey(key, sourceUrl, null, contentType, (long) data.length, sha256,
                    order, ImageObjectKey.RESOLVER_OBJECT_STORE);
        } catch (Exception e) {
            log.warn("图片上传对象存储失败 owner={}/{} order={}: {}", ownerType, ownerId, order, e.getMessage());
            return new ImageObjectKey(null, sourceUrl, null, contentType, (long) data.length, sha256,
                    order, ImageObjectKey.RESOLVER_MISSING);
        }
    }

    public List<ImageObjectKey> parseKeys(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<ImageObjectKey> keys = objectMapper.readValue(json, KEY_LIST);
            return keys == null ? List.of() : keys;
        } catch (Exception e) {
            log.warn("image_object_keys 解析失败: {}", e.getMessage());
            return List.of();
        }
    }

    public String writeKeys(List<ImageObjectKey> keys) {
        try {
            return objectMapper.writeValueAsString(keys == null ? List.of() : keys);
        } catch (Exception e) {
            return "[]";
        }
    }

    public MediaObjectStorage.MediaObject read(String objectKey) {
        if (objectKey == null || objectKey.isBlank() || !storageEnabled()) {
            return null;
        }
        try {
            return storage.get(objectKey);
        } catch (Exception e) {
            log.warn("对象读取失败 key={}: {}", objectKey, e.getMessage());
            return null;
        }
    }

    /**
     * 解析章节图片：优先 image_object_keys；无 key 时从 content_html 提取存量 base64（历史兼容）。
     *
     * @return 可直接给前端展示的条目：对象地址或 data URL；缺失时 url=null + missing=true
     */
    public List<ResolvedImage> resolveChapterImages(List<ImageObjectKey> keys, String contentHtml,
                                                    String imageUrlPrefix) {
        List<ResolvedImage> result = new ArrayList<>();
        if (keys != null && !keys.isEmpty()) {
            for (ImageObjectKey key : keys) {
                if (key.objectKey() == null || key.objectKey().isBlank()) {
                    // 无对象副本但有外链地址（图片型书源在线阅读缓存）：直接用原图地址，前端自己取图。
                    if (key.sourceUrl() != null && !key.sourceUrl().isBlank()) {
                        result.add(new ResolvedImage(key.order(), key.sourceUrl(), key.mime(), key.sourceUrl(),
                                false, ImageObjectKey.RESOLVER_SOURCE_URL));
                        continue;
                    }
                    result.add(new ResolvedImage(key.order(), null, key.mime(), null, true,
                            key.resolver() == null ? ImageObjectKey.RESOLVER_MISSING : key.resolver()));
                    continue;
                }
                boolean exists = storageEnabled() && storage.exists(key.objectKey());
                String url = exists ? imageUrlPrefix + encode(key.objectKey()) : null;
                if (!exists) {
                    log.warn("图片对象缺失 objectKey={} sourceUrl={}", key.objectKey(), key.sourceUrl());
                }
                result.add(new ResolvedImage(key.order(), url, key.mime(), key.sourceUrl(), !exists,
                        exists ? ImageObjectKey.RESOLVER_OBJECT_STORE : ImageObjectKey.RESOLVER_MISSING));
            }
            return result;
        }
        int order = 1;
        for (String dataUrl : extractInlineImages(contentHtml)) {
            result.add(new ResolvedImage(order++, dataUrl, extractMime(dataUrl), null, false,
                    ImageObjectKey.RESOLVER_INLINE_BASE64));
        }
        return result;
    }

    /** 抽取 HTML 里的 data:image base64（仅历史兼容，不解析外链）。 */
    public List<String> extractInlineImages(String html) {
        List<String> images = new ArrayList<>();
        if (html == null || html.isBlank()) {
            return images;
        }
        Matcher matcher = DATA_URL.matcher(html);
        while (matcher.find()) {
            images.add(matcher.group(0).replaceAll("\\s+", ""));
        }
        return images;
    }

    /** 存量封面：cover_object_key 优先，其次 cover_base64。 */
    public ResolvedImage resolveCover(String coverObjectKey, String coverBase64, String imageUrlPrefix) {
        if (coverObjectKey != null && !coverObjectKey.isBlank()) {
            boolean exists = storageEnabled() && storage.exists(coverObjectKey);
            return new ResolvedImage(1, exists ? imageUrlPrefix + encode(coverObjectKey) : null,
                    null, null, !exists,
                    exists ? ImageObjectKey.RESOLVER_OBJECT_STORE : ImageObjectKey.RESOLVER_MISSING);
        }
        if (coverBase64 != null && !coverBase64.isBlank()) {
            String dataUrl = coverBase64.startsWith("data:") ? coverBase64 : "data:image/jpeg;base64," + coverBase64;
            return new ResolvedImage(1, dataUrl, extractMime(dataUrl), null, false,
                    ImageObjectKey.RESOLVER_INLINE_BASE64);
        }
        return new ResolvedImage(1, null, null, null, true, ImageObjectKey.RESOLVER_MISSING);
    }

    /** 从 data URL 解码图片字节（供迁移 / 重存使用）。 */
    public byte[] decodeDataUrl(String dataUrl) {
        if (dataUrl == null || !dataUrl.startsWith("data:")) {
            return null;
        }
        int comma = dataUrl.indexOf(',');
        if (comma < 0) {
            return null;
        }
        try {
            return Base64.getDecoder().decode(dataUrl.substring(comma + 1));
        } catch (Exception e) {
            return null;
        }
    }

    private static String extractMime(String dataUrl) {
        int semicolon = dataUrl == null ? -1 : dataUrl.indexOf(';');
        if (dataUrl == null || !dataUrl.startsWith("data:") || semicolon < 5) {
            return null;
        }
        return dataUrl.substring(5, semicolon);
    }

    private static String encode(String value) {
        return java.net.URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8);
    }

    private static String sha256(byte[] data) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(data);
            StringBuilder hex = new StringBuilder();
            for (byte b : digest) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 解析结果：url 为空表示图片缺失，前端显示占位。
     */
    public record ResolvedImage(Integer order, String url, String mime, String sourceUrl,
                                boolean missing, String resolver) {
    }
}
