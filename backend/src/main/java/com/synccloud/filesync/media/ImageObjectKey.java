package com.synccloud.filesync.media;

/**
 * 单张图片的对象引用。PG 只存该结构（JSON 数组），不存图片本体。
 *
 * @param resolver OBJECT_STORE / INLINE_BASE64 / MISSING
 * @param cdnBase  仅采集时用于拼接原图地址，阅读不回退 CDN
 * @param sourceUrl 仅溯源审计
 */
public record ImageObjectKey(
        String objectKey,
        String sourceUrl,
        String cdnBase,
        String mime,
        Long sizeBytes,
        String sha256,
        Integer order,
        String resolver) {

    public static final String RESOLVER_OBJECT_STORE = "OBJECT_STORE";
    public static final String RESOLVER_INLINE_BASE64 = "INLINE_BASE64";
    public static final String RESOLVER_MISSING = "MISSING";
    /** 只有外链地址、没有对象副本（图片型书源在线阅读缓存，前端直连原图）。 */
    public static final String RESOLVER_SOURCE_URL = "SOURCE_URL";

    public ImageObjectKey withResolver(String value) {
        return new ImageObjectKey(objectKey, sourceUrl, cdnBase, mime, sizeBytes, sha256, order, value);
    }
}
