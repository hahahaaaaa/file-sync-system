package com.synccloud.filesync.service.filewatch;

import com.synccloud.filesync.client.BaiduPanApiClient;
import com.synccloud.filesync.config.BaiduPanProperties;
import com.synccloud.filesync.entity.SyncHistory;
import com.synccloud.filesync.entity.SyncTask;
import com.synccloud.filesync.repository.SyncHistoryRepository;
import com.synccloud.filesync.service.BaiduPanUploadService;
import com.synccloud.filesync.service.NetworkStatusService;
import com.synccloud.filesync.service.OAuthService;
import com.synccloud.filesync.storage.StorageProvider;
import com.synccloud.filesync.util.RateLimitedInputStream;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.io.BufferedInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 百度网盘文件监控处理器
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FileWatchBaiduHandler implements FileWatchHandler {

    private final BaiduPanApiClient baiduPanApiClient;
    private final BaiduPanProperties baiduPanProperties;
    private final ObjectMapper objectMapper;
    private final NetworkStatusService networkStatusService;
    private final SyncHistoryRepository syncHistoryRepository;
    private final BaiduPanUploadService baiduPanUploadService;
    private final OAuthService oAuthService;

    private final Map<String, BaiduRetryItem> baiduUploadRetryQueue = new ConcurrentHashMap<>();
    private ScheduledExecutorService scheduler;
    private final AtomicBoolean running = new AtomicBoolean(false);

    @PostConstruct
    public void init() {
        running.set(true);
        scheduler = Executors.newSingleThreadScheduledExecutor();
        scheduler.scheduleWithFixedDelay(this::processBaiduUploadRetryQueue, 5, 3, TimeUnit.SECONDS);
    }

    @PreDestroy
    public void shutdown() {
        running.set(false);
        if (scheduler != null) {
            scheduler.shutdown();
        }
    }

    @Override
    public boolean supports(SyncTask task) {
        Long cloudAccountId = task.getCloudAccountId();
        String type = task.getCloudAccountType();
        if (type == null || type.isBlank()) {
            if (cloudAccountId == null) type = "CLOUD115";
            else if (Long.valueOf(-1L).equals(cloudAccountId)) type = "BAIDU_PAN";
            else type = "OBJECT_STORAGE";
        }
        return "BAIDU_PAN".equalsIgnoreCase(type);
    }

    @Override
    public void handleChanges(SyncTask task, Path basePath, List<FileWatchProcessableChange> changes) {
        String baiduBasePath = applyBaiduAppsPrefix(normalizeBaiduPath(task.getCloudPath()));
        Set<String> baiduCreatedDirs = new HashSet<>();

        for (FileWatchProcessableChange change : changes) {
            try {
                Path filePath = change.filePath;
                String relativePath = basePath.relativize(filePath).toString().replace("\\", "/");

                if (change.renameFrom != null) {
                    log.info("实时同步 - 百度网盘文件重命名: {} -> {} (任务: {})",
                            change.renameFrom.getFileName(), filePath.getFileName(), task.getTaskName());
                    handleBaiduRename(task, baiduBasePath, basePath, change.renameFrom, filePath, baiduCreatedDirs);
                    continue;
                }

                if (change.kind == java.nio.file.StandardWatchEventKinds.ENTRY_DELETE) {
                    if (task.isDeleteSyncEnabled() && !task.isKeepCloudOnLocalDelete()) {
                        handleBaiduDelete(task, baiduBasePath, relativePath);
                    }
                } else {
                    if (Files.exists(filePath)) {
                        handleBaiduUpload(task, baiduBasePath, filePath, relativePath, task.getUploadSpeedLimit(), baiduCreatedDirs);
                    }
                }
            } catch (Exception e) {
                log.error("处理百度网盘文件变化失败: {}", change.filePath, e);
            }
        }
    }

    private void handleBaiduDelete(SyncTask task, String basePath, String relativePath) throws Exception {
        if (task == null) return;
        if (!networkStatusService.isOnline()) {
            log.info("网络离线，跳过百度网盘删除: {}", relativePath);
            return;
        }
        String remotePath = joinBaiduPath(basePath, relativePath);
        Map<String, String> query = new LinkedHashMap<>();
        query.put("opera", "delete");
        Map<String, String> form = new LinkedHashMap<>();
        form.put("async", "1");
        form.put("filelist", objectMapper.writeValueAsString(List.of(remotePath)));
        baiduPanApiClient.xpanFilePost("filemanager", query, form);
        syncHistoryRepository.save(SyncHistory.builder()
                .syncTaskId(task.getId())
                .provider(StorageProvider.BAIDU_PAN)
                .cloudAccountId(-1L)
                .operationType(SyncHistory.OperationType.DELETE_CLOUD)
                .fileName(Paths.get(relativePath).getFileName().toString())
                .localPath(Paths.get(task.getLocalPath(), relativePath).toString())
                .cloudPath(remotePath)
                .fileSize(null)
                .status(SyncHistory.OperationStatus.SUCCESS)
                .errorMessage(null)
                .build());
        log.info("实时同步 - 百度网盘删除完成: {}", relativePath);
    }

    private void handleBaiduRename(SyncTask task, String basePath, Path localBasePath, Path oldPath, Path newPath, Set<String> createdDirs) throws Exception {
        if (task == null) return;
        if (!networkStatusService.isOnline()) {
            log.info("网络离线，跳过百度网盘重命名: {} -> {}", oldPath.getFileName(), newPath.getFileName());
            return;
        }
        String oldRelative = localBasePath.relativize(oldPath).toString().replace("\\", "/");
        String newRelative = localBasePath.relativize(newPath).toString().replace("\\", "/");
        String srcPath = joinBaiduPath(basePath, oldRelative);
        String destPath = joinBaiduPath(basePath, newRelative);

        Long baiduAccountDbId = task.getCloudAccountId();
        if (baiduAccountDbId != null && baiduAccountDbId <= 0) baiduAccountDbId = null;
        ensureBaiduDirectories(destPath, createdDirs, baiduAccountDbId);

        Map<String, String> query = new LinkedHashMap<>();
        query.put("opera", "rename");
        Map<String, String> form = new LinkedHashMap<>();
        form.put("async", "1");
        form.put("ondup", "overwrite");
        form.put("filelist", objectMapper.writeValueAsString(List.of(Map.of("path", srcPath, "newname", destPath))));
        baiduPanApiClient.xpanFilePost("filemanager", query, form, baiduAccountDbId);

        syncHistoryRepository.save(SyncHistory.builder()
                .syncTaskId(task.getId())
                .provider(StorageProvider.BAIDU_PAN)
                .cloudAccountId(-1L)
                .operationType(SyncHistory.OperationType.RENAME)
                .fileName(newPath.getFileName().toString())
                .localPath(newPath.toString())
                .cloudPath(destPath)
                .fileSize(null)
                .status(SyncHistory.OperationStatus.SUCCESS)
                .errorMessage("oldPath=" + srcPath)
                .build());
        log.info("实时同步 - 百度网盘重命名完成: {} -> {}", oldRelative, newRelative);
    }

    private void handleBaiduUpload(SyncTask task, String basePath, Path filePath, String relativePath, Long uploadSpeedLimitKBps, Set<String> createdDirs) throws Exception {
        if (task == null) return;
        if (!networkStatusService.isOnline()) {
            log.info("网络离线，跳过百度网盘上传: {}", relativePath);
            return;
        }
        Long baiduAccountDbId = task.getCloudAccountId();
        if (baiduAccountDbId != null && baiduAccountDbId <= 0) baiduAccountDbId = null;
        String remotePath = joinBaiduPath(basePath, relativePath);
        long start = System.currentTimeMillis();
        try {
            ensureBaiduDirectories(remotePath, createdDirs, baiduAccountDbId);
            baiduPanUploadService.upload(filePath, remotePath, uploadSpeedLimitKBps, baiduAccountDbId);
            syncHistoryRepository.save(SyncHistory.builder()
                    .syncTaskId(task.getId())
                    .provider(StorageProvider.BAIDU_PAN)
                    .cloudAccountId(-1L)
                    .operationType(SyncHistory.OperationType.UPLOAD)
                    .fileName(filePath.getFileName().toString())
                    .localPath(filePath.toString())
                    .cloudPath(remotePath)
                    .fileSize(Files.size(filePath))
                    .status(SyncHistory.OperationStatus.SUCCESS)
                    .errorMessage(null)
                    .durationMs(System.currentTimeMillis() - start)
                    .build());
            log.info("实时同步 - 百度网盘上传完成: {}", relativePath);
        } catch (Exception e) {
            if (e instanceof java.nio.file.NoSuchFileException) {
                log.info("文件已不存在，跳过百度网盘上传: {}", relativePath);
                return;
            }
            String msg = e.getMessage();
            if (shouldRetryBaiduPcsUpload(msg)) {
                enqueueBaiduUploadRetry(task, basePath, filePath, relativePath, uploadSpeedLimitKBps, msg);
                return;
            }
            Long size = null;
            try {
                size = Files.exists(filePath) ? Files.size(filePath) : null;
            } catch (Exception ignored) {
            }
            syncHistoryRepository.save(SyncHistory.builder()
                    .syncTaskId(task.getId())
                    .provider(StorageProvider.BAIDU_PAN)
                    .cloudAccountId(-1L)
                    .operationType(SyncHistory.OperationType.UPLOAD)
                    .fileName(filePath.getFileName().toString())
                    .localPath(filePath.toString())
                    .cloudPath(remotePath)
                    .fileSize(size)
                    .status(SyncHistory.OperationStatus.FAILED)
                    .errorMessage(e.getMessage())
                    .durationMs(System.currentTimeMillis() - start)
                    .build());
            throw e;
        }
    }

    private void uploadBaiduSingleStep(Path localFile, String remotePath, Long uploadSpeedLimitKBps) throws Exception {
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
                if (attempt < maxAttempts && shouldRetryBaiduPcsUpload(msg)) {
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

    private void doUploadBaiduSingleStep(Path localFile, String remotePath, Long uploadSpeedLimitKBps) throws Exception {
        var token = oAuthService.getActiveToken(StorageProvider.BAIDU_PAN)
                .orElseThrow(() -> new RuntimeException("没有可用的百度网盘授权账号"));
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
                throw new RuntimeException("百度网盘上传失败: HTTP " + code + "，响应: " + trimmed);
            }
            throw new RuntimeException("百度网盘上传失败: HTTP " + code);
        }
    }

    private boolean shouldRetryBaiduPcsUpload(String message) {
        if (message == null || message.isBlank()) return false;
        if (message.contains("HTTP 503")) return true;
        if (message.contains("HTTP 429")) return true;
        if (message.contains("\"error_code\":31212")) return true;
        if (message.contains("service unavilable")) return true;
        return false;
    }

    private void enqueueBaiduUploadRetry(SyncTask task, String basePath, Path localFile, String relativePath, Long uploadSpeedLimitKBps, String lastError) {
        if (task == null || task.getId() == null) return;
        String remotePath = joinBaiduPath(basePath, relativePath);
        String key = task.getId() + ":" + remotePath;
        BaiduRetryItem existing = baiduUploadRetryQueue.get(key);
        if (existing != null) return;
        long delayMs = 30_000;
        Long baiduAccountDbId = task.getCloudAccountId();
        if (baiduAccountDbId != null && baiduAccountDbId <= 0) baiduAccountDbId = null;
        BaiduRetryItem item = new BaiduRetryItem(task.getId(), task.getTaskName(), localFile, remotePath, uploadSpeedLimitKBps, baiduAccountDbId, 0, System.currentTimeMillis() + delayMs, delayMs);
        baiduUploadRetryQueue.put(key, item);
        syncHistoryRepository.save(SyncHistory.builder()
                .syncTaskId(task.getId())
                .provider(StorageProvider.BAIDU_PAN)
                .cloudAccountId(-1L)
                .operationType(SyncHistory.OperationType.UPLOAD)
                .fileName(localFile.getFileName().toString())
                .localPath(localFile.toString())
                .cloudPath(remotePath)
                .fileSize(null)
                .status(SyncHistory.OperationStatus.SKIPPED)
                .errorMessage("服务不可用，已加入重试队列: " + lastError)
                .durationMs(0L)
                .build());
        log.warn("实时同步 - 百度网盘上传失败将重试: taskId={}, file={}, remote={}, nextIn={}ms", task.getId(), localFile.getFileName(), remotePath, delayMs);
    }

    private void processBaiduUploadRetryQueue() {
        if (!running.get()) return;
        if (baiduUploadRetryQueue.isEmpty()) return;
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<String, BaiduRetryItem>> it = baiduUploadRetryQueue.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, BaiduRetryItem> e = it.next();
            BaiduRetryItem item = e.getValue();
            if (item == null) {
                it.remove();
                continue;
            }
            if (now < item.nextAttemptAtMs) continue;

            if (!Files.exists(item.localFile)) {
                it.remove();
                syncHistoryRepository.save(SyncHistory.builder()
                        .syncTaskId(item.taskId)
                        .provider(StorageProvider.BAIDU_PAN)
                        .cloudAccountId(-1L)
                        .operationType(SyncHistory.OperationType.UPLOAD)
                        .fileName(item.localFile.getFileName().toString())
                        .localPath(item.localFile.toString())
                        .cloudPath(item.remotePath)
                        .status(SyncHistory.OperationStatus.SKIPPED)
                        .errorMessage("文件已不存在，取消重试")
                        .durationMs(0L)
                        .build());
                continue;
            }

            long start = System.currentTimeMillis();
            try {
                ensureBaiduDirectories(item.remotePath, null, item.baiduAccountDbId);
                baiduPanUploadService.upload(item.localFile, item.remotePath, item.uploadSpeedLimitKBps, item.baiduAccountDbId);
                it.remove();
                syncHistoryRepository.save(SyncHistory.builder()
                        .syncTaskId(item.taskId)
                        .provider(StorageProvider.BAIDU_PAN)
                        .cloudAccountId(-1L)
                        .operationType(SyncHistory.OperationType.UPLOAD)
                        .fileName(item.localFile.getFileName().toString())
                        .localPath(item.localFile.toString())
                        .cloudPath(item.remotePath)
                        .fileSize(Files.size(item.localFile))
                        .status(SyncHistory.OperationStatus.SUCCESS)
                        .errorMessage("重试成功")
                        .durationMs(System.currentTimeMillis() - start)
                        .build());
                log.info("实时同步 - 百度网盘上传重试成功: taskId={}, file={}", item.taskId, item.localFile.getFileName());
            } catch (Exception ex) {
                item.attempt++;
                String msg = ex.getMessage();
                if (item.attempt >= 12 || !shouldRetryBaiduPcsUpload(msg)) {
                    it.remove();
                    syncHistoryRepository.save(SyncHistory.builder()
                            .syncTaskId(item.taskId)
                            .provider(StorageProvider.BAIDU_PAN)
                            .cloudAccountId(-1L)
                            .operationType(SyncHistory.OperationType.UPLOAD)
                            .fileName(item.localFile.getFileName().toString())
                            .localPath(item.localFile.toString())
                            .cloudPath(item.remotePath)
                            .status(SyncHistory.OperationStatus.FAILED)
                            .errorMessage("重试失败: " + msg)
                            .durationMs(System.currentTimeMillis() - start)
                            .build());
                    log.error("实时同步 - 百度网盘上传重试最终失败: taskId={}, file={}, msg={}", item.taskId, item.localFile.getFileName(), msg);
                } else {
                    item.backoffMs = Math.min(item.backoffMs * 2, 10 * 60_000L);
                    item.nextAttemptAtMs = System.currentTimeMillis() + item.backoffMs;
                    log.warn("实时同步 - 百度网盘上传重试失败将继续: taskId={}, file={}, attempt={}, nextIn={}ms, msg={}",
                            item.taskId, item.localFile.getFileName(), item.attempt, item.backoffMs, msg);
                }
            }
        }
    }

    private static class BaiduRetryItem {
        final Long taskId;
        final String taskName;
        final Path localFile;
        final String remotePath;
        final Long uploadSpeedLimitKBps;
        final Long baiduAccountDbId;
        int attempt;
        long nextAttemptAtMs;
        long backoffMs;

        private BaiduRetryItem(Long taskId, String taskName, Path localFile, String remotePath, Long uploadSpeedLimitKBps, Long baiduAccountDbId, int attempt, long nextAttemptAtMs, long backoffMs) {
            this.taskId = taskId;
            this.taskName = taskName;
            this.localFile = localFile;
            this.remotePath = remotePath;
            this.uploadSpeedLimitKBps = uploadSpeedLimitKBps;
            this.baiduAccountDbId = baiduAccountDbId;
            this.attempt = attempt;
            this.nextAttemptAtMs = nextAttemptAtMs;
            this.backoffMs = backoffMs;
        }
    }

    private void ensureBaiduDirectories(String remoteFilePath, Set<String> createdDirs, Long baiduAccountDbId) {
        if (remoteFilePath == null) return;
        String path = remoteFilePath;
        int idx = path.lastIndexOf('/');
        if (idx <= 0) return;
        String dir = path.substring(0, idx);
        String[] parts = dir.split("/");
        StringBuilder cur = new StringBuilder();
        for (String p : parts) {
            if (p == null || p.isBlank()) continue;
            cur.append("/").append(p);
            String d = cur.toString();
            if (createdDirs != null && createdDirs.contains(d)) continue;
            try {
                Map<String, String> form = new LinkedHashMap<>();
                form.put("path", d);
                form.put("isdir", "1");
                form.put("rtype", "0");
                baiduPanApiClient.xpanFilePost("create", null, form, baiduAccountDbId);
            } catch (Exception ignored) {
            }
            if (createdDirs != null) createdDirs.add(d);
        }
    }

    private String normalizeBaiduPath(String path) {
        if (path == null || path.isBlank()) return "/";
        String p = path.trim();
        if (!p.startsWith("/")) p = "/" + p;
        if (p.length() > 1 && p.endsWith("/")) p = p.substring(0, p.length() - 1);
        return p;
    }

    private String joinBaiduPath(String base, String relative) {
        String b = normalizeBaiduPath(base);
        String r = relative != null ? relative.replace('\\', '/') : "";
        while (r.startsWith("/")) r = r.substring(1);
        if (r.isBlank()) return b;
        return (b.endsWith("/") ? b : b + "/") + r;
    }

    private String applyBaiduAppsPrefix(String basePath) {
        String appName = baiduPanProperties != null ? baiduPanProperties.getAppName() : null;
        if (appName == null || appName.isBlank()) return basePath;
        String b = normalizeBaiduPath(basePath);
        String prefix = "/apps/" + appName.trim();
        if ("/".equals(b)) return prefix;
        if (b.startsWith("/apps/")) return b;
        return prefix + b;
    }
}
