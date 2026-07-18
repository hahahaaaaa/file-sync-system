package com.synccloud.filesync.storage.impl;

import com.aliyun.oss.OSS;
import com.aliyun.oss.OSSClientBuilder;
import com.aliyun.oss.model.CopyObjectRequest;
import com.aliyun.oss.model.DeleteObjectsRequest;
import com.aliyun.oss.model.ListObjectsRequest;
import com.aliyun.oss.model.ObjectListing;
import com.aliyun.oss.model.OSSObject;
import com.aliyun.oss.model.OSSObjectSummary;
import com.synccloud.filesync.entity.CloudAccount;
import com.synccloud.filesync.service.CloudAccountService;
import com.synccloud.filesync.storage.*;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

@Service
@RequiredArgsConstructor
public class AliyunOssStorageClient implements StorageProviderClient {
    private final CloudAccountService cloudAccountService;
    private final ConcurrentHashMap<Long, CachedClient> clientCache = new ConcurrentHashMap<>();

    @Override
    public StorageProvider provider() {
        return StorageProvider.ALIYUN_OSS;
    }

    @Override
    public StorageListResult list(StorageAccount account, String prefix, String delimiter, String marker, int limit) throws Exception {
        CloudAccount acc = require(account);
        OSS client = getOrCreateClient(acc);
        String fullPrefix = ObjectKeyUtil.buildFullKey(acc.getPrefix(), prefix);
        ListObjectsRequest req = new ListObjectsRequest(acc.getBucket())
                .withPrefix(fullPrefix)
                .withDelimiter(delimiter)
                .withMaxKeys(limit > 0 ? limit : 1000);
        if (marker != null && !marker.isBlank()) {
            req.setMarker(marker);
        }

        ObjectListing listing = client.listObjects(req);
        List<StorageObject> results = new ArrayList<>();

        if (listing.getCommonPrefixes() != null) {
            for (String cp : listing.getCommonPrefixes()) {
                String key = ObjectKeyUtil.stripAccountPrefix(acc.getPrefix(), cp);
                String name = ObjectKeyUtil.extractNameFromKey(key, true);
                results.add(StorageObject.builder()
                        .key(key)
                        .name(name)
                        .type(StorageObjectType.DIRECTORY)
                        .size(0L)
                        .build());
            }
        }

        for (OSSObjectSummary s : listing.getObjectSummaries()) {
            if (s.getKey() != null && delimiter != null && !delimiter.isBlank() && s.getKey().equals(fullPrefix)) {
                continue;
            }
            String key = ObjectKeyUtil.stripAccountPrefix(acc.getPrefix(), s.getKey());
            results.add(StorageObject.builder()
                    .key(key)
                    .name(ObjectKeyUtil.extractNameFromKey(key, false))
                    .type(StorageObjectType.FILE)
                    .size(s.getSize())
                    .etag(s.getETag())
                    .lastModified(s.getLastModified() != null
                            ? LocalDateTime.ofInstant(s.getLastModified().toInstant(), ZoneId.systemDefault())
                            : null)
                    .build());
        }

        return StorageListResult.builder()
                .objects(results)
                .truncated(listing.isTruncated())
                .nextMarker(listing.getNextMarker())
                .build();
    }

    @Override
    public StorageObjectMetadata head(StorageAccount account, String key) throws Exception {
        CloudAccount acc = require(account);
        String fullKey = ObjectKeyUtil.buildFullKey(acc.getPrefix(), key);
        OSS client = getOrCreateClient(acc);
        var meta = client.getObjectMetadata(acc.getBucket(), fullKey);
        return StorageObjectMetadata.builder()
                .key(key)
                .size(meta.getContentLength())
                .etag(meta.getETag())
                .lastModified(meta.getLastModified() != null
                        ? LocalDateTime.ofInstant(meta.getLastModified().toInstant(), ZoneId.systemDefault())
                        : null)
                .build();
    }

    @Override
    public InputStream downloadStream(StorageAccount account, String key) throws Exception {
        CloudAccount acc = require(account);
        String fullKey = ObjectKeyUtil.buildFullKey(acc.getPrefix(), key);
        OSS client = getOrCreateClient(acc);
        OSSObject obj = client.getObject(acc.getBucket(), fullKey);
        return obj.getObjectContent();
    }

