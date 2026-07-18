package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.dto.CrossProviderTransferRequest;
import com.synccloud.filesync.config.SyncProperties;
import com.synccloud.filesync.entity.CloudAccount;
import com.synccloud.filesync.entity.SyncHistory;
import com.synccloud.filesync.repository.SyncHistoryRepository;
import com.synccloud.filesync.service.CloudAccountService;
import com.synccloud.filesync.service.CrossProviderTransferService;
import com.synccloud.filesync.storage.*;
import com.synccloud.filesync.util.RateLimitedInputStream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@Slf4j
@RestController
@RequestMapping("/storage")
@RequiredArgsConstructor
public class ObjectStorageController {
    private final CloudAccountService cloudAccountService;
    private final StorageClientFactory storageClientFactory;
    private final CrossProviderTransferService crossProviderTransferService;
    private final SyncHistoryRepository historyRepository;
    private final SyncProperties syncProperties;

    @GetMapping("/accounts/list")
    public ApiResponse<Void> listMissingAccountId() {
        return ApiResponse.error("缺少accountId，请使用 /storage/accounts/{accountId}/list", "400");
    }

    @GetMapping("/accounts/{accountId}/list")
    public ApiResponse<StorageListResult> list(
            @PathVariable Long accountId,
            @RequestParam(required = false) String prefix,
            @RequestParam(required = false) String delimiter,
            @RequestParam(required = false) String marker,
            @RequestParam(defaultValue = "1000") int limit) throws Exception {
        CloudAccount account = cloudAccountService.getRequired(accountId);
        StorageProviderClient client = storageClientFactory.get(account.getProvider());
        return ApiResponse.success(client.list(account, prefix, delimiter, marker, limit));
    }

    @GetMapping("/accounts/{accountId}/head")
    public ApiResponse<StorageObjectMetadata> head(
            @PathVariable Long accountId,
            @RequestParam String key) throws Exception {
        CloudAccount account = cloudAccountService.getRequired(accountId);
        StorageProviderClient client = storageClientFactory.get(account.getProvider());
        return ApiResponse.success(client.head(account, key));
    }

    @GetMapping("/accounts/{accountId}/signed-url")
    public ApiResponse<String> signedUrl(
            @PathVariable Long accountId,
            @RequestParam String key,
            @RequestParam(defaultValue = "300") long ttlSeconds) throws Exception {
        CloudAccount account = cloudAccountService.getRequired(accountId);
        StorageProviderClient client = storageClientFactory.get(account.getProvider());
        return ApiResponse.success(client.signedDownloadUrl(account, key, Duration.ofSeconds(Math.max(1, ttlSeconds))));
    }

    @GetMapping("/accounts/{accountId}/download")
    public void download(
            @PathVariable Long accountId,
            @RequestParam String key,
            @RequestParam(required = false) Long speedLimitKBps,
            HttpServletResponse response) {
        long start = System.currentTimeMillis();
        CloudAccount account = null;
        StorageProvider provider = null;
        String fileName = extractNameFromKey(key);
        Long fileSize = null;
        try {
            if (key == null || key.isBlank()) {
                if (response != null) {
                    response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
                }
                return;
            }
            account = cloudAccountService.getRequired(accountId);
            provider = account.getProvider();
            StorageProviderClient client = storageClientFactory.get(provider);

            try {
                StorageObjectMetadata meta = client.head(account, key);
                if (meta != null) {
                    fileSize = meta.getSize();
                    if (meta.getKey() != null && !meta.getKey().isBlank()) {
                        fileName = extractNameFromKey(meta.getKey());
                    }
                }
            } catch (Exception ignored) {
            }

            response.setContentType(MediaType.APPLICATION_OCTET_STREAM_VALUE);
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''" + URLEncoder.encode(fileName != null ? fileName : "download", StandardCharsets.UTF_8).replace("+", "%20"));
            if (fileSize != null && fileSize > 0) {
                response.setContentLengthLong(fileSize);
            }

            try (InputStream raw = new BufferedInputStream(client.downloadStream(account, key), 64 * 1024);
                 OutputStream out = response.getOutputStream()) {
                InputStream in = raw;
                if (speedLimitKBps != null && speedLimitKBps > 0) {
                    in = new RateLimitedInputStream(raw, speedLimitKBps * 1024, null);
                }
                byte[] buf = new byte[64 * 1024];
                int len;
                while ((len = in.read(buf)) != -1) {
                    out.write(buf, 0, len);
                }
                out.flush();
            }

            historyRepository.save(SyncHistory.builder()
                    .syncTaskId(0L)
                    .provider(provider)
                    .cloudAccountId(accountId)
                    .operationType(SyncHistory.OperationType.DOWNLOAD)
                    .fileName(fileName)
                    .localPath("Browser Download")
                    .cloudPath(key)
                    .fileSize(fileSize)
                    .status(SyncHistory.OperationStatus.SUCCESS)
                    .errorMessage(null)
                    .durationMs(System.currentTimeMillis() - start)
                    .build());
        } catch (Exception e) {
            try {
                historyRepository.save(SyncHistory.builder()
                        .syncTaskId(0L)
                        .provider(provider)
                        .cloudAccountId(accountId)
                        .operationType(SyncHistory.OperationType.DOWNLOAD)
                        .fileName(fileName)
                        .localPath("Browser Download")
                        .cloudPath(key)
                        .fileSize(fileSize)
                        .status(SyncHistory.OperationStatus.FAILED)
                        .errorMessage(e.getMessage())
                        .durationMs(System.currentTimeMillis() - start)
                        .build());
            } catch (Exception ignored) {
            }
            try {
                if (response != null && !response.isCommitted()) {
                    response.resetBuffer();
                    response.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
                    response.setCharacterEncoding(StandardCharsets.UTF_8.name());
                    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                    response.getWriter().write("{\"success\":false,\"message\":\"" + (e.getMessage() != null ? e.getMessage().replace("\"", "\\\"") : "下载失败") + "\"}");
                    response.flushBuffer();
                }
            } catch (Exception ignored) {
            }
        }
    }

