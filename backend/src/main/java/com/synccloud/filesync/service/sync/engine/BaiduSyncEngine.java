package com.synccloud.filesync.service.sync.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.synccloud.filesync.client.BaiduPanApiClient;
import com.synccloud.filesync.config.BaiduPanProperties;
import com.synccloud.filesync.dto.SyncProgressDTO;
import com.synccloud.filesync.entity.OAuthToken;
import com.synccloud.filesync.entity.SyncHistory;
import com.synccloud.filesync.entity.SyncTask;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.model.baidu.BaiduRemoteFile;
import com.synccloud.filesync.model.sync.SyncTransferStats;
import com.synccloud.filesync.service.BaiduPanUploadService;
import com.synccloud.filesync.service.OAuthService;
import com.synccloud.filesync.service.cloud.baidu.BaiduDirectoryEnsurer;
import com.synccloud.filesync.service.cloud.baidu.BaiduPathUtils;
import com.synccloud.filesync.service.cloud.baidu.BaiduUploadRetryPolicy;
import com.synccloud.filesync.service.sync.SyncConcurrencyService;
import com.synccloud.filesync.service.sync.SyncFilterService;
import com.synccloud.filesync.service.sync.SyncHistoryService;
import com.synccloud.filesync.service.sync.SyncPauseResumeService;
import com.synccloud.filesync.service.sync.SyncProgressService;
import com.synccloud.filesync.storage.StorageProvider;
import com.synccloud.filesync.util.RateLimitedInputStream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.BufferedInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Service
@RequiredArgsConstructor
public class BaiduSyncEngine {

    private final BaiduPanApiClient baiduPanApiClient;
    private final BaiduPanProperties baiduPanProperties;
    private final OAuthService oAuthService;
    private final SyncProgressService syncProgressService;
    private final SyncHistoryService syncHistoryService;
    private final SyncFilterService syncFilterService;
    private final BaiduPathUtils baiduPathUtils;
    private final BaiduDirectoryEnsurer baiduDirectoryEnsurer;
    private final BaiduUploadRetryPolicy baiduUploadRetryPolicy;
    private final BaiduPanUploadService baiduPanUploadService;
    private final SyncConcurrencyService syncConcurrencyService;
    private final SyncPauseResumeService syncPauseResumeService;

    private final Map<Long, SyncTransferStats> transferStatsMap = new ConcurrentHashMap<>();

