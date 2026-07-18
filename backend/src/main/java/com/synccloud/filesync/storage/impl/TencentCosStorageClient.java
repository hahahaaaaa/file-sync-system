package com.synccloud.filesync.storage.impl;

import com.qcloud.cos.COSClient;
import com.qcloud.cos.ClientConfig;
import com.qcloud.cos.auth.BasicCOSCredentials;
import com.qcloud.cos.auth.BasicSessionCredentials;
import com.qcloud.cos.auth.COSCredentials;
import com.qcloud.cos.http.HttpProtocol;
import com.qcloud.cos.model.CopyObjectRequest;
import com.qcloud.cos.model.COSObject;
import com.qcloud.cos.model.COSObjectSummary;
import com.qcloud.cos.model.DeleteObjectsRequest;
import com.qcloud.cos.model.GeneratePresignedUrlRequest;
import com.qcloud.cos.model.ListObjectsRequest;
import com.qcloud.cos.model.ObjectListing;
import com.qcloud.cos.model.ObjectMetadata;
import com.qcloud.cos.model.PutObjectRequest;
import com.qcloud.cos.model.PutObjectResult;
import com.qcloud.cos.model.DeleteObjectsRequest.KeyVersion;
import com.qcloud.cos.region.Region;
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
public class TencentCosStorageClient implements StorageProviderClient {
    private final CloudAccountService cloudAccountService;
    private final ConcurrentHashMap<Long, CachedClient> clientCache = new ConcurrentHashMap<>();

    @Override
    public StorageProvider provider() {
        return StorageProvider.TENCENT_COS;
    }