    @PostMapping(value = "/accounts/{accountId}/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<Void> upload(
            @PathVariable Long accountId,
            @RequestParam(required = false) String key,
            @RequestPart("file") MultipartFile file,
            @RequestParam(required = false) Long speedLimitKBps) throws Exception {
        CloudAccount account = cloudAccountService.getRequired(accountId);
        StorageProviderClient client = storageClientFactory.get(account.getProvider());
        Long maxMb = syncProperties.getManualUploadMaxSizeMB();
        if (maxMb != null && maxMb > 0 && file.getSize() > maxMb * 1024 * 1024) {
            return ApiResponse.error("文件超过最大上传限制: " + maxMb + "MB");
        }
        String destKey = key != null && !key.isBlank() ? key : file.getOriginalFilename();
        if (destKey == null || destKey.isBlank()) {
            throw new RuntimeException("缺少key");
        }
        try (InputStream raw = new BufferedInputStream(file.getInputStream(), 64 * 1024)) {
            InputStream in = raw;
            if (speedLimitKBps != null && speedLimitKBps > 0) {
                in = new RateLimitedInputStream(raw, speedLimitKBps * 1024, null);
            }
            client.uploadStream(account, in, file.getSize(), destKey);
        }
        return ApiResponse.success("上传成功", null);
    }

    @DeleteMapping("/accounts/{accountId}")
    public ApiResponse<Void> delete(
            @PathVariable Long accountId,
            @RequestParam List<String> keys) throws Exception {
        CloudAccount account = cloudAccountService.getRequired(accountId);
        StorageProviderClient client = storageClientFactory.get(account.getProvider());
        if (keys == null || keys.isEmpty()) {
            return ApiResponse.success("删除成功", null);
        }
        log.info("对象存储删除对象: accountId={}, keys={}", accountId, keys.size());
        long start = System.currentTimeMillis();
        try {
            client.delete(account, keys);
            long duration = System.currentTimeMillis() - start;
            for (String k : keys) {
                historyRepository.save(SyncHistory.builder()
                        .syncTaskId(0L)
                        .provider(account.getProvider())
                        .cloudAccountId(account.getId())
                        .operationType(SyncHistory.OperationType.DELETE_CLOUD)
                        .fileName(extractNameFromKey(k))
                        .localPath(null)
                        .cloudPath(k)
                        .fileSize(null)
                        .status(SyncHistory.OperationStatus.SUCCESS)
                        .errorMessage(null)
                        .durationMs(duration)
                        .build());
            }
            return ApiResponse.success("删除成功", null);
        } catch (Exception e) {
            long duration = System.currentTimeMillis() - start;
            for (String k : keys) {
                historyRepository.save(SyncHistory.builder()
                        .syncTaskId(0L)
                        .provider(account.getProvider())
                        .cloudAccountId(account.getId())
                        .operationType(SyncHistory.OperationType.DELETE_CLOUD)
                        .fileName(extractNameFromKey(k))
                        .localPath(null)
                        .cloudPath(k)
                        .fileSize(null)
                        .status(SyncHistory.OperationStatus.FAILED)
                        .errorMessage(e.getMessage())
                        .durationMs(duration)
                        .build());
            }
            throw e;
        }
    }