    public void executeBaiduPanSync(SyncTask task, SyncProgressDTO progress, String localPath, String cloudPath) throws Exception {
        String basePath = baiduPathUtils.applyBaiduAppsPrefix(baiduPathUtils.normalizeBaiduPath(cloudPath));
        SyncTransferStats stats = new SyncTransferStats();
        transferStatsMap.put(task.getId(), stats);

        progress.setPhase("SCANNING");
        progress.setStatus("RUNNING");
        syncProgressService.broadcastProgress(task.getId());

        Map<String, Path> localFiles = syncFilterService.scanLocalFilesWithPath(localPath, task);
        Long baiduAccountDbId = task.getCloudAccountId();
        Map<String, BaiduRemoteFile> remoteFiles;
        if (task.getSyncDirection() == SyncTask.SyncDirection.UPLOAD_ONLY) {
            remoteFiles = new HashMap<>();
        } else {
            remoteFiles = listAllBaiduFiles(basePath, task, baiduAccountDbId);
        }

        Set<String> keys = new LinkedHashSet<>();
        keys.addAll(localFiles.keySet());
        keys.addAll(remoteFiles.keySet());

        progress.setTotalFiles(keys.size());
        progress.setProcessedFiles(0);
        syncProgressService.broadcastProgress(task.getId());

        Set<String> createdDirs = new HashSet<>();

        int processed = 0;
        for (String rel : keys) {
            if (!syncConcurrencyService.isRunning(task.getId())) break;
            if (Boolean.TRUE.equals(syncPauseResumeService.getPauseRequestedMap().get(task.getId()))) break;

            Path localFile = localFiles.get(rel);
            BaiduRemoteFile remote = remoteFiles.get(rel);
            String remotePath = baiduPathUtils.joinBaiduPath(basePath, rel);

            long start = System.currentTimeMillis();
            try {
                if (task.getSyncDirection() == SyncTask.SyncDirection.UPLOAD_ONLY) {
                    if (localFile != null) {
                        baiduDirectoryEnsurer.ensureBaiduDirectories(remotePath, createdDirs, baiduAccountDbId);
                        baiduPanUploadService.upload(localFile, remotePath, task.getUploadSpeedLimit(), task.getCloudAccountId());
                        syncHistoryService.recordHistory(task.getId(), SyncHistory.OperationType.UPLOAD, localFile.getFileName().toString(), localFile.toString(), remotePath, Files.size(localFile), SyncHistory.OperationStatus.SUCCESS, null, System.currentTimeMillis() - start);
                    }
                } else if (task.getSyncDirection() == SyncTask.SyncDirection.DOWNLOAD_ONLY) {
                    if (remote != null) {
                        Path targetPath = Paths.get(localPath, rel);
                        Files.createDirectories(targetPath.getParent());
                        downloadBaiduByFsId(remote.getFsId(), targetPath, baiduAccountDbId);
                        syncHistoryService.recordHistory(task.getId(), SyncHistory.OperationType.DOWNLOAD, remote.getFileName(), targetPath.toString(), remote.getPath(), remote.getSize(), SyncHistory.OperationStatus.SUCCESS, null, System.currentTimeMillis() - start);
                    }
                } else {
                    if (localFile != null && remote == null) {
                        baiduDirectoryEnsurer.ensureBaiduDirectories(remotePath, createdDirs, baiduAccountDbId);
                        baiduPanUploadService.upload(localFile, remotePath, task.getUploadSpeedLimit(), task.getCloudAccountId());
                        syncHistoryService.recordHistory(task.getId(), SyncHistory.OperationType.UPLOAD, localFile.getFileName().toString(), localFile.toString(), remotePath, Files.size(localFile), SyncHistory.OperationStatus.SUCCESS, null, System.currentTimeMillis() - start);
                    } else if (localFile == null && remote != null) {
                        Path targetPath = Paths.get(localPath, rel);
                        Files.createDirectories(targetPath.getParent());
                        downloadBaiduByFsId(remote.getFsId(), targetPath, baiduAccountDbId);
                        syncHistoryService.recordHistory(task.getId(), SyncHistory.OperationType.DOWNLOAD, remote.getFileName(), targetPath.toString(), remote.getPath(), remote.getSize(), SyncHistory.OperationStatus.SUCCESS, null, System.currentTimeMillis() - start);
                    } else if (localFile != null) {
                        long localMtime = 0;
                        try {
                            localMtime = Files.getLastModifiedTime(localFile).toMillis() / 1000;
                        } catch (Exception ignored) {}

                        if (remote != null && remote.getMtime() > 0 && localMtime > 0 && remote.getMtime() != localMtime) {
                            if (localMtime > remote.getMtime()) {
                                baiduDirectoryEnsurer.ensureBaiduDirectories(remotePath, createdDirs, baiduAccountDbId);
                                baiduPanUploadService.upload(localFile, remotePath, task.getUploadSpeedLimit(), task.getCloudAccountId());
                                syncHistoryService.recordHistory(task.getId(), SyncHistory.OperationType.UPLOAD, localFile.getFileName().toString(), localFile.toString(), remotePath, Files.size(localFile), SyncHistory.OperationStatus.SUCCESS, null, System.currentTimeMillis() - start);
                            } else {
                                Path targetPath = Paths.get(localPath, rel);
                                Files.createDirectories(targetPath.getParent());
                                downloadBaiduByFsId(remote.getFsId(), targetPath, baiduAccountDbId);
                                syncHistoryService.recordHistory(task.getId(), SyncHistory.OperationType.DOWNLOAD, remote.getFileName(), targetPath.toString(), remote.getPath(), remote.getSize(), SyncHistory.OperationStatus.SUCCESS, null, System.currentTimeMillis() - start);
                            }
                        }
                    }
                }
            } catch (Exception e) {
                String fileName = localFile != null ? localFile.getFileName().toString() : (remote != null ? remote.getFileName() : rel);
                SyncHistory.OperationType opType = (task.getSyncDirection() == SyncTask.SyncDirection.DOWNLOAD_ONLY) ? SyncHistory.OperationType.DOWNLOAD : SyncHistory.OperationType.UPLOAD;
                syncHistoryService.recordHistory(task.getId(), opType, fileName, localFile != null ? localFile.toString() : null, remote != null ? remote.getPath() : remotePath, remote != null ? remote.getSize() : null, SyncHistory.OperationStatus.FAILED, e.getMessage(), System.currentTimeMillis() - start);
            }

            processed++;
            syncProgressService.updateProgress(progress, processed, rel);
        }
    }

