package com.synccloud.filesync.storage.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.backup.OAuthStorageAccount;
import com.synccloud.filesync.client.BaiduPanApiClient;
import com.synccloud.filesync.entity.OAuthToken;
import com.synccloud.filesync.service.BaiduPanUploadService;
import com.synccloud.filesync.service.OAuthService;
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
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 百度网盘存储适配（链路 A）：list / head / download / upload / delete 全部复用
 * {@link BaiduPanApiClient} 与 {@link BaiduPanUploadService}，按 oauth_token.id 指定账号。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BaiduPanStorageClient implements StorageProviderClient {

    private final BaiduPanApiClient baiduPanApiClient;
    private final BaiduPanUploadService baiduPanUploadService;
    private final OAuthService oAuthService;
    private final ObjectMapper objectMapper;

    @Override
    public StorageProvider provider() {
        return StorageProvider.BAIDU_PAN;
    }

    @Override
    public StorageListResult list(StorageAccount account, String prefix, String delimiter,
                                 String marker, int limit) throws Exception {
        Long accountId = accountId(account);
        int start = marker == null || marker.isBlank() ? 0 : Integer.parseInt(marker);
        int pageSize = limit <= 0 ? 200 : limit;
        Map<String, String> query = new LinkedHashMap<>();
        query.put("dir", toAbsolutePath(prefix));
        query.put("start", String.valueOf(start));
        query.put("limit", String.valueOf(pageSize));
        query.put("order", "time");
        query.put("desc", "1");
        query.put("web", "1");
        JsonNode json = baiduPanApiClient.xpanFileGet("list", query, accountId);
        List<StorageObject> objects = new ArrayList<>();
        JsonNode list = json == null ? null : json.get("list");
        if (list != null && list.isArray()) {
            for (JsonNode item : list) {
                String name = item.path("server_filename").asText("");
                if (name.isBlank()) continue;
                String path = item.path("path").asText("");
                boolean directory = item.path("isdir").asInt(0) == 1;
                objects.add(StorageObject.builder()
                        .key(stripLeadingSlash(path.isBlank() ? name : path))
                        .name(name)
                        .type(directory ? StorageObjectType.DIRECTORY : StorageObjectType.FILE)
                        .size(item.path("size").asLong(0))
                        .etag(item.path("md5").asText(null))
                        .lastModified(fromEpoch(item.path("mtime").asLong(0)))
                        .build());
            }
        }
        boolean hasMore = json != null && json.path("has_more").asInt(0) == 1;
        return StorageListResult.builder()
                .objects(objects)
                .truncated(hasMore)
                .nextMarker(hasMore ? String.valueOf(start + objects.size()) : null)
                .build();
    }

    @Override
    public StorageObjectMetadata head(StorageAccount account, String key) throws Exception {
        JsonNode meta = findMeta(key, accountId(account));
        if (meta == null) {
            throw new java.io.FileNotFoundException("百度网盘文件不存在: " + key);
        }
        return StorageObjectMetadata.builder()
                .key(key)
                .size(meta.path("size").asLong(0))
                .etag(meta.path("md5").asText(null))
                .lastModified(fromEpoch(meta.path("mtime").asLong(0)))
                .build();
    }

    @Override
    public InputStream downloadStream(StorageAccount account, String key) throws Exception {
        return openDownload(key, accountId(account));
    }

    @Override
    public void downloadTo(StorageAccount account, String key, Path targetPath) throws Exception {
        Files.createDirectories(targetPath.toAbsolutePath().getParent());
        try (InputStream input = downloadStream(account,key)) {
            Files.copy(input,targetPath,java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
    }

    @Override
    public void uploadFile(StorageAccount account, Path localFile, String key) throws Exception {
        Long accountId = accountId(account);
        String remotePath = toAbsolutePath(key);
        ensureParentDirectory(remotePath, accountId);
        baiduPanUploadService.upload(localFile, remotePath, null, accountId);
        log.info("百度网盘上传完成 account={} key={} size={}", accountId, key, Files.size(localFile));
    }

    @Override
    public void uploadStream(StorageAccount account, InputStream inputStream, long size, String key) throws Exception {
        Path temp = Files.createTempFile("fss-baidu-upload-", ".bin");
        try {
            Files.copy(inputStream, temp, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            uploadFile(account, temp, key);
        } finally {
            try {
                Files.deleteIfExists(temp);
            } catch (Exception ignored) {
                // ignore
            }
        }
    }

    @Override
    public void delete(StorageAccount account, List<String> keys) throws Exception {
        Long accountId = accountId(account);
        List<String> paths = new ArrayList<>();
        for (String key : keys) {
            paths.add(toAbsolutePath(key));
        }
        if (paths.isEmpty()) {
            return;
        }
        Map<String, String> query = new LinkedHashMap<>();
        query.put("opera", "delete");
        Map<String, String> form = new LinkedHashMap<>();
        form.put("async", "0");
        form.put("filelist", objectMapper.writeValueAsString(paths));
        baiduPanApiClient.xpanFilePost("filemanager", query, form, accountId);
    }

    @Override
    public void copy(StorageAccount account, String sourceKey, String destKey) throws Exception {
        Path temp = Files.createTempFile("fss-baidu-copy-", ".bin");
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
        Long accountId = accountId(account);
        JsonNode meta = findMeta(key, accountId);
        String dlink = meta == null ? null : meta.path("dlink").asText(null);
        if (dlink == null || dlink.isBlank()) {
            throw new java.io.FileNotFoundException("百度网盘文件不存在或缺少 dlink: " + key);
        }
        return appendAccessToken(dlink, requireToken(accountId));
    }

    // ------------------------------------------------------------------ 内部

    private InputStream openDownload(String key, Long accountId) throws Exception {
        JsonNode meta = findMeta(key, accountId);
        if (meta == null) {
            throw new java.io.FileNotFoundException("百度网盘文件不存在: " + key);
        }
        String dlink = meta.path("dlink").asText(null);
        if (dlink == null || dlink.isBlank()) {
            throw new IllegalStateException("百度网盘未返回下载地址: " + key);
        }
        String token = requireToken(accountId);
        String url = appendAccessToken(dlink, token);
        HttpClient client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(30))
                .build();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofMinutes(30))
                .header("User-Agent", "pan.baidu.com")
                .header("Referer", "https://pan.baidu.com/")
                .GET()
                .build();
        HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        if (response.statusCode() != 200) {
            response.body().close();
            throw new IllegalStateException("百度网盘下载失败: HTTP " + response.statusCode());
        }
        return response.body();
    }

    /** 按绝对路径取元数据（含 dlink）。 */
    private JsonNode findMeta(String key, Long accountId) throws Exception {
        String path = toAbsolutePath(key);
        String dir = path.contains("/") ? path.substring(0, path.lastIndexOf('/')) : "/";
        if (dir.isBlank()) dir = "/";
        String name = path.substring(path.lastIndexOf('/') + 1);
        Map<String, String> query = new LinkedHashMap<>();
        query.put("dir", dir);
        int pageSize = 1000;
        query.put("limit",String.valueOf(pageSize));
        query.put("web","1");
        String last = null;
        for (int offset = 0; ; offset += pageSize) {
            query.put("start",String.valueOf(offset));
            JsonNode list = baiduPanApiClient.xpanFileGet("list",query,accountId).path("list");
            if (!list.isArray() || list.isEmpty()) return null;
            for (JsonNode item : list) {
                if (!name.equals(item.path("server_filename").asText())) continue;
                if (!item.path("dlink").asText("").isBlank()) return item;
                String id = item.path("fs_id").asText();
                if (!id.matches("[0-9]+")) return null;
                JsonNode meta = baiduPanApiClient.xpanMultimediaGet("filemetas",
                        Map.of("fsids","[" + id + "]","dlink","1"),accountId).path("list").path(0);
                return meta.isObject() ? meta : null;
            }
            String tail = list.get(list.size()-1).path("fs_id").asText();
            if (list.size() < pageSize || tail.equals(last)) return null;
            last = tail;
        }
    }

    /** 逐级创建父目录，失败不阻断上传（已存在时百度返回 errno 非 0）。 */
    private void ensureParentDirectory(String remotePath, Long accountId) {
        int index = remotePath.lastIndexOf('/');
        if (index <= 0) {
            return;
        }
        String dir = "";
        for (String segment : remotePath.substring(0,index).split("/")) {
            if (segment.isBlank()) continue;
            dir += "/" + segment;
            try {
                baiduPanApiClient.xpanFilePost("create", null, Map.of("path",dir,"isdir","1",
                        "size","0","block_list","[]","rtype","0"), accountId);
            } catch (Exception e) {
                // Existing folders may return a non-zero errno. The file upload verifies the final path.
                log.debug("百度网盘目录可能已存在");
            }
        }
    }

    private String requireToken(Long accountId) {
        OAuthToken token = accountId == null
                ? oAuthService.getActiveToken(StorageProvider.BAIDU_PAN)
                .orElseThrow(() -> new IllegalStateException("没有可用的百度网盘授权账号"))
                : oAuthService.getTokenByDbId(accountId)
                .orElseThrow(() -> new IllegalStateException("百度网盘账号不存在: " + accountId));
        if (token.getAccessToken() == null || token.getAccessToken().isBlank()) {
            throw new IllegalStateException("百度网盘 token 为空，请重新授权");
        }
        return token.getAccessToken();
    }

    private static String appendAccessToken(String url, String accessToken) {
        if (url.contains("access_token=")) {
            return url;
        }
        String encoded = URLEncoder.encode(accessToken, StandardCharsets.UTF_8);
        return url + (url.contains("?") ? "&" : "?") + "access_token=" + encoded;
    }

    private static Long accountId(StorageAccount account) {
        if (account instanceof OAuthStorageAccount oauth) {
            return oauth.getId();
        }
        return account == null ? null : account.getId();
    }

    private static String toAbsolutePath(String value) {
        String path = value == null ? "" : value.replace('\\', '/').trim();
        while (path.endsWith("/")) path = path.substring(0, path.length() - 1);
        if (path.isBlank()) return "/";
        return path.startsWith("/") ? path : "/" + path;
    }

    private static String stripLeadingSlash(String value) {
        String path = value == null ? "" : value;
        while (path.startsWith("/")) path = path.substring(1);
        return path;
    }

    private static LocalDateTime fromEpoch(long seconds) {
        return seconds <= 0 ? null : LocalDateTime.ofInstant(Instant.ofEpochSecond(seconds), ZoneId.systemDefault());
    }
}
