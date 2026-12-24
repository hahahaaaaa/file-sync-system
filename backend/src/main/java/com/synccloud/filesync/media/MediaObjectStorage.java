package com.synccloud.filesync.media;

import java.util.List;

/**
 * 媒体对象存储通道（独立于用户云账户的 StorageProviderClient）。
 *
 * <p>为什么不并入 StorageProviderClient：该抽象语义是「用户云账户」（绑定 cloud_account、
 * 出现在备份目标下拉）；silo 是系统内建媒体存储，混进去会让它错误地出现在「所有云账户」列表。
 */
public interface MediaObjectStorage {

    boolean enabled();

    /** 上传对象并返回 object key；失败抛异常，由调用方记 warning、不阻断正文入库。 */
    String put(byte[] data, String contentType, String ownerType, String ownerId, String extension);

    /** 读取对象；不存在返回 null（调用方给「图片缺失」占位，不回退 CDN）。 */
    MediaObject get(String objectKey);

    boolean exists(String objectKey);

    void delete(String objectKey);

    /** 健康检查：连通 + bucket 可访问。 */
    boolean healthy();

    List<String> list(String prefix, int limit);

    /** 列出前缀下全部对象（自动翻页），用于孤儿对象回收。 */
    List<String> listAll(String prefix);

    record MediaObject(byte[] data, String contentType) {
    }
}
