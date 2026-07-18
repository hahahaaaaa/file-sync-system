package com.synccloud.filesync.storage.impl;

import com.synccloud.filesync.entity.CloudAccount;
import com.synccloud.filesync.service.CloudAccountService;
import com.synccloud.filesync.storage.*;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;

import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

@Service
@Slf4j
@RequiredArgsConstructor
public class AwsS3StorageClient implements StorageProviderClient {
    private final CloudAccountService cloudAccountService;
    private final ConcurrentHashMap<Long, CachedClient> clientCache = new ConcurrentHashMap<>();

    @Override
    public StorageProvider provider() {
        return StorageProvider.AWS_S3;
    }

    @Override
    public StorageListResult list(StorageAccount account, String prefix, String delimiter, String marker, int limit) throws Exception {
        CloudAccount acc = require(account);
        S3Client client = getOrCreateClient(acc);
        String fullPrefix = ObjectKeyUtil.buildFullKey(acc.getPrefix(), prefix);
        ListObjectsV2Request.Builder reqBuilder = ListObjectsV2Request.builder()
                .bucket(acc.getBucket())
                .prefix(fullPrefix)
                .maxKeys(limit > 0 ? limit : 1000);

        if (delimiter != null && !delimiter.isBlank()) {
            reqBuilder.delimiter(delimiter);
        }
        if (marker != null && !marker.isBlank()) {
            reqBuilder.continuationToken(marker);
        }

        ListObjectsV2Response response = client.listObjectsV2(reqBuilder.build());
        List<StorageObject> results = new ArrayList<>();

        if (response.commonPrefixes() != null) {
            for (CommonPrefix cp : response.commonPrefixes()) {
                String key = ObjectKeyUtil.stripAccountPrefix(acc.getPrefix(), cp.prefix());
                String name = ObjectKeyUtil.extractNameFromKey(key, true);
                results.add(StorageObject.builder()
                        .key(key)
                        .name(name)
                        .type(StorageObjectType.DIRECTORY)
                        .size(0L)
                        .build());
            }
        }

        for (S3Object s : response.contents()) {
            if (s.key() != null && delimiter != null && !delimiter.isBlank() && s.key().equals(fullPrefix)) {
                continue;
            }
            String key = ObjectKeyUtil.stripAccountPrefix(acc.getPrefix(), s.key());
            results.add(StorageObject.builder()
                    .key(key)
                    .name(ObjectKeyUtil.extractNameFromKey(key, false))
                    .type(StorageObjectType.FILE)
                    .size(s.size())
                    .etag(s.eTag())
                    .lastModified(s.lastModified() != null
                            ? LocalDateTime.ofInstant(s.lastModified(), ZoneId.systemDefault())
                            : null)
                    .build());
        }

        return StorageListResult.builder()
                .objects(results)
                .truncated(response.isTruncated())
                .nextMarker(response.nextContinuationToken())
                .build();
    }

    @Override
    public StorageObjectMetadata head(StorageAccount account, String key) throws Exception {
        CloudAccount acc = require(account);
        String fullKey = ObjectKeyUtil.buildFullKey(acc.getPrefix(), key);
        HeadObjectResponse response = getOrCreateClient(acc).headObject(HeadObjectRequest.builder()
                .bucket(acc.getBucket())
                .key(fullKey)
                .build());
        return StorageObjectMetadata.builder()
                .key(key)
                .size(response.contentLength())
                .etag(response.eTag())
                .lastModified(response.lastModified() != null
                        ? LocalDateTime.ofInstant(response.lastModified(), ZoneId.systemDefault())
                        : null)
                .build();
    }

    @Override
    public InputStream downloadStream(StorageAccount account, String key) throws Exception {
        CloudAccount acc = require(account);
        String fullKey = ObjectKeyUtil.buildFullKey(acc.getPrefix(), key);
        S3Client client = getOrCreateClient(acc);
        GetObjectRequest request = GetObjectRequest.builder()
                .bucket(acc.getBucket())
                .key(fullKey)
                .build();
        return client.getObject(request);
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
        getOrCreateClient(acc).putObject(PutObjectRequest.builder()
                .bucket(acc.getBucket())
                .key(fullKey)
                .build(), RequestBody.fromFile(localFile));
    }

    @Override
    public void uploadStream(StorageAccount account, InputStream inputStream, long size, String key) throws Exception {
        CloudAccount acc = require(account);
        String fullKey = ObjectKeyUtil.buildFullKey(acc.getPrefix(), key);
        getOrCreateClient(acc).putObject(PutObjectRequest.builder()
                .bucket(acc.getBucket())
                .key(fullKey)
                .build(), RequestBody.fromInputStream(inputStream, size));
    }

    @Override
    public void delete(StorageAccount account, List<String> keys) throws Exception {
        CloudAccount acc = require(account);
        if (keys == null || keys.isEmpty()) return;
        List<ObjectIdentifier> objects = new ArrayList<>();
        for (String k : keys) {
            objects.add(ObjectIdentifier.builder().key(ObjectKeyUtil.buildFullKey(acc.getPrefix(), k)).build());
        }
        getOrCreateClient(acc).deleteObjects(DeleteObjectsRequest.builder()
                .bucket(acc.getBucket())
                .delete(Delete.builder().objects(objects).build())
                .build());
    }