    @Override
    public StorageListResult list(StorageAccount account, String prefix, String delimiter, String marker, int limit) throws Exception {
        CloudAccount acc = require(account);
        COSClient client = getOrCreateClient(acc);
        String fullPrefix = ObjectKeyUtil.buildFullKey(acc.getPrefix(), prefix);
        ListObjectsRequest req = new ListObjectsRequest();
        req.setBucketName(acc.getBucket());
        req.setPrefix(fullPrefix);
        req.setDelimiter(delimiter);
        req.setMaxKeys(limit > 0 ? limit : 1000);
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

        for (COSObjectSummary s : listing.getObjectSummaries()) {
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
        COSClient client = getOrCreateClient(acc);
        ObjectMetadata meta = client.getObjectMetadata(acc.getBucket(), fullKey);
        return StorageObjectMetadata.builder()
                .key(key)
                .size(meta != null ? meta.getContentLength() : null)
                .etag(meta != null ? meta.getETag() : null)
                .lastModified(meta != null && meta.getLastModified() != null
                        ? LocalDateTime.ofInstant(meta.getLastModified().toInstant(), ZoneId.systemDefault())
                        : null)
                .build();
    }

    @Override
    public InputStream downloadStream(StorageAccount account, String key) throws Exception {
        CloudAccount acc = require(account);
        String fullKey = ObjectKeyUtil.buildFullKey(acc.getPrefix(), key);
        COSClient client = getOrCreateClient(acc);
        COSObject obj = client.getObject(acc.getBucket(), fullKey);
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
        COSClient client = getOrCreateClient(acc);
        PutObjectRequest req = new PutObjectRequest(acc.getBucket(), fullKey, localFile.toFile());
        PutObjectResult r = client.putObject(req);
        if (r == null) {
            throw new RuntimeException("上传失败");
        }
    }

    @Override
    public void uploadStream(StorageAccount account, InputStream inputStream, long size, String key) throws Exception {
        CloudAccount acc = require(account);
        String fullKey = ObjectKeyUtil.buildFullKey(acc.getPrefix(), key);
        COSClient client = getOrCreateClient(acc);
        ObjectMetadata meta = new ObjectMetadata();
        if (size >= 0) {
            meta.setContentLength(size);
        }
        PutObjectRequest req = new PutObjectRequest(acc.getBucket(), fullKey, inputStream, meta);
        PutObjectResult r = client.putObject(req);
        if (r == null) {
            throw new RuntimeException("上传失败");
        }
    }

    @Override
    public void delete(StorageAccount account, List<String> keys) throws Exception {
        CloudAccount acc = require(account);
        if (keys == null || keys.isEmpty()) return;
        COSClient client = getOrCreateClient(acc);
        DeleteObjectsRequest req = new DeleteObjectsRequest(acc.getBucket());
        List<KeyVersion> kv = new ArrayList<>(keys.size());
        for (String k : keys) {
            kv.add(new KeyVersion(ObjectKeyUtil.buildFullKey(acc.getPrefix(), k)));
        }
        req.setKeys(kv);
        client.deleteObjects(req);
    }

    @Override
    public void copy(StorageAccount account, String sourceKey, String destKey) throws Exception {
        CloudAccount acc = require(account);
        COSClient client = getOrCreateClient(acc);
        String sourceFull = ObjectKeyUtil.buildFullKey(acc.getPrefix(), sourceKey);
        String destFull = ObjectKeyUtil.buildFullKey(acc.getPrefix(), destKey);
        CopyObjectRequest req = new CopyObjectRequest(acc.getBucket(), sourceFull, acc.getBucket(), destFull);
        client.copyObject(req);
    }

    @Override
    public String signedDownloadUrl(StorageAccount account, String key, Duration ttl) throws Exception {
        CloudAccount acc = require(account);
        COSClient client = getOrCreateClient(acc);
        String fullKey = ObjectKeyUtil.buildFullKey(acc.getPrefix(), key);
        Date exp = new Date(System.currentTimeMillis() + Math.max(1_000L, ttl.toMillis()));
        GeneratePresignedUrlRequest req = new GeneratePresignedUrlRequest(acc.getBucket(), fullKey, com.qcloud.cos.http.HttpMethodName.GET);
        req.setExpiration(exp);
        URL url = client.generatePresignedUrl(req);
        return url != null ? url.toString() : null;
    }

    @PreDestroy
    public void shutdownClientCache() {
        for (CachedClient c : clientCache.values()) {
            try {
                c.client.shutdown();
            } catch (Exception ignored) {
            }
        }
        clientCache.clear();
    }

    private COSClient buildClient(CloudAccount account) {
        String secret = cloudAccountService.resolveSecret(account);
        if (secret == null || secret.isBlank()) {
            throw new RuntimeException("缺少SecretKey，无法连接COS");
        }
        String region = account.getRegion();
        if (region == null || region.isBlank()) {
            throw new RuntimeException("缺少COS region");
        }
        if (account.getBucket() == null || account.getBucket().isBlank()) {
            throw new RuntimeException("缺少COS bucket");
        }
        String sessionToken = cloudAccountService.resolveSessionToken(account);
        COSCredentials cred = sessionToken != null && !sessionToken.isBlank()
                ? new BasicSessionCredentials(account.getAccessKeyId(), secret, sessionToken)
                : new BasicCOSCredentials(account.getAccessKeyId(), secret);
        ClientConfig clientConfig = new ClientConfig(new Region(region));
        clientConfig.setHttpProtocol(HttpProtocol.https);
        return new COSClient(cred, clientConfig);
    }

    private COSClient getOrCreateClient(CloudAccount account) {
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

    private CloudAccount require(StorageAccount account) {
        if (!(account instanceof CloudAccount acc)) {
            throw new IllegalArgumentException("不支持的账号类型");
        }
        if (acc.getProvider() != StorageProvider.TENCENT_COS) {
            throw new IllegalArgumentException("账号provider不匹配: " + acc.getProvider());
        }
        if (Boolean.FALSE.equals(acc.getEnabled())) {
            throw new IllegalArgumentException("账号已禁用");
        }
        return acc;
    }

    private record CachedClient(COSClient client, LocalDateTime updatedAt) {
    }
}
