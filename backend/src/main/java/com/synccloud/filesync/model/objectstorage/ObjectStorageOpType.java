package com.synccloud.filesync.model.objectstorage;

/**
 * 对象存储操作类型
 */
public enum ObjectStorageOpType {
    UPLOAD,
    DOWNLOAD,
    SKIP,
    CONFLICT_AUTO_RENAME,
    CONFLICT_OVERWRITE_CLOUD,
    CONFLICT_KEEP_CLOUD
}