    @Override
    public void downloadTo(StorageAccount account, String key, Path targetPath) throws Exception {
        try (InputStream in = downloadStream(account, key)) {
            Files.createDirectories(targetPath.getParent());
            Files.copy(in, targetPath, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
    }

    @Override
    public void uploadFile(StorageAccount account, Path localFile, String key) throws Exception {
        CloudAccount acc = require(account);
        String fullKey = ObjectKeyUtil.buildFullKey(acc.getPrefix(), key);
        getOrCreateClient(acc).putObject(acc.getBucket(), fullKey, localFile.toFile());
    }

    @Override
    public void uploadStream(StorageAccount account, InputStream inputStream, long size, String key) throws Exception {
        CloudAccount acc = require(account);
        String fullKey = ObjectKeyUtil.buildFullKey(acc.getPrefix(), key);
        getOrCreateClient(acc).putObject(acc.getBucket(), fullKey, inputStream);
    }

    @Override
    public void delete(StorageAccount account, List<String> keys) throws Exception {
        CloudAccount acc = require(account);
        if (keys == null || keys.isEmpty()) return;
        List<String> fullKeys = new ArrayList<>(keys.size());
        for (String k : keys) {
            fullKeys.add(ObjectKeyUtil.buildFullKey(acc.getPrefix(), k));
        }
        DeleteObjectsRequest req = new DeleteObjectsRequest(acc.getBucket()).withKeys(fullKeys);
        getOrCreateClient(acc).deleteObjects(req);
    }

    @Override
    public void copy(StorageAccount account, String sourceKey, String destKey) throws Exception {
        CloudAccount acc = require(account);
        String sourceFull = ObjectKeyUtil.buildFullKey(acc.getPrefix(), sourceKey);
        String destFull = ObjectKeyUtil.buildFullKey(acc.getPrefix(), destKey);
        getOrCreateClient(acc).copyObject(new CopyObjectRequest(acc.getBucket(), sourceFull, acc.getBucket(), destFull));
    }

    @Override
    public String signedDownloadUrl(StorageAccount account, String key, Duration ttl) throws Exception {
        CloudAccount acc = require(account);
        String fullKey = ObjectKeyUtil.buildFullKey(acc.getPrefix(), key);
        Date expires = new Date(System.currentTimeMillis() + Math.max(1_000L, ttl.toMillis()));
        URL url = getOrCreateClient(acc).generatePresignedUrl(acc.getBucket(), fullKey, expires);
        return url != null ? url.toString() : null;
    }

    private OSS buildClient(CloudAccount account) {
        String secret = cloudAccountService.resolveSecret(account);
        if (secret == null || secret.isBlank()) {
            throw new RuntimeException("缺少AccessKeySecret，无法连接OSS");
        }
        if (account.getEndpoint() == null || account.getEndpoint().isBlank()) {
            throw new RuntimeException("缺少OSS endpoint");
        }
        if (account.getBucket() == null || account.getBucket().isBlank()) {
            throw new RuntimeException("缺少OSS bucket");
        }
        return new OSSClientBuilder().build(account.getEndpoint(), account.getAccessKeyId(), secret);
    }

    private OSS getOrCreateClient(CloudAccount account) {
        if (account.getId() == null) {
            return buildClient(account);
        }
        CachedClient cached = clientCache.compute(account.getId(), (id, existing) -> {
            LocalDateTime updatedAt = account.getUpdatedAt();
            if (existing != null && Objects.equals(existing.updatedAt, updatedAt)) {
                return existing;
            }
            if (existing != null) {
                try {
                    existing.client.shutdown();
                } catch (Exception ignored) {
                }
            }
            return new CachedClient(buildClient(account), updatedAt);
        });
        return cached.client;
    }

    @PreDestroy
    public void shutdownClients() {
        clientCache.values().forEach(c -> {
            try {
                c.client.shutdown();
            } catch (Exception ignored) {
            }
        });
        clientCache.clear();
    }

    private CloudAccount require(StorageAccount account) {
        if (!(account instanceof CloudAccount acc)) {
            throw new IllegalArgumentException("不支持的账号类型");
        }
        if (acc.getProvider() != StorageProvider.ALIYUN_OSS) {
            throw new IllegalArgumentException("账号provider不匹配: " + acc.getProvider());
        }
        if (Boolean.FALSE.equals(acc.getEnabled())) {
            throw new IllegalArgumentException("账号已禁用");
        }
        return acc;
    }

    private record CachedClient(OSS client, LocalDateTime updatedAt) {
    }
}