    @Override
    public void copy(StorageAccount account, String sourceKey, String destKey) throws Exception {
        CloudAccount acc = require(account);
        String sourceFull = ObjectKeyUtil.buildFullKey(acc.getPrefix(), sourceKey);
        String destFull = ObjectKeyUtil.buildFullKey(acc.getPrefix(), destKey);
        getOrCreateClient(acc).copyObject(CopyObjectRequest.builder()
                .sourceBucket(acc.getBucket())
                .sourceKey(sourceFull)
                .destinationBucket(acc.getBucket())
                .destinationKey(destFull)
                .build());
    }

    @Override
    public String signedDownloadUrl(StorageAccount account, String key, Duration ttl) throws Exception {
        CloudAccount acc = require(account);
        String fullKey = ObjectKeyUtil.buildFullKey(acc.getPrefix(), key);
        S3Presigner presigner = getOrCreatePresigner(acc);
        GetObjectPresignRequest presignRequest = GetObjectPresignRequest.builder()
                .signatureDuration(ttl)
                .getObjectRequest(GetObjectRequest.builder()
                        .bucket(acc.getBucket())
                        .key(fullKey)
                        .build())
                .build();
        PresignedGetObjectRequest presigned = presigner.presignGetObject(presignRequest);
        return presigned.url().toString();
    }

    private S3Client buildClient(CloudAccount account) {
        String secret = cloudAccountService.resolveSecret(account);
        if (secret == null || secret.isBlank()) {
            throw new RuntimeException("缺少SecretKey，无法连接S3");
        }
        if (account.getBucket() == null || account.getBucket().isBlank()) {
            throw new RuntimeException("缺少S3 bucket");
        }
        String region = account.getRegion() != null ? account.getRegion() : "us-east-1";
        software.amazon.awssdk.services.s3.S3ClientBuilder builder = S3Client.builder()
                .region(Region.of(region))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(account.getAccessKeyId(), secret)));
        if (account.getEndpoint() != null && !account.getEndpoint().isBlank()) {
            try {
                builder.endpointOverride(new URI(account.getEndpoint()));
            } catch (Exception e) {
                log.warn("Invalid endpoint URI: {}", account.getEndpoint());
            }
        }
        return builder.build();
    }

    private S3Presigner buildPresigner(CloudAccount account) {
        String secret = cloudAccountService.resolveSecret(account);
        String region = account.getRegion() != null ? account.getRegion() : "us-east-1";
        S3Presigner.Builder builder = S3Presigner.builder()
                .region(Region.of(region))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(account.getAccessKeyId(), secret)));
        try {
            String endpoint = account.getEndpoint() != null ? account.getEndpoint() : "https://s3.amazonaws.com";
            builder.endpointOverride(new URI(endpoint));
        } catch (Exception e) {
            log.warn("Invalid presigner endpoint URI: {}", account.getEndpoint());
        }
        return builder.build();
    }

    private S3Client getOrCreateClient(CloudAccount account) {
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
                    existing.client.close();
                } catch (Exception ignored) {
                }
                try {
                    existing.presigner.close();
                } catch (Exception ignored) {
                }
            }
            return new CachedClient(buildClient(account), buildPresigner(account), updatedAt);
        });
        return cached.client;
    }

    private S3Presigner getOrCreatePresigner(CloudAccount account) {
        if (account.getId() == null) {
            return buildPresigner(account);
        }
        CachedClient cached = clientCache.compute(account.getId(), (id, existing) -> {
            LocalDateTime updatedAt = account.getUpdatedAt();
            if (existing != null && Objects.equals(existing.updatedAt, updatedAt)) {
                return existing;
            }
            if (existing != null) {
                try { existing.client.close(); } catch (Exception ignored) {}
                try { existing.presigner.close(); } catch (Exception ignored) {}
            }
            return new CachedClient(buildClient(account), buildPresigner(account), updatedAt);
        });
        return cached.presigner;
    }

    @PreDestroy
    public void shutdownClients() {
        clientCache.values().forEach(c -> {
            try {
                c.client.close();
            } catch (Exception ignored) {
            }
            try {
                c.presigner.close();
            } catch (Exception ignored) {
            }
        });
        clientCache.clear();
    }

    private CloudAccount require(StorageAccount account) {
        if (!(account instanceof CloudAccount acc)) {
            throw new IllegalArgumentException("不支持的账号类型");
        }
        if (acc.getProvider() != StorageProvider.AWS_S3) {
            throw new IllegalArgumentException("账号provider不匹配: " + acc.getProvider());
        }
        if (Boolean.FALSE.equals(acc.getEnabled())) {
            throw new IllegalArgumentException("账号已禁用");
        }
        return acc;
    }

    private record CachedClient(S3Client client, S3Presigner presigner, LocalDateTime updatedAt) {
    }
}
