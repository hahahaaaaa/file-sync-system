package com.synccloud.filesync.storage.impl;

import com.synccloud.filesync.backup.OAuthStorageAccount;
import com.synccloud.filesync.client.Cloud115ApiClient;
import com.synccloud.filesync.storage.StorageAccount;
import com.synccloud.filesync.storage.StorageListResult;
import com.synccloud.filesync.storage.StorageObject;
import com.synccloud.filesync.storage.StorageObjectMetadata;
import com.synccloud.filesync.storage.StorageObjectType;
import com.synccloud.filesync.storage.StorageProvider;
import com.synccloud.filesync.storage.StorageProviderClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 115 网盘存储适配：复用文件管理链路（链路 A）已有能力，不重写上传协议。
 *
 * <p>账号隔离：account 为 {@link OAuthStorageAccount} 时按 accountKey（oauth_token.accountId）
 * 指定目标账号；否则沿用当前激活账号（兼容旧调用）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class Cloud115StorageClient implements StorageProviderClient {

    private final Cloud115ApiClient cloud115ApiClient;

    @Override
    public StorageProvider provider() {
        return StorageProvider.CLOUD115;
    }

    @Override
    public StorageListResult list(StorageAccount account, String prefix, String delimiter,
                                 String marker, int limit) throws Exception {
        String accountKey = accountKey(account);
        String path = normalizePath(prefix);
        String cid = resolveDirectory(path, accountKey, false);
        if (cid == null) {
            // 目录不存在视为空列表：首次备份时由 upload 负责创建
            return StorageListResult.builder().objects(List.of()).truncated(false).build();
        }
        int offset = marker == null || marker.isBlank() ? 0 : Integer.parseInt(marker);
        int pageSize = limit <= 0 ? 200 : limit;
        List<Map<String, Object>> files = cloud115ApiClient.getFileList(cid, pageSize, offset, null, null, accountKey);
        List<StorageObject> objects = new ArrayList<>();
        for (Map<String, Object> file : files) {
            String name = str(file.get("fn"));
            if (name.isBlank()) continue;
            boolean directory = "0".equals(str(file.get("fc")));
            String key = (path.isEmpty() ? "" : path + "/") + name;
            objects.add(StorageObject.builder()
                    .key(key)
                    .name(name)
                    .type(directory ? StorageObjectType.DIRECTORY : StorageObjectType.FILE)
                    .size(number(file.get("fs")))
                    .etag(str(file.get("sha1")))
                    .lastModified(fromEpoch(number(file.get("upt"))))
                    .build());
        }
        boolean truncated = files.size() >= pageSize;
        return StorageListResult.builder()
                .objects(objects)
                .truncated(truncated)
                .nextMarker(truncated ? String.valueOf(offset + files.size()) : null)
                .build();
    }

    @Override
    public StorageObjectMetadata head(StorageAccount account, String key) throws Exception {
        Map<String, Object> info = cloud115ApiClient.getFileInfoByPath("/" + normalizePath(key), accountKey(account));
        if (info == null) {
            throw new java.io.FileNotFoundException("115 文件不存在: " + key);
        }
        return StorageObjectMetadata.builder()
                .key(key)
                .size(number(info.get("size_byte")))
                .etag(str(info.get("sha1")))
                .lastModified(null)
                .build();
    }

    @Override
    public InputStream downloadStream(StorageAccount account, String key) throws Exception {
        Map<String, Object> info = cloud115ApiClient.getFileInfoByPath("/" + normalizePath(key), accountKey(account));
        String pickCode = info == null ? null : str(info.get("pick_code"));
        if (pickCode.isBlank()) {
            throw new java.io.FileNotFoundException("115 文件不存在或缺少 pick_code: " + key);
        }
        return cloud115ApiClient.getDownloadStream(pickCode, accountKey(account));
    }

    @Override
    public void downloadTo(StorageAccount account, String key, Path targetPath) throws Exception {
        Map<String, Object> info = cloud115ApiClient.getFileInfoByPath("/" + normalizePath(key), accountKey(account));
        String pickCode = info == null ? null : str(info.get("pick_code"));
        if (pickCode.isBlank()) {
            throw new java.io.FileNotFoundException("115 文件不存在或缺少 pick_code: " + key);
        }
        cloud115ApiClient.downloadFile(pickCode, targetPath, null);
    }

    @Override
    public void uploadFile(StorageAccount account, Path localFile, String key) throws Exception {
        String accountKey = accountKey(account);
        String normalized = normalizePath(key);
        String parent = parentOf(normalized);
        String cid = resolveDirectory(parent, accountKey, true);
        cloud115ApiClient.uploadFile(localFile, cid, null, null, null, accountKey);
        log.info("115 上传完成 account={} key={} size={}", accountKey, key, Files.size(localFile));
    }

    @Override
    public void uploadStream(StorageAccount account, InputStream inputStream, long size, String key) throws Exception {
        Path temp = Files.createTempFile("fss-115-upload-", ".bin");
        try {
            Files.copy(inputStream, temp, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            uploadFile(account, temp, key);
        } finally {
            try {
                Files.deleteIfExists(temp);
            } catch (Exception ignored) {
                // 临时文件清理失败不影响主流程
            }
        }
    }

    @Override
    public void delete(StorageAccount account, List<String> keys) throws Exception {
        String accountKey = accountKey(account);
        List<String> fileIds = new ArrayList<>();
        for (String key : keys) {
            Map<String, Object> info = cloud115ApiClient.getFileInfoByPath("/" + normalizePath(key), accountKey);
            String fileId = info == null ? null : str(info.get("file_id"));
            if (!fileId.isBlank()) {
                fileIds.add(fileId);
            } else {
                log.warn("115 删除跳过：文件不存在 key={}", key);
            }
        }
        if (fileIds.isEmpty()) {
            return;
        }
        cloud115ApiClient.deleteFiles(fileIds, accountKey);
    }

    @Override
    public void copy(StorageAccount account, String sourceKey, String destKey) throws Exception {
        // 115 无按路径 copy 的稳定接口：下载 + 上传组合实现（备份场景不依赖 copy）
        Path temp = Files.createTempFile("fss-115-copy-", ".bin");
        try {
            downloadTo(account, sourceKey, temp);
            uploadFile(account, temp, destKey);
        } finally {
            try {
                Files.deleteIfExists(temp);
            } catch (Exception ignored) {
                // ignore
            }
        }
    }

    @Override
    public String signedDownloadUrl(StorageAccount account, String key, Duration ttl) throws Exception {
        Map<String, Object> info = cloud115ApiClient.getFileInfoByPath("/" + normalizePath(key), accountKey(account));
        String pickCode = info == null ? null : str(info.get("pick_code"));
        if (pickCode.isBlank()) {
            throw new java.io.FileNotFoundException("115 文件不存在或缺少 pick_code: " + key);
        }
        return cloud115ApiClient.getDownloadUrl(pickCode);
    }

    // ------------------------------------------------------------------ 内部

    /** 逐级解析目录，create=true 时自动创建缺失目录（在目标账号下创建）。 */
    private String resolveDirectory(String path, String accountKey, boolean create) throws Exception {
        if (path == null || path.isBlank()) {
            return "0";
        }
        String cid = "0";
        for (String segment : path.split("/")) {
            if (segment.isBlank()) continue;
            String found = cloud115ApiClient.getDirectoryIdByName(segment, cid, accountKey);
            if (found != null && !found.isBlank()) {
                cid = found;
                continue;
            }
            if (!create) {
                return null;
            }
            String created = cloud115ApiClient.createDirectory(cid, segment, accountKey);
            if (created == null || created.isBlank()) {
                throw new IllegalStateException("115 创建目录失败: " + path);
            }
            cid = created;
        }
        return cid;
    }

    private static String accountKey(StorageAccount account) {
        if (account instanceof OAuthStorageAccount oauth) {
            return oauth.getAccountKey();
        }
        return null;
    }

    private static String normalizePath(String value) {
        if (value == null) return "";
        String path = value.replace('\\', '/').trim();
        while (path.startsWith("/")) path = path.substring(1);
        while (path.endsWith("/")) path = path.substring(0, path.length() - 1);
        return path;
    }

    private static String parentOf(String path) {
        int index = path.lastIndexOf('/');
        return index < 0 ? "" : path.substring(0, index);
    }

    private static LocalDateTime fromEpoch(long seconds) {
        return seconds <= 0 ? null : LocalDateTime.ofInstant(Instant.ofEpochSecond(seconds), ZoneId.systemDefault());
    }

    private static String str(Object value) {
        return value == null ? "" : value.toString();
    }

    private static long number(Object value) {
        if (value == null) return 0L;
        if (value instanceof Number n) return n.longValue();
        try {
            return Long.parseLong(value.toString());
        } catch (Exception e) {
            return 0L;
        }
    }
}
