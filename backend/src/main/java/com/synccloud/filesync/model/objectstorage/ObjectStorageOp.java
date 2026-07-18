package com.synccloud.filesync.model.objectstorage;

import com.synccloud.filesync.storage.StorageObject;

import java.nio.file.Path;

/**
 * 对象存储操作单元
 */
public record ObjectStorageOp(ObjectStorageOpType type, String relativePath, Path localFile, StorageObject remoteObject) {
}