    @DeleteMapping("/accounts/{accountId}/prefix")
    public ApiResponse<Void> deletePrefix(
            @PathVariable Long accountId,
            @RequestParam List<String> prefixes) throws Exception {
        if (prefixes == null || prefixes.isEmpty()) {
            return ApiResponse.success("删除成功", null);
        }
        CloudAccount account = cloudAccountService.getRequired(accountId);
        StorageProviderClient client = storageClientFactory.get(account.getProvider());

        for (String rawPrefix : prefixes) {
            String prefix = normalizePrefix(rawPrefix);
            if (prefix == null) continue;
            log.info("对象存储删除目录前缀: accountId={}, prefix={}", accountId, prefix);
            long start = System.currentTimeMillis();
            try {
                String marker = null;
                while (true) {
                    StorageListResult res = client.list(account, prefix, null, marker, 1000);
                    List<String> toDelete = new ArrayList<>();
                    if (res != null && res.getObjects() != null) {
                        for (StorageObject o : res.getObjects()) {
                            if (o != null && o.getType() == StorageObjectType.FILE && o.getKey() != null && !o.getKey().isBlank()) {
                                toDelete.add(o.getKey());
                            }
                        }
                    }
                    if (!toDelete.isEmpty()) {
                        client.delete(account, toDelete);
                    }
                    if (res == null || !res.isTruncated() || res.getNextMarker() == null || res.getNextMarker().isBlank()) {
                        break;
                    }
                    marker = res.getNextMarker();
                }

                try {
                    client.delete(account, Collections.singletonList(prefix));
                } catch (Exception ignored) {
                }

                historyRepository.save(SyncHistory.builder()
                        .syncTaskId(0L)
                        .provider(account.getProvider())
                        .cloudAccountId(account.getId())
                        .operationType(SyncHistory.OperationType.DELETE_CLOUD)
                        .fileName(extractNameFromKey(prefix))
                        .localPath(null)
                        .cloudPath(prefix)
                        .fileSize(null)
                        .status(SyncHistory.OperationStatus.SUCCESS)
                        .errorMessage("递归删除目录前缀")
                        .durationMs(System.currentTimeMillis() - start)
                        .build());
            } catch (Exception e) {
                historyRepository.save(SyncHistory.builder()
                        .syncTaskId(0L)
                        .provider(account.getProvider())
                        .cloudAccountId(account.getId())
                        .operationType(SyncHistory.OperationType.DELETE_CLOUD)
                        .fileName(extractNameFromKey(prefix))
                        .localPath(null)
                        .cloudPath(prefix)
                        .fileSize(null)
                        .status(SyncHistory.OperationStatus.FAILED)
                        .errorMessage(e.getMessage())
                        .durationMs(System.currentTimeMillis() - start)
                        .build());
                throw e;
            }
        }

        return ApiResponse.success("删除成功", null);
    }

    @PostMapping("/accounts/{accountId}/move")
    public ApiResponse<Void> move(
            @PathVariable Long accountId,
            @RequestBody MoveObjectRequest req) throws Exception {
        CloudAccount account = cloudAccountService.getRequired(accountId);
        StorageProviderClient client = storageClientFactory.get(account.getProvider());

        List<String> keys = req != null ? req.keys : null;
        String destPrefix = req != null ? req.destPrefix : null;
        if (keys == null || keys.isEmpty()) {
            return ApiResponse.success("移动成功", null);
        }

        String normalizedPrefix = normalizePrefix(destPrefix);
        long start = System.currentTimeMillis();
        for (String sourceKey : keys) {
            if (sourceKey == null || sourceKey.isBlank()) continue;
            if (sourceKey.trim().endsWith("/")) {
                historyRepository.save(SyncHistory.builder()
                        .syncTaskId(0L)
                        .provider(account.getProvider())
                        .cloudAccountId(account.getId())
                        .operationType(SyncHistory.OperationType.MOVE)
                        .fileName(extractNameFromKey(sourceKey))
                        .localPath(null)
                        .cloudPath(sourceKey)
                        .fileSize(null)
                        .status(SyncHistory.OperationStatus.FAILED)
                        .errorMessage("对象存储暂不支持移动目录")
                        .durationMs(System.currentTimeMillis() - start)
                        .build());
                throw new RuntimeException("对象存储暂不支持移动目录");
            }

            String destKey = buildMoveDestKey(normalizedPrefix, sourceKey);
            try {
                client.rename(account, sourceKey, destKey);
                historyRepository.save(SyncHistory.builder()
                        .syncTaskId(0L)
                        .provider(account.getProvider())
                        .cloudAccountId(account.getId())
                        .operationType(SyncHistory.OperationType.MOVE)
                        .fileName(extractNameFromKey(destKey))
                        .localPath(null)
                        .cloudPath(destKey)
                        .fileSize(null)
                        .status(SyncHistory.OperationStatus.SUCCESS)
                        .errorMessage("sourceKey=" + sourceKey)
                        .durationMs(System.currentTimeMillis() - start)
                        .build());
            } catch (Exception e) {
                historyRepository.save(SyncHistory.builder()
                        .syncTaskId(0L)
                        .provider(account.getProvider())
                        .cloudAccountId(account.getId())
                        .operationType(SyncHistory.OperationType.MOVE)
                        .fileName(extractNameFromKey(destKey))
                        .localPath(null)
                        .cloudPath(destKey)
                        .fileSize(null)
                        .status(SyncHistory.OperationStatus.FAILED)
                        .errorMessage(e.getMessage())
                        .durationMs(System.currentTimeMillis() - start)
                        .build());
                throw e;
            }
        }

        return ApiResponse.success("移动成功", null);
    }

