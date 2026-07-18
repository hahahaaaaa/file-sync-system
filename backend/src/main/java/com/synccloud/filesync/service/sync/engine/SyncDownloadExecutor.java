package com.synccloud.filesync.service.sync.engine;

import com.synccloud.filesync.client.Cloud115ApiClient;
import com.synccloud.filesync.dto.FileProgressDTO;
import com.synccloud.filesync.dto.SyncProgressDTO;
import com.synccloud.filesync.entity.FileMetadataCache;
import com.synccloud.filesync.entity.SyncHistory;
import com.synccloud.filesync.entity.SyncTask;
import com.synccloud.filesync.model.sync.SyncFileOperation;
import com.synccloud.filesync.model.sync.SyncRecursiveScanState;
import com.synccloud.filesync.model.sync.SyncTransferStats;
import com.synccloud.filesync.service.ConflictDetectionService;
import com.synccloud.filesync.service.ConflictResolutionService;
import com.synccloud.filesync.service.ChunkedTransferService;
import com.synccloud.filesync.service.OAuthService;
import com.synccloud.filesync.service.PauseStateService;
import com.synccloud.filesync.service.sync.SyncConcurrencyService;
import com.synccloud.filesync.service.sync.SyncFilterService;
import com.synccloud.filesync.service.sync.SyncHistoryService;
import com.synccloud.filesync.service.sync.SyncPauseResumeService;
import com.synccloud.filesync.service.sync.SyncProgressService;
import com.synccloud.filesync.service.util.SyncFileLockService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 同步下载执行器
 * 职责：并行下载、URL获取、重试、PickCode解析
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SyncDownloadExecutor {

    private final Cloud115ApiClient apiClient;
    private final OAuthService oAuthService;
    private final SyncProgressService syncProgressService;
    private final SyncHistoryService syncHistoryService;
    private final SyncFileOperationResolver fileOperationResolver;
    private final ConflictDetectionService conflictDetectionService;
    private final ConflictResolutionService conflictResolutionService;
    private final ChunkedTransferService chunkedTransferService;
    private final SyncConcurrencyService syncConcurrencyService;
    private final SyncPauseResumeService syncPauseResumeService;
    private final PauseStateService pauseStateService;
    private final SyncFilterService syncFilterService;

    public int executeParallelDownloads(SyncTask task, List<SyncFileOperation> downloadOps,
                                         SyncProgressDTO progress, SyncTransferStats stats, String localPath, String cloudPath,
                                         Set<String> whitelistFileIds, int startProcessedCount, long startTransferredBytes, long totalBytes) {
        return executeParallelDownloads(task, downloadOps, progress, stats, localPath, cloudPath,
                whitelistFileIds, startProcessedCount, startTransferredBytes, totalBytes, null);
    }

    public int executeParallelDownloads(SyncTask task, List<SyncFileOperation> downloadOps,
                                         SyncProgressDTO progress, SyncTransferStats stats, String localPath, String cloudPath,
                                         Set<String> whitelistFileIds, int startProcessedCount, long startTransferredBytes,
                                         long totalBytes, SyncRecursiveScanState scanState) {

        int downloadThreadCount = task.getDownloadThreads() != null ? task.getDownloadThreads() : 2;
        downloadThreadCount = Math.max(1, Math.min(downloadThreadCount, 10));

        log.info("开始并行下载(按需获取URL)，下载线程数: {}, 文件数: {}",
                downloadThreadCount, downloadOps.size());

        progress.setPhase("DOWNLOADING");
        progress.setFetchPhase("正在按需获取链接与下载...");
        progress.setTotalToFetch(downloadOps.size());
        progress.setFetchedDetails(0);
        progress.setFileProgresses(java.util.Collections.synchronizedList(new java.util.ArrayList<>()));
        syncProgressService.broadcastProgress(task.getId());

        java.util.concurrent.CopyOnWriteArrayList<SyncFileOperation> pendingOps =
                new java.util.concurrent.CopyOnWriteArrayList<>(downloadOps);

        BlockingQueue<SyncFileOperation> readyQueue = new ArrayBlockingQueue<>(downloadThreadCount);
        ExecutorService downloadExecutor = Executors.newFixedThreadPool(downloadThreadCount);

        AtomicInteger processedCount = new AtomicInteger(startProcessedCount);
        AtomicLong transferredBytes = new AtomicLong(startTransferredBytes);
        AtomicInteger activeDownloads = new AtomicInteger(0);
        AtomicInteger fetchedCount = new AtomicInteger(0);
        AtomicLong lastPersistTime = new AtomicLong(System.currentTimeMillis());

        Thread producerThread = new Thread(() -> {
            long lastBroadcast = 0;
            int lastBroadcastFetched = 0;
            for (SyncFileOperation op : pendingOps) {
                if (!syncConcurrencyService.isRunning(task.getId())) {
                    log.info("同步任务被用户停止，生产者停止提交新任务");
                    break;
                }
                try {
                    if (op.fileSize != 0) {
                        fetchUrlWithRetry(op, 5);
                    }
                    int fetched = fetchedCount.incrementAndGet();
                    progress.setFetchedDetails(fetched);
                    progress.setFetchPhase("已获取链接 (" + fetched + "/" + downloadOps.size() + ")");
                    readyQueue.put(op);

                    // 每获取10个链接或每2秒广播一次，减少CPU开销
                    long now = System.currentTimeMillis();
                    if (fetched - lastBroadcastFetched >= 10 || now - lastBroadcast >= 2000) {
                        syncProgressService.broadcastProgress(task.getId());
                        lastBroadcast = now;
                        lastBroadcastFetched = fetched;
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    log.info("同步任务被暂停/停止，生产者退出");
                    break;
                } catch (Exception e) {
                    if (!syncConcurrencyService.isRunning(task.getId())) {
                        log.info("同步任务被暂停/停止，生产者退出");
                        break;
                    }
                    log.error("获取下载地址失败: {}", op.fileName, e);
                    op.downloadUrl = null;
                    try { readyQueue.put(op); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); break; }
                }
            }
        }, "Download-URL-Producer-" + task.getId());
        producerThread.setDaemon(true);
        producerThread.start();

        List<CompletableFuture<Void>> futures = new ArrayList<>();

        try {
            for (int i = 0; i < downloadThreadCount; i++) {
                futures.add(CompletableFuture.runAsync(() -> {
                    syncConcurrencyService.registerTaskThread(task.getId(), Thread.currentThread());
                    try {
                    while (true) {
                        if (!syncConcurrencyService.isRunning(task.getId())) break;

                        SyncFileOperation op;
                        try {
                            op = readyQueue.poll(1, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            break;
                        }

                        if (op == null) {
                            if (!producerThread.isAlive() && readyQueue.isEmpty()) break;
                            continue;
                        }

                        Path targetPath = fileOperationResolver.resolveTargetPath(localPath, op);
                        try {
                            if (localFileMatchesRemote(task, targetPath, op)) {
                                log.info("本地文件已存在且匹配，跳过下载: {}", op.fileName);
                                if (op.fileSize > 0) {
                                    long totalTransferred = transferredBytes.addAndGet(op.fileSize);
                                    stats.updateProgress(totalTransferred, totalBytes);
                                    progress.setTransferredBytes(totalTransferred);
                                    progress.setTransferSpeed((long) stats.getSpeed());
                                    progress.setEstimatedTime(stats.getEstimatedTime());
                                }
                                pendingOps.remove(op);
                                int processed = processedCount.incrementAndGet();
                                progress.setProcessedFiles(processed);
                                syncProgressService.broadcastProgress(task.getId());
                                continue;
                            }
                        } catch (Exception e) {
                            log.warn("检查本地文件失败: {}", targetPath, e);
                        }

                        if (op.fileSize == 0) {
                            fileOperationResolver.handleZeroSizeDownload(task, op, localPath, cloudPath, progress, processedCount);
                            pendingOps.remove(op);
                            continue;
                        }

                        if (op.downloadUrl == null) {
                            syncHistoryService.recordHistory(task.getId(), SyncHistory.OperationType.DOWNLOAD,
                                    op.fileName, localPath, cloudPath, op.fileSize,
                                    SyncHistory.OperationStatus.FAILED, "无法获取下载地址", 0);
                            processedCount.incrementAndGet();
                            pendingOps.remove(op);
                            continue;
                        }

                        long startTime = System.currentTimeMillis();
                        SyncHistory.OperationStatus status = SyncHistory.OperationStatus.SUCCESS;
                        String errorMessage = null;

                        activeDownloads.incrementAndGet();
                        progress.setActiveDownloads(activeDownloads.get());
                        progress.setCurrentFile(op.fileName);

                        FileProgressDTO fileProgress = FileProgressDTO.builder()
                                .fileName(op.fileName)
                                .fileSize(op.fileSize)
                                .transferredBytes(0)
                                .percent(0)
                                .status("DOWNLOADING")
                                .build();
                        if (progress.getFileProgresses() == null) {
                            progress.setFileProgresses(java.util.Collections.synchronizedList(new java.util.ArrayList<>()));
                        }
                        progress.getFileProgresses().add(fileProgress);
                        syncProgressService.broadcastProgress(task.getId());

                        boolean interruptedForPause = false;
                        try {
                            Files.createDirectories(targetPath.getParent());

                            boolean conflictHandled = false;
                            if (syncFilterService.isCategoryFilterApplicable(task) && Files.exists(targetPath)) {
                                Files.delete(targetPath);
                            }
                            if (op.cloudFile != null && Files.exists(targetPath)) {
                                ConflictDetectionService.ConflictDetectionResult conflictResult =
                                        conflictDetectionService.detectConflict(task.getId(), targetPath, op.cloudFile);
                                if (conflictResult != null && !conflictResult.isNeedsSync()) {
                                    fileProgress.setStatus("COMPLETED");
                                    progress.getFileProgresses().remove(fileProgress);
                                    processedCount.incrementAndGet();
                                    progress.setProcessedFiles(processedCount.get());
                                    syncHistoryService.recordHistory(task.getId(), SyncHistory.OperationType.SKIP,
                                            op.fileName, localPath, cloudPath, op.fileSize,
                                            SyncHistory.OperationStatus.SKIPPED, "本地已是最新，跳过下载", 0);
                                    pendingOps.remove(op);
                                    continue;
                                }
                                if (conflictResult != null && conflictResult.isHasConflict()) {
                                    conflictDetectionService.markAsConflict(task.getId(), targetPath, conflictResult.getConflictType());
                                    SyncTask.ConflictStrategy taskStrategy = task.getConflictStrategy();
                                    ConflictResolutionService.ConflictStrategy resolutionStrategy =
                                            taskStrategy != null
                                                    ? ConflictResolutionService.ConflictStrategy.valueOf(taskStrategy.name())
                                                    : ConflictResolutionService.ConflictStrategy.AUTO_RENAME;
                                    String targetDirId = op.cloudFile.get("cid") != null ? String.valueOf(op.cloudFile.get("cid")) : "0";
                                    SyncFileLockService.markFileSyncing(targetPath.toString());
                                    ConflictResolutionService.ConflictResolutionResult resolutionResult =
                                            conflictResolutionService.resolveConflict(task.getId(), targetPath, op.cloudFile, resolutionStrategy, targetDirId);
                                    if (resolutionResult == null || !resolutionResult.isSuccess()) {
                                        throw new RuntimeException(resolutionResult != null ? resolutionResult.getErrorMessage() : "冲突处理失败");
                                    }
                                    conflictHandled = true;
                                }
                            }

                            if (!conflictHandled) {
                                SyncFileLockService.markFileSyncing(targetPath.toString());
                                downloadFileWithRetry(op, targetPath, transferredBytes, totalBytes, stats, progress, fileProgress, task.getId(), 5);
                                if (op.cloudFile != null) {
                                    String cloudFileId = op.cloudFile.get("fid") != null ? String.valueOf(op.cloudFile.get("fid")) : null;
                                    conflictDetectionService.updateMetadata(
                                            task.getId(), targetPath,
                                            cloudPath != null ? (cloudPath + "/" + op.relativePath) : null,
                                            cloudFileId, op.cloudFile, FileMetadataCache.SyncDirection.DOWNLOAD);
                                }
                            }

                        } catch (Exception e) {
                            if (isExpectedTaskInterruption(task.getId(), e)) {
                                interruptedForPause = true;
                                fileProgress.setStatus("PAUSED");
                                log.info("文件下载已暂停: {}", op.fileName);
                            } else {
                                log.error("文件下载失败: {}", op.fileName, e);
                                status = SyncHistory.OperationStatus.FAILED;
                                errorMessage = e.getMessage();
                                fileProgress.setStatus("FAILED");
                            }
                        } finally {
                            activeDownloads.decrementAndGet();
                            progress.setActiveDownloads(activeDownloads.get());
                            if (targetPath != null) {
                                final Path finalPath = targetPath;
                                CompletableFuture.delayedExecutor(5, TimeUnit.SECONDS).execute(() -> {
                                    SyncFileLockService.markFileSyncComplete(finalPath.toString());
                                });
                            }
                        }

                        final FileProgressDTO finalFileProgress = fileProgress;
                        CompletableFuture.delayedExecutor(3, TimeUnit.SECONDS).execute(() -> {
                            if (progress.getFileProgresses() != null) {
                                progress.getFileProgresses().remove(finalFileProgress);
                            }
                        });

                        if (interruptedForPause) {
                            if (Boolean.TRUE.equals(syncPauseResumeService.getPauseRequestedMap().get(task.getId()))) {
                                syncPauseResumeService.savePausedContext(
                                        task.getId(), null, pendingOps, totalBytes,
                                        processedCount.get(), transferredBytes.get(), scanState);
                            }
                            break;
                        }

                        int processed = processedCount.incrementAndGet();
                        progress.setProcessedFiles(processed);

                        long duration = System.currentTimeMillis() - startTime;
                        syncHistoryService.recordHistory(task.getId(), SyncHistory.OperationType.DOWNLOAD,
                                op.fileName, localPath, cloudPath, op.fileSize,
                                status, errorMessage, duration);

                        pendingOps.remove(op);

                        long now = System.currentTimeMillis();
                        if (now - lastPersistTime.get() > 10000 || processed % 5 == 0) {
                            syncPauseResumeService.persistPauseState(task.getId(), null, pendingOps, totalBytes,
                                    processed, transferredBytes.get(), progress, scanState);
                            lastPersistTime.set(now);
                        }
                    }
                    } finally {
                        syncConcurrencyService.unregisterTaskThread(task.getId(), Thread.currentThread());
                    }
                }, downloadExecutor));
            }

            CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();

        } catch (Exception e) {
            log.error("并行下载过程发生异常", e);
        } finally {
            downloadExecutor.shutdownNow();
            try { producerThread.interrupt(); } catch (Exception ignored) {}
        }

        return processedCount.get();
    }

    public void fetchUrlWithRetry(SyncFileOperation op, int maxRetries) throws Exception {
        Exception lastException = null;
        for (int i = 0; i < maxRetries; i++) {
            try {
                String pickCode = resolvePickCode(op);
                if (pickCode != null && !pickCode.isEmpty()) {
                    String downloadUrl = apiClient.getDownloadUrl(pickCode);
                    if (downloadUrl != null && !downloadUrl.isEmpty()) {
                        op.downloadUrl = downloadUrl;
                        return;
                    }
                }
                throw new RuntimeException("获取到的下载地址为空");
            } catch (Exception e) {
                lastException = e;
                if (i < maxRetries - 1) {
                    Thread.sleep(500 * (i + 1));
                }
            }
        }
        throw lastException != null ? lastException : new RuntimeException("重试失败");
    }

    public String resolvePickCode(SyncFileOperation op) throws Exception {
        Object pcObj = op.cloudFile.get("pc");
        if (pcObj != null) {
            String pc = String.valueOf(pcObj).trim();
            if (!pc.isEmpty() && !"null".equalsIgnoreCase(pc)) {
                return pc;
            }
        }

        Object fidObj = op.cloudFile.get("fid");
        if (fidObj != null) {
            String fid = String.valueOf(fidObj).trim();
            if (!fid.isEmpty() && !"null".equalsIgnoreCase(fid)) {
                Map<String, Object> info = apiClient.getFileInfo(fid);
                if (info != null && info.get("pick_code") != null) {
                    String pc = String.valueOf(info.get("pick_code")).trim();
                    if (!pc.isEmpty() && !"null".equalsIgnoreCase(pc)) {
                        op.cloudFile.put("pc", pc);
                        return pc;
                    }
                }
            }
        }

        return null;
    }

    public void downloadFileWithRetry(SyncFileOperation op, Path targetPath, AtomicLong transferredBytes,
                                       long totalBytes, SyncTransferStats stats, SyncProgressDTO progress,
                                       FileProgressDTO fileProgress,
                                       Long taskId, int maxRetries) throws Exception {
        Exception lastException = null;
        for (int i = 0; i < maxRetries; i++) {
            if (!syncConcurrencyService.isRunning(taskId)) throw new InterruptedException("任务已停止");

            try {
                String currentUrl = op.downloadUrl;
                if (i > 0 || currentUrl == null) {
                    String pickCode = resolvePickCode(op);
                    currentUrl = pickCode != null ? apiClient.getDownloadUrl(pickCode) : null;
                    op.downloadUrl = currentUrl;
                }

                if (currentUrl == null || currentUrl.isEmpty()) {
                    throw new RuntimeException("无法获取有效下载链接");
                }

                // 使用普通数组作为线程局部可变容器，避免 AtomicLong 的频繁竞争
                long[] lastBytes = {0};
                long[] lastUpdateTime = {System.currentTimeMillis()};
                long[] accumulatedDelta = {0};
                final long BROADCAST_INTERVAL_BYTES = 1024L * 1024L * 10L ; // 10MB
                final long BROADCAST_INTERVAL_MS = 1000; // 1秒

                boolean success = apiClient.downloadFileByUrl(currentUrl, targetPath, (bytes) -> {
                    if (!syncConcurrencyService.isRunning(taskId)) {
                        throw new RuntimeException("任务已停止");
                    }
                    long delta = bytes - lastBytes[0];
                    lastBytes[0] = bytes;
                    accumulatedDelta[0] += delta;

                    if (fileProgress != null) {
                        fileProgress.setTransferredBytes(bytes);
                        if (op.fileSize > 0) {
                            fileProgress.setPercent(Math.min(100.0, (double) bytes / op.fileSize * 100));
                        }
                    }

                    // 按文件大小(1MB)或时间(1秒)节流，减少全局 AtomicLong 竞争和广播频率
                    long now = System.currentTimeMillis();
                    if (accumulatedDelta[0] >= BROADCAST_INTERVAL_BYTES || now - lastUpdateTime[0] >= BROADCAST_INTERVAL_MS) {
                        long toAdd = accumulatedDelta[0];
                        accumulatedDelta[0] = 0;
                        lastUpdateTime[0] = now;

                        long total = transferredBytes.addAndGet(toAdd);
                        stats.updateProgress(total, totalBytes);
                        progress.setTransferSpeed((long) stats.getSpeed());
                        progress.setTransferredBytes(total);
                        progress.setEstimatedTime(stats.getEstimatedTime());
                        if (totalBytes > 0) {
                            progress.setProgressPercent((double) total / totalBytes * 100);
                        }
                        syncProgressService.broadcastProgress(taskId);
                    }
                });
                // 确保最终累积的delta被提交
                if (accumulatedDelta[0] > 0) {
                    transferredBytes.addAndGet(accumulatedDelta[0]);
                }

                if (success) {
                    if (fileProgress != null) {
                        fileProgress.setStatus("COMPLETED");
                        fileProgress.setPercent(100.0);
                        fileProgress.setTransferredBytes(op.fileSize);
                    }
                    return;
                }
                if (!syncConcurrencyService.isRunning(taskId)) {
                    throw new InterruptedException("任务已停止");
                }
                throw new RuntimeException("下载返回失败");

            } catch (Exception e) {
                if (isExpectedTaskInterruption(taskId, e)) {
                    throw new InterruptedException("任务已停止");
                }
                lastException = e;
                if (i < maxRetries - 1) {
                    log.warn("文件下载失败，准备重试 ({}/{}): {}", i + 1, maxRetries, op.fileName);
                    Thread.sleep(1000 * (i + 1));
                    try { Files.deleteIfExists(targetPath); } catch (IOException ignore) {}
                }
            }
        }
        throw lastException != null ? lastException : new RuntimeException("重试失败");
    }

    private boolean localFileMatchesRemote(SyncTask task, Path targetPath, SyncFileOperation op) {
        if (!Files.exists(targetPath)) {
            return false;
        }
        try {
            if (Files.size(targetPath) != op.fileSize) {
                return false;
            }
            if (!Boolean.TRUE.equals(task.getHashCompareEnabled())) {
                return true;
            }
            String cloudSha1 = op.cloudFile != null && op.cloudFile.get("sha1") != null
                    ? String.valueOf(op.cloudFile.get("sha1")).trim()
                    : null;
            if (cloudSha1 == null || cloudSha1.isBlank() || "null".equalsIgnoreCase(cloudSha1)) {
                return false;
            }
            String localSha1 = chunkedTransferService.calculateSHA1Streaming(targetPath);
            return cloudSha1.equalsIgnoreCase(localSha1);
        } catch (Exception e) {
            log.warn("检查本地文件失败: {}", targetPath, e);
            return false;
        }
    }

    private boolean isExpectedTaskInterruption(Long taskId, Throwable e) {
        if (!syncConcurrencyService.isRunning(taskId)) {
            return true;
        }
        Throwable current = e;
        while (current != null) {
            if (current instanceof InterruptedException) {
                Thread.currentThread().interrupt();
                return true;
            }
            String message = current.getMessage();
            if (message != null && (message.contains("任务已停止") || message.contains("下载被中断"))) {
                return true;
            }
            current = current.getCause();
        }
        return Thread.currentThread().isInterrupted();
    }
}