    public Map<String, BaiduRemoteFile> listAllBaiduFiles(String basePath, SyncTask task, Long baiduAccountDbId) throws Exception {
        Map<String, BaiduRemoteFile> out = new HashMap<>();
        Set<String> allowedExtensions = task != null ? syncFilterService.buildAllowedExtensions(task) : java.util.Collections.emptySet();
        Set<String> excludedExtensions = task != null ? syncFilterService.buildExcludedExtensions(task) : java.util.Collections.emptySet();
        Set<String> rules = com.synccloud.filesync.util.SpecificFilesMatcher.parseRules(task != null ? task.getSpecificFiles() : null);
        Long maxBytes = task != null && task.getMaxFileSize() != null ? task.getMaxFileSize() * 1024 * 1024 : null;
        Long minBytes = task != null && task.getMinFileSize() != null ? task.getMinFileSize() * 1024 : null;
        int start = 0;
        int limit = 1000;
        while (true) {
            Map<String, String> q = new LinkedHashMap<>();
            q.put("path", basePath);
            q.put("recursion", "1");
            q.put("start", String.valueOf(start));
            q.put("limit", String.valueOf(limit));
            JsonNode json = baiduPanApiClient.xpanMultimediaGet("listall", q, baiduAccountDbId);
            JsonNode list = json != null && json.has("list") ? json.get("list") : null;
            if (list != null && list.isArray()) {
                for (JsonNode it : list) {
                    if (it.has("isdir") && it.get("isdir").asInt() == 1) continue;
                    String path = it.has("path") ? it.get("path").asText() : null;
                    if (path == null || path.isBlank()) continue;
                    String rel = path.startsWith(basePath) ? path.substring(basePath.length()) : path;
                    if (rel.startsWith("/")) rel = rel.substring(1);
                    if (rel.isBlank()) continue;
                    String fileName = it.has("server_filename") ? it.get("server_filename").asText() : (it.has("filename") ? it.get("filename").asText() : Paths.get(path).getFileName().toString());
                    String fsId = it.has("fs_id") ? String.valueOf(it.get("fs_id").asLong()) : null;
                    long size = it.has("size") ? it.get("size").asLong() : 0L;
                    long mtime = it.has("server_mtime") ? it.get("server_mtime").asLong() : 0L;
                    if (!syncFilterService.shouldIncludeRelativeFile(rel, size, allowedExtensions, excludedExtensions, rules, minBytes, maxBytes)) continue;
                    out.put(rel, new BaiduRemoteFile(fsId, path, fileName, size, mtime));
                }
            }
            int hasMore = json != null && json.has("has_more") ? json.get("has_more").asInt() : 0;
            if (hasMore != 1) break;
            int cursor = json.has("cursor") ? json.get("cursor").asInt() : (start + limit);
            start = cursor;
        }
        return out;
    }

