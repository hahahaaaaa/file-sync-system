package com.synccloud.filesync.storage.impl;

import com.github.sardine.DavResource;
import com.github.sardine.Sardine;
import com.github.sardine.SardineFactory;
import com.github.sardine.impl.SardineException;
import com.synccloud.filesync.entity.CloudAccount;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.service.CloudAccountService;
import com.synccloud.filesync.storage.*;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * WebDAV 存储客户端实现
 * 支持连接坚果云、Nextcloud 等 WebDAV 服务器
 *
 * CloudAccount 字段映射:
 * - endpoint: WebDAV 服务器 URL (如 https://dav.jianguoyun.com/dav)
 * - accessKeyId: 用户名
 * - accessKeySecret: 密码
 * - bucket: 基础路径 (如 /backup)，留空表示根目录
 * - prefix: 额外路径前缀
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WebDavStorageClient implements StorageProviderClient {

    private final CloudAccountService cloudAccountService;
    private final ConcurrentHashMap<Long, CachedClient> clientCache = new ConcurrentHashMap<>();

    @Override
    public StorageProvider provider() {
        return StorageProvider.WEBDAV;
    }

    @Override
    public StorageListResult list(StorageAccount account, String prefix, String delimiter, String marker, int limit) throws Exception {
        CloudAccount acc = require(account);
        Sardine sardine = getOrCreateClient(acc);
        String fullPath = buildFullPath(acc, prefix);

        List<DavResource> resources = sardine.list(fullPath, 1);
        List<StorageObject> results = new ArrayList<>();

        // Skip the first entry (it's the directory itself)
        for (int i = 1; i < resources.size(); i++) {
            DavResource res = resources.get(i);
            String key = stripBasePath(res.getPath(), acc);
            String name = extractName(key);
            boolean isDir = res.isDirectory();

            results.add(StorageObject.builder()
                    .key(key)
                    .name(name)
                    .type(isDir ? StorageObjectType.DIRECTORY : StorageObjectType.FILE)
                    .size(isDir ? 0L : res.getContentLength())
                    .etag(res.getEtag())
                    .lastModified(res.getModified() != null
                            ? res.getModified().toInstant().atZone(java.time.ZoneId.systemDefault()).toLocalDateTime()
                            : null)
                    .build());
        }

        // Handle pagination in-memory
        if (marker != null && !marker.isBlank()) {
            final String m = marker;
            int startIndex = -1;
            for (int i = 0; i < results.size(); i++) {
                if (results.get(i).getKey().equals(m)) {
                    startIndex = i + 1;
                    break;
                }
            }
            if (startIndex >= 0 && startIndex < results.size()) {
                results = results.subList(startIndex, results.size());
            } else if (startIndex >= 0) {
                results = new ArrayList<>();
            }
        }

        int lim = limit > 0 ? limit : results.size();
        boolean truncated = results.size() > lim;
        List<StorageObject> paged = results.subList(0, Math.min(lim, results.size()));
        String nextMarker = truncated && !paged.isEmpty() ? paged.get(paged.size() - 1).getKey() : null;

        return StorageListResult.builder()
                .objects(paged)
                .nextMarker(nextMarker)
                .truncated(truncated)
                .build();
    }

    @Override
    public StorageObjectMetadata head(StorageAccount account, String key) throws Exception {
        CloudAccount acc = require(account);
        Sardine sardine = getOrCreateClient(acc);
        String fullPath = buildFullPath(acc, key);

        try {
            List<DavResource> resources = sardine.list(fullPath);
            if (resources.isEmpty()) {
                throw new BusinessException("文件不存在: " + key);
            }
            DavResource res = resources.get(0);
            return StorageObjectMetadata.builder()
                    .key(key)
                    .size(res.getContentLength() != null ? res.getContentLength() : 0L)
                    .etag(res.getEtag())
                    .lastModified(res.getModified() != null
                            ? res.getModified().toInstant().atZone(java.time.ZoneId.systemDefault()).toLocalDateTime()
                            : null)
                    .build();
        } catch (SardineException e) {
            if (e.getStatusCode() == 404) {
                throw new BusinessException("文件不存在: " + key);
            }
            throw e;
        }
    }

    @Override
    public InputStream downloadStream(StorageAccount account, String key) throws Exception {
        CloudAccount acc = require(account);
        Sardine sardine = getOrCreateClient(acc);
        String fullPath = buildFullPath(acc, key);
        return sardine.get(fullPath);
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
        Sardine sardine = getOrCreateClient(acc);
        String fullPath = buildFullPath(acc, key);

        try (InputStream in = Files.newInputStream(localFile)) {
            try {
                sardine.put(fullPath, in);
            } catch (SardineException e) {
                if (e.getStatusCode() == 409) {
                    // 父目录不存在，创建后重试
                    createParentDirectories(sardine, fullPath);
                    try (InputStream retryIn = Files.newInputStream(localFile)) {
                        sardine.put(fullPath, retryIn);
                    }
                } else {
                    throw e;
                }
            }
        }
    }

    @Override
    public void uploadStream(StorageAccount account, InputStream inputStream, long size, String key) throws Exception {
        CloudAccount acc = require(account);
        Sardine sardine = getOrCreateClient(acc);
        String fullPath = buildFullPath(acc, key);

        try {
            sardine.put(fullPath, inputStream);
        } catch (SardineException e) {
            if (e.getStatusCode() == 409) {
                createParentDirectories(sardine, fullPath);
                sardine.put(fullPath, inputStream);
            } else {
                throw e;
            }
        }
    }

    @Override
    public void delete(StorageAccount account, List<String> keys) throws Exception {
        CloudAccount acc = require(account);
        Sardine sardine = getOrCreateClient(acc);

        for (String key : keys) {
            String fullPath = buildFullPath(acc, key);
            try {
                sardine.delete(fullPath);
            } catch (SardineException e) {
                if (e.getStatusCode() != 404) {
                    log.warn("WebDAV 删除失败: {}", fullPath, e);
                }
            }
        }
    }

    @Override
    public void copy(StorageAccount account, String sourceKey, String destKey) throws Exception {
        CloudAccount acc = require(account);
        Sardine sardine = getOrCreateClient(acc);
        String sourceFull = buildFullPath(acc, sourceKey);
        String destFull = buildFullPath(acc, destKey);

        try {
            sardine.copy(sourceFull, destFull);
        } catch (SardineException e) {
            if (e.getStatusCode() == 409) {
                createParentDirectories(sardine, destFull);
                sardine.copy(sourceFull, destFull);
            } else {
                throw e;
            }
        }
    }

    @Override
    public void rename(StorageAccount account, String sourceKey, String destKey) throws Exception {
        CloudAccount acc = require(account);
        Sardine sardine = getOrCreateClient(acc);
        String sourceFull = buildFullPath(acc, sourceKey);
        String destFull = buildFullPath(acc, destKey);

        try {
            sardine.move(sourceFull, destFull);
        } catch (SardineException e) {
            if (e.getStatusCode() == 409) {
                createParentDirectories(sardine, destFull);
                sardine.move(sourceFull, destFull);
            } else {
                throw e;
            }
        }
    }

    @Override
    public String signedDownloadUrl(StorageAccount account, String key, Duration ttl) throws Exception {
        // WebDAV 不支持预签名 URL
        return null;
    }

    private void createParentDirectories(Sardine sardine, String fullPath) throws Exception {
        URI uri = URI.create(fullPath);
        String path = uri.getPath();
        int lastSlash = path.lastIndexOf('/');
        if (lastSlash <= 0) return;

        String parentPath = path.substring(0, lastSlash);
        String baseUrl = uri.getScheme() + "://" + uri.getAuthority();

        String[] segments = parentPath.split("/");
        StringBuilder current = new StringBuilder(baseUrl);
        for (String seg : segments) {
            if (seg.isEmpty()) continue;
            current.append("/").append(seg);
            try {
                sardine.createDirectory(current.toString());
            } catch (SardineException e) {
                if (e.getStatusCode() != 405) { // 405 = 已存在
                    log.debug("创建目录跳过: {}", current);
                }
            }
        }
    }

    private String buildFullPath(CloudAccount acc, String key) {
        String base = acc.getEndpoint();
        if (base == null || base.isBlank()) {
            throw new BusinessException("缺少 WebDAV endpoint 配置");
        }
        if (!base.endsWith("/")) base = base + "/";

        String bucket = acc.getBucket();
        if (bucket != null && !bucket.isBlank()) {
            if (!bucket.startsWith("/")) bucket = "/" + bucket;
            if (!bucket.endsWith("/")) bucket = bucket + "/";
            base = base + bucket.substring(1); // remove leading /
        }

        String prefix = acc.getPrefix();
        if (prefix != null && !prefix.isBlank()) {
            if (!prefix.endsWith("/")) prefix = prefix + "/";
            base = base + prefix;
        }

        if (key != null && !key.isBlank()) {
            if (key.startsWith("/")) key = key.substring(1);
            base = base + key;
        }

        return base;
    }

    private String stripBasePath(String remotePath, CloudAccount acc) {
        String base = "/";
        String bucket = acc.getBucket();
        if (bucket != null && !bucket.isBlank()) {
            if (!bucket.startsWith("/")) bucket = "/" + bucket;
            base = base + bucket.substring(1);
        }
        String prefix = acc.getPrefix();
        if (prefix != null && !prefix.isBlank()) {
            if (!prefix.endsWith("/")) prefix = prefix + "/";
            base = base + prefix;
        }

        if (remotePath.startsWith(base) && base.length() > 1) {
            return remotePath.substring(base.length());
        }
        return remotePath.startsWith("/") ? remotePath.substring(1) : remotePath;
    }

    private String extractName(String key) {
        if (key == null || key.isBlank()) return "/";
        int lastSlash = key.lastIndexOf('/');
        return lastSlash >= 0 ? key.substring(lastSlash + 1) : key;
    }

    private Sardine buildClient(CloudAccount account) {
        String secret = cloudAccountService.resolveSecret(account);
        if (secret == null || secret.isBlank()) {
            throw new BusinessException("缺少 WebDAV 密码");
        }
        if (account.getEndpoint() == null || account.getEndpoint().isBlank()) {
            throw new BusinessException("缺少 WebDAV endpoint");
        }
        Sardine sardine = SardineFactory.begin(account.getAccessKeyId(), secret);
        // 增加超时
        sardine.enablePreemptiveAuthentication(URI.create(account.getEndpoint()).getHost());
        return sardine;
    }

    private Sardine getOrCreateClient(CloudAccount account) {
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
        if (acc.getProvider() != StorageProvider.WEBDAV) {
            throw new IllegalArgumentException("账号 provider 不匹配: " + acc.getProvider());
        }
        if (Boolean.FALSE.equals(acc.getEnabled())) {
            throw new IllegalArgumentException("账号已禁用");
        }
        return acc;
    }

    private record CachedClient(Sardine client, LocalDateTime updatedAt) {
    }
}
