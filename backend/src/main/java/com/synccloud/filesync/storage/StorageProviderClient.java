package com.synccloud.filesync.storage;

import java.io.InputStream;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

public interface StorageProviderClient {
    StorageProvider provider();

    StorageListResult list(StorageAccount account, String prefix, String delimiter, String marker, int limit) throws Exception;

    StorageObjectMetadata head(StorageAccount account, String key) throws Exception;

    InputStream downloadStream(StorageAccount account, String key) throws Exception;

    void downloadTo(StorageAccount account, String key, Path targetPath) throws Exception;

    void uploadFile(StorageAccount account, Path localFile, String key) throws Exception;

    void uploadStream(StorageAccount account, InputStream inputStream, long size, String key) throws Exception;

    void delete(StorageAccount account, List<String> keys) throws Exception;

    void copy(StorageAccount account, String sourceKey, String destKey) throws Exception;

    default void rename(StorageAccount account, String sourceKey, String destKey) throws Exception {
        copy(account, sourceKey, destKey);
        delete(account, List.of(sourceKey));
    }

    String signedDownloadUrl(StorageAccount account, String key, Duration ttl) throws Exception;
}

