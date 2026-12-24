package com.synccloud.filesync.media;

import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.S3Object;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.net.URI;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * silo（S3 协议兼容）媒体对象存储实现。
 *
 * <p>选型说明：仓库已有 AWS SDK v2（{@code software.amazon.awssdk:s3}），silo 是 S3 兼容服务，
 * 用 endpointOverride + path-style 直连即可，不新增 MinIO 客户端依赖，也不与文件同步链路耦合。
 *
 * <p>对象 key 规则：{@code media/{ownerType}/{ownerId}/{yyyyMM}/{sha256前16位}.{ext}}。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class S3MediaObjectStorage implements MediaObjectStorage {

    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyyMM");
    private static final String DEFAULT_CONTENT_TYPE = "application/octet-stream";

    private final MediaStorageProperties properties;
    private volatile S3Client client;
    private final AtomicBoolean bucketChecked = new AtomicBoolean(false);

    @Override
    public boolean enabled() {
        return properties.isEnabled()
                && notBlank(properties.getEndpoint())
                && notBlank(properties.getAccessKey())
                && notBlank(properties.getSecretKey());
    }

    @Override
    public String put(byte[] data, String contentType, String ownerType, String ownerId, String extension) {
        requireEnabled();
        String key = buildKey(ownerType, ownerId, sha256(data), extension);
        try {
            ensureBucket();
            getClient().putObject(builder -> builder
                            .bucket(properties.getBucket())
                            .key(key)
                            .contentType(contentType == null || contentType.isBlank() ? DEFAULT_CONTENT_TYPE : contentType)
                            .contentLength((long) data.length),
                    RequestBody.fromBytes(data));
            return key;
        } catch (Exception e) {
            throw new MediaStorageException("媒体对象上传失败: " + e.getMessage(), e);
        }
    }

    @Override
    public MediaObject get(String objectKey) {
        if (objectKey == null || objectKey.isBlank()) {
            return null;
        }
        requireEnabled();
        try {
            byte[] bytes = getClient().getObjectAsBytes(GetObjectRequest.builder()
                    .bucket(properties.getBucket())
                    .key(objectKey)
                    .build()).asByteArray();
            return new MediaObject(bytes, guessContentType(objectKey));
        } catch (NoSuchKeyException e) {
            return null;
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                return null;
            }
            throw new MediaStorageException("媒体对象读取失败: " + e.getMessage(), e);
        } catch (Exception e) {
            throw new MediaStorageException("媒体对象读取失败: " + e.getMessage(), e);
        }
    }

    @Override
    public boolean exists(String objectKey) {
        if (!enabled() || objectKey == null || objectKey.isBlank()) {
            return false;
        }
        try {
            getClient().headObject(HeadObjectRequest.builder()
                    .bucket(properties.getBucket())
                    .key(objectKey)
                    .build());
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public void delete(String objectKey) {
        if (!enabled() || objectKey == null || objectKey.isBlank()) {
            return;
        }
        try {
            getClient().deleteObject(DeleteObjectRequest.builder()
                    .bucket(properties.getBucket())
                    .key(objectKey)
                    .build());
        } catch (Exception e) {
            throw new MediaStorageException("媒体对象删除失败: " + objectKey, e);
        }
    }

    @Override
    public boolean healthy() {
        if (!enabled()) {
            return false;
        }
        try {
            ensureBucket();
            getClient().headBucket(HeadBucketRequest.builder().bucket(properties.getBucket()).build());
            return true;
        } catch (Exception e) {
            log.warn("媒体对象存储健康检查失败 endpoint={} bucket={}: {}",
                    properties.getEndpoint(), properties.getBucket(), e.getMessage());
            return false;
        }
    }

    @Override
    public List<String> list(String prefix, int limit) {
        if (!enabled()) {
            return List.of();
        }
        try {
            return getClient().listObjectsV2(ListObjectsV2Request.builder()
                            .bucket(properties.getBucket())
                            .prefix(prefix)
                            .maxKeys(limit <= 0 ? 1000 : limit)
                            .build())
                    .contents().stream()
                    .map(s3 -> s3.key())
                    .toList();
        } catch (Exception e) {
            log.warn("媒体对象列表失败 prefix={}: {}", prefix, e.getMessage());
            return List.of();
        }
    }

    @Override
    public List<String> listAll(String prefix) {
        if (!enabled()) {
            return List.of();
        }
        List<String> keys = new ArrayList<>();
        String token = null;
        try {
            do {
                ListObjectsV2Response page = getClient().listObjectsV2(ListObjectsV2Request.builder()
                        .bucket(properties.getBucket())
                        .prefix(prefix)
                        .maxKeys(1000)
                        .continuationToken(token)
                        .build());
                for (S3Object object : page.contents()) {
                    keys.add(object.key());
                }
                token = page.isTruncated() ? page.nextContinuationToken() : null;
            } while (token != null && !token.isBlank() && keys.size() < 500_000);
        } catch (Exception e) {
            log.warn("媒体对象全量列表失败 prefix={}: {}", prefix, e.getMessage());
        }
        return keys;
    }

    // ------------------------------------------------------------------ 内部

    private void ensureBucket() {
        if (!properties.isAutoCreateBucket() || bucketChecked.get()) {
            return;
        }
        synchronized (bucketChecked) {
            if (bucketChecked.get()) {
                return;
            }
            try {
                getClient().headBucket(HeadBucketRequest.builder().bucket(properties.getBucket()).build());
            } catch (Exception e) {
                try {
                    getClient().createBucket(CreateBucketRequest.builder().bucket(properties.getBucket()).build());
                    log.info("已创建媒体 bucket: {}", properties.getBucket());
                } catch (Exception createError) {
                    log.warn("创建媒体 bucket 失败: {}", createError.getMessage());
                }
            }
            bucketChecked.set(true);
        }
    }

    private S3Client getClient() {
        S3Client current = client;
        if (current != null) {
            return current;
        }
        synchronized (this) {
            if (client == null) {
                S3Configuration configuration = S3Configuration.builder()
                        .pathStyleAccessEnabled(properties.isPathStyle())
                        .build();
                client = S3Client.builder()
                        .endpointOverride(URI.create(properties.getEndpoint()))
                        .region(Region.of(properties.getRegion()))
                        .credentialsProvider(StaticCredentialsProvider.create(
                                AwsBasicCredentials.create(properties.getAccessKey(), properties.getSecretKey())))
                        .serviceConfiguration(configuration)
                        .build();
            }
            return client;
        }
    }

    private String buildKey(String ownerType, String ownerId, String sha256, String extension) {
        String prefix = properties.getPrefix() == null || properties.getPrefix().isBlank()
                ? "media" : properties.getPrefix().replaceAll("^/+|/+$", "");
        String owner = sanitize(ownerType == null || ownerType.isBlank() ? "misc" : ownerType);
        String id = sanitize(ownerId == null || ownerId.isBlank() ? "0" : ownerId);
        String hash = sha256 == null || sha256.length() < 16 ? String.valueOf(System.nanoTime()) : sha256.substring(0, 16);
        String ext = sanitize(extension == null || extension.isBlank() ? "bin" : extension.replace(".", ""));
        return prefix + "/" + owner + "/" + id + "/" + MONTH.format(LocalDate.now()) + "/" + hash + "." + ext;
    }

    private void requireEnabled() {
        if (!enabled()) {
            throw new MediaStorageException("媒体对象存储未启用（media.s3.enabled=false）", null);
        }
    }

    private static String sanitize(String value) {
        return value.replaceAll("[^A-Za-z0-9._-]", "_");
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

    static String guessContentType(String key) {
        String lower = key == null ? "" : key.toLowerCase();
        if (lower.endsWith(".webp")) return "image/webp";
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        if (lower.endsWith(".gif")) return "image/gif";
        if (lower.endsWith(".bmp")) return "image/bmp";
        if (lower.endsWith(".avif")) return "image/avif";
        return DEFAULT_CONTENT_TYPE;
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    @PreDestroy
    void shutdown() {
        S3Client current = client;
        if (current != null) {
            try {
                current.close();
            } catch (Exception ignored) {
                // ignore
            }
        }
    }
}
