package com.synccloud.filesync.storage.impl;

import com.synccloud.filesync.client.Cloud115ApiClient;
import com.synccloud.filesync.storage.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

@Service
@RequiredArgsConstructor
public class Cloud115StorageClient implements StorageProviderClient {
    private final Cloud115ApiClient cloud115ApiClient;

    @Override
    public StorageProvider provider() {
        return StorageProvider.CLOUD115;
    }

    @Override
    public StorageListResult list(StorageAccount account, String prefix, String delimiter, String marker, int limit) {
        throw new UnsupportedOperationException("115 provider 暂不支持通用list接口");
    }

    @Override
    public StorageObjectMetadata head(StorageAccount account, String key) {
        throw new UnsupportedOperationException("115 provider 暂不支持通用head接口");
    }

    @Override
    public InputStream downloadStream(StorageAccount account, String key) throws Exception {
        return cloud115ApiClient.getDownloadStream(key);
    }

    @Override
    public void downloadTo(StorageAccount account, String key, Path targetPath) throws Exception {
        cloud115ApiClient.downloadFile(key, targetPath, null);
    }

    @Override
    public void uploadFile(StorageAccount account, Path localFile, String key) {
        throw new UnsupportedOperationException("115 provider 暂不支持通用upload接口");
    }

    @Override
    public void uploadStream(StorageAccount account, InputStream inputStream, long size, String key) {
        throw new UnsupportedOperationException("115 provider 暂不支持通用upload接口");
    }

    @Override
    public void delete(StorageAccount account, List<String> keys) {
        throw new UnsupportedOperationException("115 provider 暂不支持通用delete接口");
    }

    @Override
    public void copy(StorageAccount account, String sourceKey, String destKey) {
        throw new UnsupportedOperationException("115 provider 暂不支持通用copy接口");
    }

    @Override
    public String signedDownloadUrl(StorageAccount account, String key, Duration ttl) throws Exception {
        return cloud115ApiClient.getDownloadUrl(key);
    }
}