    public void downloadBaiduByFsId(String fsId, Path targetPath, Long baiduAccountDbId) throws Exception {
        if (fsId == null || fsId.isBlank()) throw new BusinessException("fs_id为空，无法下载");
        JsonNode metas = baiduPanApiClient.xpanMultimediaGet("filemetas", Map.of("fsids", "[" + fsId + "]", "dlink", "1"), baiduAccountDbId);
        JsonNode list = metas.has("list") ? metas.get("list") : null;
        if (list == null || !list.isArray() || list.size() == 0) throw new BusinessException("获取下载地址失败");
        JsonNode meta = list.get(0);
        String dlink = meta.has("dlink") ? meta.get("dlink").asText() : null;
        if (dlink == null || dlink.isBlank()) throw new BusinessException("缺少dlink");

        OAuthToken token;
        if (baiduAccountDbId != null && baiduAccountDbId > 0) {
            token = oAuthService.getTokenByDbId(baiduAccountDbId)
                    .orElseThrow(() -> new BusinessException("指定的百度网盘账号不存在: " + baiduAccountDbId));
        } else {
            token = oAuthService.getActiveToken(StorageProvider.BAIDU_PAN)
                    .orElseThrow(() -> new BusinessException("没有可用的百度网盘授权账号"));
        }
        String url = dlink.contains("access_token=") ? dlink : (dlink + (dlink.contains("?") ? "&" : "?") + "access_token=" + URLEncoder.encode(token.getAccessToken(), StandardCharsets.UTF_8));

        HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(30)).build();
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofMinutes(30))
                .header("User-Agent", "pan.baidu.com")
                .header("Referer", "https://pan.baidu.com/")
                .GET()
                .build();
        HttpResponse<InputStream> resp = sendBaiduDownloadFollowRedirects(client, req, token.getAccessToken());
        if (resp.statusCode() != 200) throw new BusinessException("下载失败: HTTP " + resp.statusCode());

        try (InputStream is = resp.body()) {
            Files.createDirectories(targetPath.getParent());
            Files.copy(is, targetPath, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public HttpResponse<InputStream> sendBaiduDownloadFollowRedirects(HttpClient client, HttpRequest initialRequest, String accessToken) throws Exception {
        HttpRequest req = initialRequest;
        URI currentUri = initialRequest.uri();
        int maxRedirects = 5;
        for (int i = 0; i <= maxRedirects; i++) {
            HttpResponse<InputStream> resp = client.send(req, HttpResponse.BodyHandlers.ofInputStream());
            int sc = resp.statusCode();
            if (sc == 200) {
                return resp;
            }
            if (!isRedirectStatus(sc)) {
                try {
                    resp.body().close();
                } catch (Exception ignored) {
                }
                return resp;
            }
            String location = resp.headers().firstValue("Location").orElse(null);
            try {
                resp.body().close();
            } catch (Exception ignored) {
            }
            if (location == null || location.isBlank()) {
                return resp;
            }
            URI nextUri = resolveRedirectUri(currentUri, location);
            String nextUrl = nextUri.toString();
            if (accessToken != null && !accessToken.isBlank() && !nextUrl.contains("access_token=")) {
                nextUrl = nextUrl + (nextUrl.contains("?") ? "&" : "?") + "access_token=" + URLEncoder.encode(accessToken, StandardCharsets.UTF_8);
                nextUri = URI.create(nextUrl);
            }
            currentUri = nextUri;
            req = HttpRequest.newBuilder()
                    .uri(nextUri)
                    .timeout(Duration.ofMinutes(30))
                    .header("User-Agent", "pan.baidu.com")
                    .header("Referer", "https://pan.baidu.com/")
                    .GET()
                    .build();
        }
        return client.send(req, HttpResponse.BodyHandlers.ofInputStream());
    }

    private boolean isRedirectStatus(int statusCode) {
        return statusCode == 301 || statusCode == 302 || statusCode == 303 || statusCode == 307 || statusCode == 308;
    }

    private URI resolveRedirectUri(URI base, String location) throws Exception {
        try {
            URI loc = URI.create(location);
            if (loc.isAbsolute()) {
                return loc;
            }
            if (base != null) {
                return base.resolve(loc);
            }
        } catch (Exception ignored) {
        }
        java.net.URL u = base != null ? base.toURL() : null;
        if (u != null) {
            return new java.net.URL(u, location).toURI();
        }
        return URI.create(location);
    }

    public void uploadBaiduSingleStep(Path localFile, String remotePath, Long uploadSpeedLimitKBps) throws Exception {
        int maxAttempts = 5;
        long backoffMs = 800;
        Exception last = null;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                doUploadBaiduSingleStep(localFile, remotePath, uploadSpeedLimitKBps);
                return;
            } catch (Exception e) {
                last = e;
                String msg = e.getMessage();
                if (attempt < maxAttempts && baiduUploadRetryPolicy.shouldRetryBaiduPcsUpload(msg)) {
                    try {
                        Thread.sleep(backoffMs);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw e;
                    }
                    backoffMs = Math.min(backoffMs * 2, 15_000);
                    continue;
                }
                throw e;
            }
        }
        if (last != null) throw last;
    }

    public void doUploadBaiduSingleStep(Path localFile, String remotePath, Long uploadSpeedLimitKBps) throws Exception {
        OAuthToken token = oAuthService.getActiveToken(StorageProvider.BAIDU_PAN)
                .orElseThrow(() -> new BusinessException("没有可用的百度网盘授权账号"));
        String uploadHost = "https://c.pcs.baidu.com";
        String url = uploadHost + "/rest/2.0/pcs/file?method=upload"
                + "&access_token=" + URLEncoder.encode(token.getAccessToken(), StandardCharsets.UTF_8)
                + "&path=" + URLEncoder.encode(remotePath, StandardCharsets.UTF_8)
                + "&ondup=overwrite";

        String boundary = "----filesync-" + System.currentTimeMillis();
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setConnectTimeout(30000);
        conn.setReadTimeout(600000);
        conn.setRequestProperty("User-Agent", "pan.baidu.com");
        conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
        conn.setChunkedStreamingMode(8 * 1024);

        String fileName = localFile.getFileName().toString();
        try (OutputStream os = conn.getOutputStream(); InputStream raw = new BufferedInputStream(Files.newInputStream(localFile), 64 * 1024)) {
            String prefix = "--" + boundary + "\r\n"
                    + "Content-Disposition: form-data; name=\"file\"; filename=\"" + fileName + "\"\r\n"
                    + "Content-Type: application/octet-stream\r\n\r\n";
            os.write(prefix.getBytes(StandardCharsets.UTF_8));

            InputStream fis = raw;
            if (uploadSpeedLimitKBps != null && uploadSpeedLimitKBps > 0) {
                fis = new RateLimitedInputStream(raw, uploadSpeedLimitKBps * 1024, null);
            }

            byte[] buf = new byte[64 * 1024];
            int len;
            while ((len = fis.read(buf)) != -1) {
                os.write(buf, 0, len);
            }
            os.write("\r\n".getBytes(StandardCharsets.UTF_8));
            String suffix = "--" + boundary + "--\r\n";
            os.write(suffix.getBytes(StandardCharsets.UTF_8));
            os.flush();
        }

        int code = conn.getResponseCode();
        if (code != 200) {
            String errBody = null;
            try (InputStream es = conn.getErrorStream()) {
                if (es != null) {
                    errBody = new String(es.readAllBytes(), StandardCharsets.UTF_8);
                }
            } catch (Exception ignored) {
            }
            if (errBody != null && !errBody.isBlank()) {
                String trimmed = errBody.trim();
                if (trimmed.length() > 800) trimmed = trimmed.substring(0, 800) + "...";
                throw new BusinessException("上传失败: HTTP " + code + "，响应: " + trimmed);
            }
            throw new BusinessException("上传失败: HTTP " + code);
        }
    }
}