    private String normalizePrefix(String raw) {
        if (raw == null) return null;
        String p = raw.trim();
        if (p.isEmpty() || "0".equals(p) || "root".equalsIgnoreCase(p)) return "";
        if (p.startsWith("/")) p = p.substring(1);
        if (!p.endsWith("/")) p = p + "/";
        return p;
    }

    private String buildMoveDestKey(String normalizedPrefix, String sourceKey) {
        String src = sourceKey != null ? sourceKey.trim() : "";
        while (src.startsWith("/")) src = src.substring(1);
        String name = extractNameFromKey(src);
        String prefix = normalizedPrefix != null ? normalizedPrefix : "";
        if (prefix.isEmpty()) return name;
        return prefix + name;
    }

    private String extractNameFromKey(String key) {
        if (key == null) return null;
        String k = key.trim();
        while (k.endsWith("/")) {
            k = k.substring(0, k.length() - 1);
        }
        if (k.isEmpty()) return "";
        int idx = k.lastIndexOf('/');
        return idx >= 0 ? k.substring(idx + 1) : k;
    }

    private static class MoveObjectRequest {
        public List<String> keys;
        public String destPrefix;
    }



    @PostMapping("/accounts/{accountId}/rename")
    public ApiResponse<Void> rename(
            @PathVariable Long accountId,
            @RequestParam String sourceKey,
            @RequestParam String destKey) throws Exception {
        CloudAccount account = cloudAccountService.getRequired(accountId);
        StorageProviderClient client = storageClientFactory.get(account.getProvider());
        long start = System.currentTimeMillis();
        try {
            client.rename(account, sourceKey, destKey);
            historyRepository.save(SyncHistory.builder()
                    .syncTaskId(0L)
                    .provider(account.getProvider())
                    .cloudAccountId(account.getId())
                    .operationType(SyncHistory.OperationType.RENAME)
                    .fileName(extractNameFromKey(destKey))
                    .localPath(null)
                    .cloudPath(destKey)
                    .fileSize(null)
                    .status(SyncHistory.OperationStatus.SUCCESS)
                    .errorMessage(sourceKey != null ? ("sourceKey=" + sourceKey) : null)
                    .durationMs(System.currentTimeMillis() - start)
                    .build());
            return ApiResponse.success("重命名成功", null);
        } catch (Exception e) {
            historyRepository.save(SyncHistory.builder()
                    .syncTaskId(0L)
                    .provider(account.getProvider())
                    .cloudAccountId(account.getId())
                    .operationType(SyncHistory.OperationType.RENAME)
                    .fileName(extractNameFromKey(destKey))
                    .localPath(null)
                    .cloudPath(destKey)
                    .fileSize(null)
                    .status(SyncHistory.OperationStatus.FAILED)
                    .errorMessage(e.getMessage())
                    .durationMs(System.currentTimeMillis() - start)
                    .build());
            throw e;
        }
    }

    @PostMapping("/transfer")
    public ApiResponse<Void> transfer(@RequestBody CrossProviderTransferRequest req) throws Exception {
        crossProviderTransferService.transfer(req.getSourceAccountId(), req.getSourceKey(), req.getDestAccountId(), req.getDestKey());
        return ApiResponse.success("转存成功", null);
    }
}
