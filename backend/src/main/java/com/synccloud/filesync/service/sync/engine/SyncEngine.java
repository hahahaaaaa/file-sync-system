package com.synccloud.filesync.service.sync.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.synccloud.filesync.client.BaiduPanApiClient;
import com.synccloud.filesync.client.Cloud115ApiClient;
import com.synccloud.filesync.dto.SyncProgressDTO;
import com.synccloud.filesync.entity.CloudAccount;
import com.synccloud.filesync.entity.FileFilterList;
import com.synccloud.filesync.entity.FileMetadataCache;
import com.synccloud.filesync.entity.OAuthToken;
import com.synccloud.filesync.entity.SyncHistory;
import com.synccloud.filesync.entity.SyncTask;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.model.sync.SyncFileOperation;
import com.synccloud.filesync.model.sync.SyncPausedContext;
import com.synccloud.filesync.model.sync.SyncRecursiveScanState;
import com.synccloud.filesync.model.sync.SyncScanDirectoryCursor;
import com.synccloud.filesync.model.sync.SyncTransferStats;
import com.synccloud.filesync.repository.SyncTaskRepository;
import com.synccloud.filesync.service.ChunkedTransferService;
import com.synccloud.filesync.service.CloudAccountService;
import com.synccloud.filesync.service.ConflictDetectionService;
import com.synccloud.filesync.service.DirectoryCacheService;
import com.synccloud.filesync.service.DirectoryTreeCacheService;
import com.synccloud.filesync.service.OAuthService;
import com.synccloud.filesync.service.cloud.baidu.BaiduPathUtils;
import com.synccloud.filesync.service.cloud.objectstorage.ObjectStoragePathUtils;
import com.synccloud.filesync.service.sync.SyncBlacklistService;
import com.synccloud.filesync.service.sync.SyncConcurrencyService;
import com.synccloud.filesync.service.sync.SyncFilterService;
import com.synccloud.filesync.service.sync.SyncHistoryService;
import com.synccloud.filesync.service.sync.SyncPauseResumeService;
import com.synccloud.filesync.service.sync.SyncProgressService;
import com.synccloud.filesync.service.util.SyncFileLockService;
import com.synccloud.filesync.storage.StorageClientFactory;
import com.synccloud.filesync.storage.StorageListResult;
import com.synccloud.filesync.storage.StorageObject;
import com.synccloud.filesync.storage.StorageObjectType;
import com.synccloud.filesync.storage.StorageProvider;
import com.synccloud.filesync.storage.StorageProviderClient;
import com.synccloud.filesync.util.SpecificFilesMatcher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 115网盘同步引擎
 * 负责：上传、下载、双向同步、递归同步、文件夹打包同步
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SyncEngine {

    private static final int RECURSIVE_SCAN_PAGE_SIZE = 1150;

    private final Cloud115ApiClient apiClient;
    private final OAuthService oAuthService;
    private final DirectoryCacheService directoryCacheService;
    private final DirectoryTreeCacheService treeCacheService;
    private final SyncProgressService syncProgressService;
    private final SyncHistoryService syncHistoryService;
    private final SyncFilterService syncFilterService;
    private final SyncFileOperationResolver fileOperationResolver;
    private final SyncDownloadExecutor downloadExecutor;
    private final ChunkedTransferService chunkedTransferService;
    private final ConflictDetectionService conflictDetectionService;
    private final SyncConcurrencyService syncConcurrencyService;
    private final SyncPauseResumeService syncPauseResumeService;
    private final SyncBlacklistService syncBlacklistService;
    private final SyncTaskRepository taskRepository;

    // Extra dependencies for multi-provider utility methods (getFolderFiles)
    private final BaiduPanApiClient baiduPanApiClient;
    private final CloudAccountService cloudAccountService;
    private final StorageClientFactory storageClientFactory;
    private final ObjectStoragePathUtils objectStoragePathUtils;
    private final BaiduPathUtils baiduPathUtils;

    private final Map<Long, SyncTransferStats> transferStatsMap = new ConcurrentHashMap<>();

    /**
     * 执行同步逻辑（115网盘）
     */
    public void executeSync(SyncTask task, SyncProgressDTO progress) throws Exception {
        String localPath = task.getLocalPath();
        String cloudPath = task.getCloudPath();

        if (task.getCloudAccountId() != null && task.getCloudAccountId() > 0) {
            OAuthToken selected = oAuthService.getTokenByDbId(task.getCloudAccountId())
                    .orElseThrow(() -> new BusinessException("指定的115账号不存在: " + task.getCloudAccountId()));
            if (selected.getProvider() != StorageProvider.CLOUD115) {
                throw new BusinessException("指定的账号不是115网盘账号: " + task.getCloudAccountId());
            }
            oAuthService.setActiveAccount(StorageProvider.CLOUD115, selected.getAccountId());
        }

        SyncTransferStats stats = new SyncTransferStats();
        transferStatsMap.put(task.getId(), stats);

        String cloudDirectoryId = directoryCacheService.getDirectoryId(cloudPath);
        if (cloudDirectoryId == null) {
            throw new RuntimeException("找不到云端目录: " + cloudPath);
        }

        SyncTask.DownloadMode downloadMode = task.getDownloadMode() != null
                ? task.getDownloadMode() : SyncTask.DownloadMode.RECURSIVE_FILES;

        if (syncFilterService.isCategoryFilterApplicable(task) && downloadMode == SyncTask.DownloadMode.FOLDER_PACK) {
            log.warn("分类筛选与文件夹打包下载模式互斥，自动降级为递归文件下载：任务={}", task.getTaskName());
            downloadMode = SyncTask.DownloadMode.RECURSIVE_FILES;
        }

        log.info("同步任务下载方式: {}", downloadMode);

        if (task.getSyncDirection() == SyncTask.SyncDirection.UPLOAD_ONLY) {
            executeSyncWithFileList(task, progress, stats, localPath, cloudPath, cloudDirectoryId);
            return;
        }

        if (downloadMode == SyncTask.DownloadMode.FOLDER_PACK) {
            if (task.getSyncDirection() == SyncTask.SyncDirection.DOWNLOAD_ONLY) {
                executeDirectFolderDownload(task, progress, stats, localPath, cloudDirectoryId);
            } else {
                executeBidirectionalSyncFolderPack(task, progress, stats, localPath, cloudPath, cloudDirectoryId);
            }
        } else {
            if (task.getSyncDirection() == SyncTask.SyncDirection.DOWNLOAD_ONLY) {
                executeRecursiveDownload(task, progress, stats, localPath, cloudPath, cloudDirectoryId);
            } else {
                executeBidirectionalSyncRecursive(task, progress, stats, localPath, cloudPath, cloudDirectoryId);
            }
        }
    }

    /**
     * 递归下载文件方式（仅下载模式）
     */
    public void executeRecursiveDownload(SyncTask task, SyncProgressDTO progress, SyncTransferStats stats,
                                          String localPath, String cloudPath, String cloudDirectoryId) throws Exception {
        log.info("使用递归方式下载文件: {}", cloudDirectoryId);

        SyncPausedContext initialPausedCtx = syncPauseResumeService.getPausedContextMap().get(task.getId());
        if (!syncFilterService.isCategoryFilterApplicable(task)
                && (initialPausedCtx == null || initialPausedCtx.scanState != null)) {
            executeStreamingRecursiveDownload(task, progress, stats, localPath, cloudPath, cloudDirectoryId, initialPausedCtx);
            return;
        }

        List<SyncFileOperation> downloadOps = new ArrayList<>();
        long totalBytes = 0;
        int processedCount = 0;
        long transferredBytes = 0;
        List<Map<String, Object>> targetFilesForRotation = null;

        SyncPausedContext pausedCtx = syncPauseResumeService.getPausedContextMap().get(task.getId());
        if (pausedCtx != null) {
            log.info("恢复暂停的任务上下文 (仅下载模式)");
            downloadOps = pausedCtx.downloadOps != null ? new ArrayList<>(pausedCtx.downloadOps) : new ArrayList<>();
            totalBytes = pausedCtx.totalBytes;
            transferredBytes = pausedCtx.transferredBytes;
            processedCount = pausedCtx.processedCount;

            progress.setTotalFiles(downloadOps.size() + processedCount);
            stats.setTotalBytes(totalBytes);
            progress.setTotalBytes(totalBytes);
            progress.setTransferredBytes(transferredBytes);
        } else {
            progress.setPhase("SCANNING");
            syncProgressService.broadcastProgress(task.getId());

            if (syncFilterService.isCategoryFilterApplicable(task)) {
                targetFilesForRotation = resolveTargetCloudFiles(task, cloudDirectoryId);
                Map<String, Path> localFiles = syncFilterService.scanLocalFilesWithPath(localPath, task);

                for (Map<String, Object> cloudFile : targetFilesForRotation) {
                    String fileName = (String) cloudFile.get("fn");
                    Long fileSize = (Long) cloudFile.get("fs");
                    if (needsDownloadForLocalFile(localFiles, fileName, fileSize, cloudFile, hashCompareEnabled(task))) {
                        totalBytes += fileSize != null ? fileSize : 0;
                        downloadOps.add(new SyncFileOperation("DOWNLOAD", fileName, fileName, null, cloudFile, fileSize != null ? fileSize : 0));
                    }
                }

                progress.setTotalFiles(downloadOps.size());
                stats.setTotalBytes(totalBytes);
                progress.setTotalBytes(totalBytes);
                progress.setTransferredBytes(0);
                syncProgressService.broadcastProgress(task.getId());
            } else {
                Map<String, Path> localFiles = syncFilterService.scanLocalFilesWithPath(localPath, task);

                List<Map<String, Object>> cloudFiles = apiClient.getAllFilesByDirectory(cloudDirectoryId, 1150);

                Set<String> blacklistFileIds = syncBlacklistService.getBlacklist().stream()
                        .map(FileFilterList::getFileId)
                        .collect(Collectors.toSet());

                Set<String> allowedExtensions = syncFilterService.buildAllowedExtensions(task);
                Set<String> excludedExtensions = syncFilterService.buildExcludedExtensions(task);
                Set<String> specificRules = SpecificFilesMatcher.parseRules(task.getSpecificFiles());
                Long maxBytes = task.getMaxFileSize() != null ? task.getMaxFileSize() * 1024 * 1024 : null;
                Long minBytes = task.getMinFileSize() != null ? task.getMinFileSize() * 1024 : null;

                for (Map<String, Object> cloudFile : cloudFiles) {
                    String fileId = (String) cloudFile.get("fid");
                    String fileName = (String) cloudFile.get("fn");
                    String relativePath = (String) cloudFile.get("relativePath");
                    String fullRelativePath = (relativePath != null && !relativePath.isEmpty())
                            ? relativePath + "/" + fileName : fileName;
                    Long fileSize = (Long) cloudFile.get("fs");
                    if (!syncFilterService.shouldIncludeRelativeFile(fullRelativePath, fileSize, allowedExtensions, excludedExtensions, specificRules, minBytes, maxBytes)) continue;

                    if (!blacklistFileIds.contains(fileId)
                            && needsDownloadForLocalFile(localFiles, fullRelativePath, fileSize, cloudFile, hashCompareEnabled(task))) {
                        totalBytes += fileSize != null ? fileSize : 0;
                        downloadOps.add(new SyncFileOperation("DOWNLOAD", fileName, fullRelativePath, null, cloudFile, fileSize != null ? fileSize : 0));
                    }
                }

                progress.setTotalFiles(downloadOps.size());
                stats.setTotalBytes(totalBytes);
                progress.setTotalBytes(totalBytes);
                progress.setTransferredBytes(0);
                syncProgressService.broadcastProgress(task.getId());
            }
        }

        if (!downloadOps.isEmpty()) {
            progress.setPhase("DOWNLOADING");
            progress.setDownloadThreads(task.getDownloadThreads() != null ? task.getDownloadThreads() : 3);
            syncProgressService.broadcastProgress(task.getId());

            int newProcessed = downloadExecutor.executeParallelDownloads(task, downloadOps, progress, stats, localPath, cloudPath,
                    null, processedCount, transferredBytes, totalBytes);

            if (Boolean.TRUE.equals(syncPauseResumeService.getPauseRequestedMap().get(task.getId()))) {
                return;
            }
            processedCount = newProcessed;
        }

        if (syncFilterService.isCategoryFilterApplicable(task)) {
            if (targetFilesForRotation == null) {
                targetFilesForRotation = resolveTargetCloudFiles(task, cloudDirectoryId);
            }
            deleteLocalFilesForRotation(task, localPath, targetFilesForRotation, progress);
        }

        if (syncConcurrencyService.isRunning(task.getId())) {
            progress.setProgressPercent(100);
            progress.setStatus("COMPLETED");
        } else {
            SyncTask.TaskStatus ts = taskRepository.findById(task.getId()).map(SyncTask::getStatus).orElse(null);
            progress.setStatus(ts == SyncTask.TaskStatus.CANCELLED ? "CANCELLED" : "PAUSED");
        }
        syncProgressService.broadcastProgress(task.getId());

        transferStatsMap.remove(task.getId());
    }

    /**
     * 双向同步 - 递归下载文件方式
     */
    public void executeBidirectionalSyncRecursive(SyncTask task, SyncProgressDTO progress, SyncTransferStats stats,
                                                   String localPath, String cloudPath, String cloudDirectoryId) throws Exception {
        log.info("双向同步模式 - 递归下载文件方式");

        SyncPausedContext initialPausedCtx = syncPauseResumeService.getPausedContextMap().get(task.getId());
        if (!syncFilterService.isCategoryFilterApplicable(task)
                && (initialPausedCtx == null || initialPausedCtx.scanState != null)) {
            executeStreamingBidirectionalSyncRecursive(task, progress, stats, localPath, cloudPath, cloudDirectoryId, initialPausedCtx);
            return;
        }

        List<SyncFileOperation> uploadOps = new ArrayList<>();
        List<SyncFileOperation> downloadOps = new ArrayList<>();
        long totalBytes = 0;
        long transferredBytes = 0;
        int processedCount = 0;

        SyncPausedContext pausedCtx = syncPauseResumeService.getPausedContextMap().get(task.getId());
        if (pausedCtx != null) {
            log.info("恢复暂停的任务上下文");
            uploadOps = pausedCtx.uploadOps != null ? new ArrayList<>(pausedCtx.uploadOps) : new ArrayList<>();
            downloadOps = pausedCtx.downloadOps != null ? new ArrayList<>(pausedCtx.downloadOps) : new ArrayList<>();
            totalBytes = pausedCtx.totalBytes;
            transferredBytes = pausedCtx.transferredBytes;
            processedCount = pausedCtx.processedCount;

            progress.setTotalFiles(uploadOps.size() + downloadOps.size() + processedCount);
            stats.setTotalBytes(totalBytes);
            progress.setTotalBytes(totalBytes);
            progress.setTransferredBytes(transferredBytes);
        } else {
            progress.setPhase("SCANNING");
            syncProgressService.broadcastProgress(task.getId());

            Map<String, Path> localFiles = syncFilterService.scanLocalFilesWithPath(localPath, task);

            if (syncFilterService.isCategoryFilterApplicable(task)) {
                List<Map<String, Object>> targetFiles = resolveTargetCloudFiles(task, cloudDirectoryId);

                for (Map<String, Object> cloudFile : targetFiles) {
                    String fileName = (String) cloudFile.get("fn");
                    Long fileSize = (Long) cloudFile.get("fs");
                    boolean needDownload = needsDownloadForLocalFile(
                            localFiles, fileName, fileSize, cloudFile, hashCompareEnabled(task));
                    if (needDownload) {
                        totalBytes += fileSize != null ? fileSize : 0;
                        downloadOps.add(new SyncFileOperation("DOWNLOAD", fileName, fileName, null, cloudFile, fileSize != null ? fileSize : 0));
                    }
                }

                progress.setTotalFiles(downloadOps.size());
                stats.setTotalBytes(totalBytes);
                progress.setTotalBytes(totalBytes);
                progress.setTransferredBytes(0);
                syncProgressService.broadcastProgress(task.getId());

                if (!downloadOps.isEmpty()) {
                    progress.setPhase("DOWNLOADING");
                    progress.setDownloadThreads(task.getDownloadThreads() != null ? task.getDownloadThreads() : 3);
                    syncProgressService.broadcastProgress(task.getId());

                    int newProcessed = downloadExecutor.executeParallelDownloads(task, downloadOps, progress, stats, localPath, cloudPath,
                            null, processedCount, transferredBytes, totalBytes);

                    if (Boolean.TRUE.equals(syncPauseResumeService.getPauseRequestedMap().get(task.getId()))) {
                        return;
                    }
                    processedCount = newProcessed;
                }

                deleteLocalFilesForRotation(task, localPath, targetFiles, progress);

                if (syncConcurrencyService.isRunning(task.getId())) {
                    progress.setProgressPercent(100);
                    progress.setStatus("COMPLETED");
                } else {
                    SyncTask.TaskStatus ts = taskRepository.findById(task.getId()).map(SyncTask::getStatus).orElse(null);
                    progress.setStatus(ts == SyncTask.TaskStatus.CANCELLED ? "CANCELLED" : "PAUSED");
                }
                syncProgressService.broadcastProgress(task.getId());
                transferStatsMap.remove(task.getId());
                return;
            }

            List<Map<String, Object>> cloudFiles = apiClient.getAllFilesByDirectory(cloudDirectoryId, 1150);
            Map<String, Map<String, Object>> cloudFileMap = cloudFiles.stream()
                    .collect(Collectors.toMap(f -> (String) f.get("fn"), f -> f, (a, b) -> a));

            Set<String> blacklistFileIds = syncBlacklistService.getBlacklist().stream()
                    .map(FileFilterList::getFileId)
                    .collect(Collectors.toSet());

            Set<String> allowedExtensions = syncFilterService.buildAllowedExtensions(task);
            Set<String> excludedExtensions = syncFilterService.buildExcludedExtensions(task);
            Set<String> specificRules = SpecificFilesMatcher.parseRules(task.getSpecificFiles());
            Long maxBytes = task.getMaxFileSize() != null ? task.getMaxFileSize() * 1024 * 1024 : null;
            Long minBytes = task.getMinFileSize() != null ? task.getMinFileSize() * 1024 : null;

            for (Map.Entry<String, Path> entry : localFiles.entrySet()) {
                String relativePath = entry.getKey();
                String fileName = entry.getValue().getFileName().toString();
                if (!cloudFileMap.containsKey(fileName)) {
                    try {
                        long fileSize = Files.size(entry.getValue());
                        totalBytes += fileSize;
                        uploadOps.add(new SyncFileOperation("UPLOAD", fileName, relativePath, entry.getValue(), null, fileSize));
                    } catch (IOException e) {
                        log.warn("无法获取文件大小: {}", entry.getValue());
                    }
                }
            }

            for (Map<String, Object> cloudFile : cloudFiles) {
                String fileId = (String) cloudFile.get("fid");
                String fileName = (String) cloudFile.get("fn");
                String relativePath = (String) cloudFile.get("relativePath");
                String fullRelativePath = (relativePath != null && !relativePath.isEmpty())
                        ? relativePath + "/" + fileName : fileName;

                if (blacklistFileIds.contains(fileId)) continue;
                Long fileSize = (Long) cloudFile.get("fs");
                if (!syncFilterService.shouldIncludeRelativeFile(fullRelativePath, fileSize, allowedExtensions, excludedExtensions, specificRules, minBytes, maxBytes)) continue;

                boolean needDownload = needsDownloadForLocalFile(
                        localFiles, fullRelativePath, fileSize, cloudFile, hashCompareEnabled(task));

                if (needDownload) {
                    totalBytes += fileSize != null ? fileSize : 0;
                    downloadOps.add(new SyncFileOperation("DOWNLOAD", fileName, fullRelativePath, null, cloudFile, fileSize != null ? fileSize : 0));
                }
            }

            progress.setTotalFiles(uploadOps.size() + downloadOps.size());
            stats.setTotalBytes(totalBytes);
            progress.setTotalBytes(totalBytes);
            progress.setTransferredBytes(0);
            syncProgressService.broadcastProgress(task.getId());
        }

        if (!uploadOps.isEmpty()) {
            progress.setPhase("UPLOADING");
            Iterator<SyncFileOperation> it = uploadOps.iterator();
            while (it.hasNext()) {
                SyncFileOperation op = it.next();

                AtomicBoolean running = syncConcurrencyService.getRunningFlag(task.getId());
                if (running != null && !running.get()) {
                    if (Boolean.TRUE.equals(syncPauseResumeService.getPauseRequestedMap().get(task.getId()))) {
                        syncPauseResumeService.savePausedContext(task.getId(), uploadOps, downloadOps, totalBytes, processedCount, transferredBytes);
                        return;
                    }
                    log.info("同步任务被用户停止");
                    return;
                }

                long startTime = System.currentTimeMillis();
                SyncHistory.OperationStatus status = SyncHistory.OperationStatus.SUCCESS;
                String errorMessage = null;

                try {
                    progress.setCurrentFile(op.fileName);
                    syncProgressService.broadcastProgress(task.getId());

                    String targetDirId = cloudDirectoryId;
                    if (op.relativePath != null && op.relativePath.contains("/")) {
                        String dirPath = op.relativePath.substring(0, op.relativePath.lastIndexOf("/"));
                        targetDirId = ensureCloudDirectory(cloudDirectoryId, dirPath);
                    }

                    final long baseTransferred = transferredBytes;
                    String uploadedFileId = apiClient.uploadFile(op.localPath, targetDirId, (bytes) -> {
                        stats.updateProgress(baseTransferred + bytes, stats.getTotalBytes());
                        progress.setTransferSpeed((long) stats.getSpeed());
                        progress.setTransferredBytes(baseTransferred + bytes);
                        progress.setEstimatedTime(stats.getEstimatedTime());
                        syncProgressService.broadcastProgress(task.getId());
                    }, task.getUploadSpeedLimit());

                    if (uploadedFileId == null) {
                        throw new RuntimeException("上传失败");
                    }
                    transferredBytes += op.fileSize;

                    conflictDetectionService.updateMetadata(
                            task.getId(),
                            op.localPath,
                            cloudPath != null ? (cloudPath + "/" + op.relativePath) : null,
                            uploadedFileId,
                            null,
                            FileMetadataCache.SyncDirection.UPLOAD
                    );

                } catch (Exception e) {
                    log.error("文件上传失败: {}", op.fileName, e);
                    status = SyncHistory.OperationStatus.FAILED;
                    errorMessage = e.getMessage();
                }

                long duration = System.currentTimeMillis() - startTime;
                syncHistoryService.recordHistory(task.getId(), SyncHistory.OperationType.UPLOAD, op.fileName, localPath, cloudPath, op.fileSize, status, errorMessage, duration);
                processedCount++;
                syncProgressService.updateProgress(progress, processedCount, op.fileName);

                it.remove();
            }
        }

        if (!downloadOps.isEmpty()) {
            progress.setPhase("DOWNLOADING");
            progress.setDownloadThreads(task.getDownloadThreads() != null ? task.getDownloadThreads() : 3);
            syncProgressService.broadcastProgress(task.getId());

            int newProcessed = downloadExecutor.executeParallelDownloads(task, downloadOps, progress, stats, localPath, cloudPath,
                    null, processedCount, transferredBytes, totalBytes);

            if (Boolean.TRUE.equals(syncPauseResumeService.getPauseRequestedMap().get(task.getId()))) {
                return;
            }
            processedCount = newProcessed;
        }
    }

    private void executeStreamingRecursiveDownload(SyncTask task, SyncProgressDTO progress, SyncTransferStats stats,
                                                   String localPath, String cloudPath, String cloudDirectoryId,
                                                   SyncPausedContext pausedCtx) throws Exception {
        log.info("115递归下载启用分批扫描: taskId={}, root={}", task.getId(), cloudDirectoryId);

        Map<String, Path> localFiles = syncFilterService.scanLocalFilesWithPath(localPath, task);
        Set<String> blacklistFileIds = syncBlacklistService.getBlacklist().stream()
                .map(FileFilterList::getFileId)
                .collect(Collectors.toSet());
        Set<String> allowedExtensions = syncFilterService.buildAllowedExtensions(task);
        Set<String> excludedExtensions = syncFilterService.buildExcludedExtensions(task);
        Set<String> specificRules = SpecificFilesMatcher.parseRules(task.getSpecificFiles());
        Long maxBytes = task.getMaxFileSize() != null ? task.getMaxFileSize() * 1024 * 1024 : null;
        Long minBytes = task.getMinFileSize() != null ? task.getMinFileSize() * 1024 : null;

        SyncRecursiveScanState scanState = pausedCtx != null && pausedCtx.scanState != null
                ? pausedCtx.scanState : createScanState(cloudDirectoryId, false);
        normalizeScanState(scanState);

        List<SyncFileOperation> pendingDownloads = pausedCtx != null && pausedCtx.downloadOps != null
                ? new ArrayList<>(pausedCtx.downloadOps) : new ArrayList<>();
        long totalBytes = pausedCtx != null ? pausedCtx.totalBytes : 0;
        long transferredBytes = pausedCtx != null ? pausedCtx.transferredBytes : 0;
        int processedCount = pausedCtx != null ? pausedCtx.processedCount : 0;

        progress.setTotalFiles(Math.max(progress.getTotalFiles(), processedCount + pendingDownloads.size()));
        progress.setTotalBytes(totalBytes);
        progress.setTransferredBytes(transferredBytes);
        stats.setTotalBytes(totalBytes);
        syncProgressService.broadcastProgress(task.getId());
        persistStreamingCheckpoint(task, null, pendingDownloads, totalBytes, processedCount,
                transferredBytes, progress, scanState);

        if (!pendingDownloads.isEmpty()) {
            processedCount = executeStreamingDownloadBatch(task, pendingDownloads, progress, stats,
                    localPath, cloudPath, processedCount, transferredBytes, totalBytes, scanState);
            if (processedCount < 0 || Boolean.TRUE.equals(syncPauseResumeService.getPauseRequestedMap().get(task.getId()))) {
                return;
            }
            transferredBytes = progress.getTransferredBytes();
            persistStreamingCheckpoint(task, null, List.of(), totalBytes, processedCount,
                    transferredBytes, progress, scanState);
        }

        while (!scanState.pendingDirectories.isEmpty()) {
            if (!ensureRunningOrSaveStreamingPause(task, null, List.of(), totalBytes, processedCount, transferredBytes, scanState)) {
                return;
            }

            SyncScanDirectoryCursor cursor = scanState.pendingDirectories.get(0);
            progress.setPhase("SCANNING");
            progress.setCurrentFile(buildScanningLabel(cursor));
            syncProgressService.broadcastProgress(task.getId());

            List<Map<String, Object>> items = apiClient.getFileList(
                    cursor.directoryId, RECURSIVE_SCAN_PAGE_SIZE, cursor.offset, null);

            if (items == null || items.isEmpty()) {
                scanState.pendingDirectories.remove(0);
                persistStreamingCheckpoint(task, null, List.of(), totalBytes, processedCount,
                        transferredBytes, progress, scanState);
                continue;
            }

            cursor.offset += RECURSIVE_SCAN_PAGE_SIZE;
            List<SyncFileOperation> batchDownloads = new ArrayList<>();

            for (Map<String, Object> item : items) {
                if (isCloudDirectory(item)) {
                    String subDirId = resolveDirectoryId(item);
                    String subDirName = toStringOrNull(item.get("fn"));
                    if (subDirId != null && subDirName != null && !subDirName.isBlank()) {
                        scanState.pendingDirectories.add(new SyncScanDirectoryCursor(
                                subDirId, joinRelativePath(cursor.relativePath, subDirName), 0));
                    }
                    continue;
                }

                SyncFileOperation op = buildDownloadOnlyOperation(
                        item, cursor.relativePath, localFiles, blacklistFileIds,
                        allowedExtensions, excludedExtensions, specificRules, minBytes, maxBytes,
                        hashCompareEnabled(task));
                if (op != null) {
                    totalBytes += op.fileSize;
                    batchDownloads.add(op);
                    progress.setTotalFiles(progress.getTotalFiles() + 1);
                }
            }

            if (items.size() < RECURSIVE_SCAN_PAGE_SIZE) {
                scanState.pendingDirectories.remove(0);
            }

            progress.setTotalBytes(totalBytes);
            stats.setTotalBytes(totalBytes);
            syncProgressService.broadcastProgress(task.getId());
            persistStreamingCheckpoint(task, null, batchDownloads, totalBytes, processedCount,
                    transferredBytes, progress, scanState);

            if (!batchDownloads.isEmpty()) {
                if (!ensureRunningOrSaveStreamingPause(task, null, batchDownloads, totalBytes, processedCount, transferredBytes, scanState)) {
                    return;
                }
                processedCount = executeStreamingDownloadBatch(task, batchDownloads, progress, stats,
                        localPath, cloudPath, processedCount, transferredBytes, totalBytes, scanState);
                if (processedCount < 0 || Boolean.TRUE.equals(syncPauseResumeService.getPauseRequestedMap().get(task.getId()))) {
                    return;
                }
                transferredBytes = progress.getTransferredBytes();
                persistStreamingCheckpoint(task, null, List.of(), totalBytes, processedCount,
                        transferredBytes, progress, scanState);
            }
        }

        if (syncConcurrencyService.isRunning(task.getId())) {
            progress.setProgressPercent(100);
            progress.setStatus("COMPLETED");
        } else {
            SyncTask.TaskStatus ts = taskRepository.findById(task.getId()).map(SyncTask::getStatus).orElse(null);
            progress.setStatus(ts == SyncTask.TaskStatus.CANCELLED ? "CANCELLED" : "PAUSED");
        }
        syncProgressService.broadcastProgress(task.getId());
        transferStatsMap.remove(task.getId());
    }

    private void executeStreamingBidirectionalSyncRecursive(SyncTask task, SyncProgressDTO progress, SyncTransferStats stats,
                                                            String localPath, String cloudPath, String cloudDirectoryId,
                                                            SyncPausedContext pausedCtx) throws Exception {
        log.info("115双向递归同步启用分批扫描: taskId={}, root={}", task.getId(), cloudDirectoryId);

        Map<String, Path> localFiles = syncFilterService.scanLocalFilesWithPath(localPath, task);
        Set<String> blacklistFileIds = syncBlacklistService.getBlacklist().stream()
                .map(FileFilterList::getFileId)
                .collect(Collectors.toSet());
        Set<String> allowedExtensions = syncFilterService.buildAllowedExtensions(task);
        Set<String> excludedExtensions = syncFilterService.buildExcludedExtensions(task);
        Set<String> specificRules = SpecificFilesMatcher.parseRules(task.getSpecificFiles());
        Long maxBytes = task.getMaxFileSize() != null ? task.getMaxFileSize() * 1024 * 1024 : null;
        Long minBytes = task.getMinFileSize() != null ? task.getMinFileSize() * 1024 : null;

        SyncRecursiveScanState scanState = pausedCtx != null && pausedCtx.scanState != null
                ? pausedCtx.scanState : createScanState(cloudDirectoryId, true);
        normalizeScanState(scanState);
        Set<String> remoteRelativePaths = new HashSet<>(scanState.remoteRelativePaths);

        List<SyncFileOperation> pendingDownloads = pausedCtx != null && pausedCtx.downloadOps != null
                ? new ArrayList<>(pausedCtx.downloadOps) : new ArrayList<>();
        long totalBytes = pausedCtx != null ? pausedCtx.totalBytes : 0;
        long transferredBytes = pausedCtx != null ? pausedCtx.transferredBytes : 0;
        int processedCount = pausedCtx != null ? pausedCtx.processedCount : 0;

        progress.setTotalFiles(Math.max(progress.getTotalFiles(), processedCount + pendingDownloads.size()));
        progress.setTotalBytes(totalBytes);
        progress.setTransferredBytes(transferredBytes);
        stats.setTotalBytes(totalBytes);
        syncProgressService.broadcastProgress(task.getId());
        persistStreamingCheckpoint(task, null, pendingDownloads, totalBytes, processedCount,
                transferredBytes, progress, scanState);

        if (!pendingDownloads.isEmpty()) {
            processedCount = executeStreamingDownloadBatch(task, pendingDownloads, progress, stats,
                    localPath, cloudPath, processedCount, transferredBytes, totalBytes, scanState);
            if (processedCount < 0 || Boolean.TRUE.equals(syncPauseResumeService.getPauseRequestedMap().get(task.getId()))) {
                return;
            }
            transferredBytes = progress.getTransferredBytes();
            persistStreamingCheckpoint(task, null, List.of(), totalBytes, processedCount,
                    transferredBytes, progress, scanState);
        }

        while (!scanState.pendingDirectories.isEmpty()) {
            if (!ensureRunningOrSaveStreamingPause(task, null, List.of(), totalBytes, processedCount, transferredBytes, scanState)) {
                return;
            }

            SyncScanDirectoryCursor cursor = scanState.pendingDirectories.get(0);
            progress.setPhase("SCANNING");
            progress.setCurrentFile(buildScanningLabel(cursor));
            syncProgressService.broadcastProgress(task.getId());

            List<Map<String, Object>> items = apiClient.getFileList(
                    cursor.directoryId, RECURSIVE_SCAN_PAGE_SIZE, cursor.offset, null);

            if (items == null || items.isEmpty()) {
                scanState.pendingDirectories.remove(0);
                persistStreamingCheckpoint(task, null, List.of(), totalBytes, processedCount,
                        transferredBytes, progress, scanState);
                continue;
            }

            cursor.offset += RECURSIVE_SCAN_PAGE_SIZE;
            List<SyncFileOperation> batchDownloads = new ArrayList<>();

            for (Map<String, Object> item : items) {
                if (isCloudDirectory(item)) {
                    String subDirId = resolveDirectoryId(item);
                    String subDirName = toStringOrNull(item.get("fn"));
                    if (subDirId != null && subDirName != null && !subDirName.isBlank()) {
                        scanState.pendingDirectories.add(new SyncScanDirectoryCursor(
                                subDirId, joinRelativePath(cursor.relativePath, subDirName), 0));
                    }
                    continue;
                }

                if (!isCloudFile(item)) {
                    continue;
                }

                String fileName = toStringOrNull(item.get("fn"));
                if (fileName == null || fileName.isBlank()) {
                    continue;
                }
                String fullRelativePath = joinRelativePath(cursor.relativePath, fileName);
                if (remoteRelativePaths.add(fullRelativePath)) {
                    scanState.remoteRelativePaths.add(fullRelativePath);
                }

                SyncFileOperation op = buildBidirectionalDownloadOperation(
                        item, fullRelativePath, localFiles, blacklistFileIds,
                        allowedExtensions, excludedExtensions, specificRules, minBytes, maxBytes,
                        hashCompareEnabled(task));
                if (op != null) {
                    totalBytes += op.fileSize;
                    batchDownloads.add(op);
                    progress.setTotalFiles(progress.getTotalFiles() + 1);
                }
            }

            if (items.size() < RECURSIVE_SCAN_PAGE_SIZE) {
                scanState.pendingDirectories.remove(0);
            }

            progress.setTotalBytes(totalBytes);
            stats.setTotalBytes(totalBytes);
            syncProgressService.broadcastProgress(task.getId());
            persistStreamingCheckpoint(task, null, batchDownloads, totalBytes, processedCount,
                    transferredBytes, progress, scanState);

            if (!batchDownloads.isEmpty()) {
                if (!ensureRunningOrSaveStreamingPause(task, null, batchDownloads, totalBytes, processedCount, transferredBytes, scanState)) {
                    return;
                }
                processedCount = executeStreamingDownloadBatch(task, batchDownloads, progress, stats,
                        localPath, cloudPath, processedCount, transferredBytes, totalBytes, scanState);
                if (processedCount < 0 || Boolean.TRUE.equals(syncPauseResumeService.getPauseRequestedMap().get(task.getId()))) {
                    return;
                }
                transferredBytes = progress.getTransferredBytes();
                persistStreamingCheckpoint(task, null, List.of(), totalBytes, processedCount,
                        transferredBytes, progress, scanState);
            }
        }

        List<SyncFileOperation> uploadOps = new ArrayList<>();
        for (Map.Entry<String, Path> entry : localFiles.entrySet()) {
            String relativePath = entry.getKey();
            if (remoteRelativePaths.contains(relativePath)) {
                continue;
            }
            try {
                long fileSize = Files.size(entry.getValue());
                totalBytes += fileSize;
                uploadOps.add(new SyncFileOperation("UPLOAD", entry.getValue().getFileName().toString(),
                        relativePath, entry.getValue(), null, fileSize));
            } catch (IOException e) {
                log.warn("无法获取文件大小: {}", entry.getValue());
            }
        }

        if (!uploadOps.isEmpty()) {
            progress.setTotalFiles(progress.getTotalFiles() + uploadOps.size());
            progress.setTotalBytes(totalBytes);
            stats.setTotalBytes(totalBytes);
            syncProgressService.broadcastProgress(task.getId());
            persistStreamingCheckpoint(task, uploadOps, List.of(), totalBytes, processedCount,
                    transferredBytes, progress, null);

            UploadExecutionResult uploadResult = executeUploadOperations(task, uploadOps, List.of(), progress, stats,
                    localPath, cloudPath, cloudDirectoryId, totalBytes, processedCount, transferredBytes);
            if (uploadResult.interrupted()) {
                return;
            }
            processedCount = uploadResult.processedCount();
            transferredBytes = uploadResult.transferredBytes();
        }

        progress.setProcessedFiles(processedCount);
        progress.setTransferredBytes(transferredBytes);
        syncProgressService.broadcastProgress(task.getId());
    }

    private int executeStreamingDownloadBatch(SyncTask task, List<SyncFileOperation> downloadOps,
                                              SyncProgressDTO progress, SyncTransferStats stats,
                                              String localPath, String cloudPath,
                                              int processedCount, long transferredBytes, long totalBytes,
                                              SyncRecursiveScanState scanState) {
        progress.setPhase("DOWNLOADING");
        progress.setDownloadThreads(task.getDownloadThreads() != null ? task.getDownloadThreads() : 3);
        progress.setTotalBytes(totalBytes);
        progress.setTransferredBytes(transferredBytes);
        stats.setTotalBytes(totalBytes);
        syncProgressService.broadcastProgress(task.getId());

        return downloadExecutor.executeParallelDownloads(task, downloadOps, progress, stats, localPath, cloudPath,
                null, processedCount, transferredBytes, totalBytes, scanState);
    }

    private UploadExecutionResult executeUploadOperations(SyncTask task, List<SyncFileOperation> uploadOps,
                                                          List<SyncFileOperation> downloadOps,
                                                          SyncProgressDTO progress, SyncTransferStats stats,
                                                          String localPath, String cloudPath, String cloudDirectoryId,
                                                          long totalBytes, int processedCount,
                                                          long transferredBytes) throws Exception {
        progress.setPhase("UPLOADING");
        syncProgressService.broadcastProgress(task.getId());
        persistStreamingCheckpoint(task, uploadOps, downloadOps, totalBytes, processedCount,
                transferredBytes, progress, null);

        Iterator<SyncFileOperation> it = uploadOps.iterator();
        while (it.hasNext()) {
            SyncFileOperation op = it.next();

            AtomicBoolean running = syncConcurrencyService.getRunningFlag(task.getId());
            if (running != null && !running.get()) {
                if (Boolean.TRUE.equals(syncPauseResumeService.getPauseRequestedMap().get(task.getId()))) {
                    syncPauseResumeService.savePausedContext(task.getId(), uploadOps, downloadOps,
                            totalBytes, processedCount, transferredBytes);
                    return new UploadExecutionResult(processedCount, transferredBytes, true);
                }
                log.info("同步任务被用户停止");
                return new UploadExecutionResult(processedCount, transferredBytes, true);
            }

            long startTime = System.currentTimeMillis();
            SyncHistory.OperationStatus status = SyncHistory.OperationStatus.SUCCESS;
            String errorMessage = null;

            try {
                progress.setCurrentFile(op.fileName);
                syncProgressService.broadcastProgress(task.getId());

                String targetDirId = cloudDirectoryId;
                if (op.relativePath != null && op.relativePath.contains("/")) {
                    String dirPath = op.relativePath.substring(0, op.relativePath.lastIndexOf("/"));
                    targetDirId = ensureCloudDirectory(cloudDirectoryId, dirPath);
                }

                final long baseTransferred = transferredBytes;
                String uploadedFileId = apiClient.uploadFile(op.localPath, targetDirId, (bytes) -> {
                    stats.updateProgress(baseTransferred + bytes, stats.getTotalBytes());
                    progress.setTransferSpeed((long) stats.getSpeed());
                    progress.setTransferredBytes(baseTransferred + bytes);
                    progress.setEstimatedTime(stats.getEstimatedTime());
                    syncProgressService.broadcastProgress(task.getId());
                }, task.getUploadSpeedLimit());

                if (uploadedFileId == null) {
                    throw new RuntimeException("上传失败");
                }
                transferredBytes += op.fileSize;

                conflictDetectionService.updateMetadata(
                        task.getId(),
                        op.localPath,
                        cloudPath != null ? (cloudPath + "/" + op.relativePath) : null,
                        uploadedFileId,
                        null,
                        FileMetadataCache.SyncDirection.UPLOAD
                );
            } catch (Exception e) {
                log.error("文件上传失败: {}", op.fileName, e);
                status = SyncHistory.OperationStatus.FAILED;
                errorMessage = e.getMessage();
            }

            long duration = System.currentTimeMillis() - startTime;
            syncHistoryService.recordHistory(task.getId(), SyncHistory.OperationType.UPLOAD, op.fileName,
                    localPath, cloudPath, op.fileSize, status, errorMessage, duration);
            processedCount++;
            syncProgressService.updateProgress(progress, processedCount, op.fileName);

            it.remove();
            persistStreamingCheckpoint(task, uploadOps, downloadOps, totalBytes, processedCount,
                    transferredBytes, progress, null);
        }
        return new UploadExecutionResult(processedCount, transferredBytes, false);
    }

    private void persistStreamingCheckpoint(SyncTask task, List<SyncFileOperation> uploadOps,
                                            List<SyncFileOperation> downloadOps,
                                            long totalBytes, int processedCount, long transferredBytes,
                                            SyncProgressDTO progress, SyncRecursiveScanState scanState) {
        syncPauseResumeService.persistPauseState(task.getId(), uploadOps, downloadOps, totalBytes,
                processedCount, transferredBytes, progress, scanState);
    }

    private boolean ensureRunningOrSaveStreamingPause(SyncTask task, List<SyncFileOperation> uploadOps,
                                                      List<SyncFileOperation> downloadOps,
                                                      long totalBytes, int processedCount, long transferredBytes,
                                                      SyncRecursiveScanState scanState) {
        AtomicBoolean running = syncConcurrencyService.getRunningFlag(task.getId());
        boolean pauseRequested = Boolean.TRUE.equals(syncPauseResumeService.getPauseRequestedMap().get(task.getId()));
        if (pauseRequested || (running != null && !running.get())) {
            if (pauseRequested) {
                syncPauseResumeService.savePausedContext(task.getId(), uploadOps, downloadOps,
                        totalBytes, processedCount, transferredBytes, scanState);
            } else {
                log.info("同步任务被用户停止");
            }
            return false;
        }
        return true;
    }

    private SyncFileOperation buildDownloadOnlyOperation(Map<String, Object> cloudFile, String parentRelativePath,
                                                        Map<String, Path> localFiles, Set<String> blacklistFileIds,
                                                        Set<String> allowedExtensions, Set<String> excludedExtensions,
                                                        Set<String> specificRules, Long minBytes, Long maxBytes,
                                                        boolean hashCompareEnabled) {
        if (!isCloudFile(cloudFile)) {
            return null;
        }
        String fileId = toStringOrNull(cloudFile.get("fid"));
        String fileName = toStringOrNull(cloudFile.get("fn"));
        if (fileName == null || fileName.isBlank() || blacklistFileIds.contains(fileId)) {
            return null;
        }
        String fullRelativePath = joinRelativePath(parentRelativePath, fileName);
        Long fileSize = toLong(cloudFile.get("fs"));
        if (!syncFilterService.shouldIncludeRelativeFile(fullRelativePath, fileSize,
                allowedExtensions, excludedExtensions, specificRules, minBytes, maxBytes)) {
            return null;
        }
        if (!needsDownloadForLocalFile(localFiles, fullRelativePath, fileSize, cloudFile, hashCompareEnabled)) {
            return null;
        }
        cloudFile.put("relativePath", parentRelativePath != null ? parentRelativePath : "");
        return new SyncFileOperation("DOWNLOAD", fileName, fullRelativePath, null, cloudFile,
                fileSize != null ? fileSize : 0);
    }

    private boolean needsDownloadForLocalFile(Map<String, Path> localFiles, String relativePath,
                                              Long cloudSize, Map<String, Object> cloudFile,
                                              boolean hashCompareEnabled) {
        Path localFilePath = localFiles.get(relativePath);
        if (localFilePath == null || !Files.exists(localFilePath)) {
            return true;
        }

        try {
            if (cloudSize != null && Files.size(localFilePath) != cloudSize) {
                return true;
            }

            if (!hashCompareEnabled) {
                return false;
            }

            String cloudSha1 = toStringOrNull(cloudFile.get("sha1"));
            if (cloudSha1 != null && !cloudSha1.isBlank()) {
                String localSha1 = calculateSHA1(localFilePath);
                return localSha1 == null || !localSha1.equalsIgnoreCase(cloudSha1);
            }

            return true;
        } catch (IOException e) {
            log.warn("检查本地文件一致性失败，重新下载: {}", localFilePath, e);
            return true;
        }
    }

    private boolean hashCompareEnabled(SyncTask task) {
        return Boolean.TRUE.equals(task.getHashCompareEnabled());
    }

    private SyncFileOperation buildBidirectionalDownloadOperation(Map<String, Object> cloudFile, String fullRelativePath,
                                                                  Map<String, Path> localFiles,
                                                                  Set<String> blacklistFileIds,
                                                                  Set<String> allowedExtensions,
                                                                  Set<String> excludedExtensions,
                                                                  Set<String> specificRules,
                                                                  Long minBytes, Long maxBytes,
                                                                  boolean hashCompareEnabled) {
        String fileId = toStringOrNull(cloudFile.get("fid"));
        String fileName = toStringOrNull(cloudFile.get("fn"));
        if (fileName == null || fileName.isBlank() || blacklistFileIds.contains(fileId)) {
            return null;
        }

        Long fileSize = toLong(cloudFile.get("fs"));
        if (!syncFilterService.shouldIncludeRelativeFile(fullRelativePath, fileSize,
                allowedExtensions, excludedExtensions, specificRules, minBytes, maxBytes)) {
            return null;
        }

        boolean needDownload = needsDownloadForLocalFile(
                localFiles, fullRelativePath, fileSize, cloudFile, hashCompareEnabled);

        if (!needDownload) {
            return null;
        }

        String parentRelativePath = "";
        int idx = fullRelativePath.lastIndexOf("/");
        if (idx > 0) {
            parentRelativePath = fullRelativePath.substring(0, idx);
        }
        cloudFile.put("relativePath", parentRelativePath);
        return new SyncFileOperation("DOWNLOAD", fileName, fullRelativePath, null, cloudFile,
                fileSize != null ? fileSize : 0);
    }

    private SyncRecursiveScanState createScanState(String cloudDirectoryId, boolean bidirectional) {
        SyncRecursiveScanState state = new SyncRecursiveScanState(bidirectional);
        state.pendingDirectories.add(new SyncScanDirectoryCursor(cloudDirectoryId, "", 0));
        return state;
    }

    private void normalizeScanState(SyncRecursiveScanState scanState) {
        if (scanState.pendingDirectories == null) {
            scanState.pendingDirectories = new ArrayList<>();
        }
        if (scanState.remoteRelativePaths == null) {
            scanState.remoteRelativePaths = new ArrayList<>();
        }
    }

    private boolean isCloudFile(Map<String, Object> item) {
        return "1".equals(String.valueOf(item.get("fc")));
    }

    private boolean isCloudDirectory(Map<String, Object> item) {
        return "0".equals(String.valueOf(item.get("fc")));
    }

    private String resolveDirectoryId(Map<String, Object> item) {
        String dirId = toStringOrNull(item.get("cid"));
        if (dirId == null || dirId.isBlank()) {
            dirId = toStringOrNull(item.get("fid"));
        }
        return dirId;
    }

    private String joinRelativePath(String parent, String name) {
        String cleanName = name != null ? name.replace("\\", "/") : "";
        if (parent == null || parent.isBlank()) {
            return cleanName;
        }
        return parent.replace("\\", "/") + "/" + cleanName;
    }

    private String buildScanningLabel(SyncScanDirectoryCursor cursor) {
        String relativePath = cursor.relativePath != null && !cursor.relativePath.isBlank()
                ? cursor.relativePath : "/";
        return "扫描云端目录: " + relativePath;
    }

    private Long toLong(Object value) {
        if (value instanceof Number n) {
            return n.longValue();
        }
        if (value instanceof String s && !s.isBlank()) {
            try {
                return Long.parseLong(s);
            } catch (NumberFormatException ignored) {
            }
        }
        return null;
    }

    private record UploadExecutionResult(int processedCount, long transferredBytes, boolean interrupted) {
    }

    /**
     * 双向同步 - 文件夹打包下载方式：上传用文件列表，下载用文件夹 pick_code 直接下载
     */
    public void executeBidirectionalSyncFolderPack(SyncTask task, SyncProgressDTO progress, SyncTransferStats stats,
                                                    String localPath, String cloudPath, String cloudDirectoryId) throws Exception {
        log.info("双向同步模式 - 文件夹打包下载方式");
        log.warn("文件夹打包下载模式不支持逐文件冲突检测与处理，可能覆盖本地未同步修改");

        progress.setPhase("SCANNING");
        syncProgressService.broadcastProgress(task.getId());

        Map<String, Path> localFiles = syncFilterService.scanLocalFilesWithPath(localPath, task);

        List<Map<String, Object>> cloudFilesFirstLevel = apiClient.getFileList(cloudDirectoryId, 1150, 0, null);
        Set<String> cloudFileNames = cloudFilesFirstLevel.stream()
                .filter(f -> "1".equals(String.valueOf(f.get("fc"))))
                .map(f -> (String) f.get("fn"))
                .collect(Collectors.toSet());

        List<SyncFileOperation> uploadOps = new ArrayList<>();
        long totalBytes = 0;

        for (Map.Entry<String, Path> entry : localFiles.entrySet()) {
            String relativePath = entry.getKey();
            String fileName = entry.getValue().getFileName().toString();
            if (!cloudFileNames.contains(fileName)) {
                try {
                    long fileSize = Files.size(entry.getValue());
                    totalBytes += fileSize;
                    uploadOps.add(new SyncFileOperation("UPLOAD", fileName, relativePath, entry.getValue(), null, fileSize));
                } catch (IOException e) {
                    log.warn("无法获取文件大小: {}", entry.getValue());
                }
            }
        }

        progress.setTotalFiles(uploadOps.size() + 1);
        progress.setPhase("UPLOADING");
        stats.setTotalBytes(totalBytes);
        progress.setTotalBytes(totalBytes);
        progress.setTransferredBytes(0);
        syncProgressService.broadcastProgress(task.getId());

        int processedCount = 0;
        long transferredBytes = 0;

        for (SyncFileOperation op : uploadOps) {
            AtomicBoolean running = syncConcurrencyService.getRunningFlag(task.getId());
            if (running != null && !running.get()) {
                log.info("同步任务被用户停止");
                break;
            }

            long startTime = System.currentTimeMillis();
            SyncHistory.OperationStatus status = SyncHistory.OperationStatus.SUCCESS;
            String errorMessage = null;

            try {
                progress.setCurrentFile(op.fileName);
                syncProgressService.broadcastProgress(task.getId());

                String targetDirId = cloudDirectoryId;
                if (op.relativePath != null && op.relativePath.contains("/")) {
                    String dirPath = op.relativePath.substring(0, op.relativePath.lastIndexOf("/"));
                    targetDirId = ensureCloudDirectory(cloudDirectoryId, dirPath);
                }

                final long baseTransferred = transferredBytes;
                String uploadedFileId = apiClient.uploadFile(op.localPath, targetDirId, (bytes) -> {
                    stats.updateProgress(baseTransferred + bytes, stats.getTotalBytes());
                    progress.setTransferSpeed((long) stats.getSpeed());
                    progress.setTransferredBytes(baseTransferred + bytes);
                    progress.setEstimatedTime(stats.getEstimatedTime());
                    syncProgressService.broadcastProgress(task.getId());
                });

                if (uploadedFileId == null) {
                    throw new RuntimeException("上传失败");
                }
                transferredBytes += op.fileSize;

                conflictDetectionService.updateMetadata(
                        task.getId(),
                        op.localPath,
                        cloudPath != null ? (cloudPath + "/" + op.relativePath) : null,
                        uploadedFileId,
                        null,
                        FileMetadataCache.SyncDirection.UPLOAD
                );

            } catch (Exception e) {
                log.error("文件上传失败: {}", op.fileName, e);
                status = SyncHistory.OperationStatus.FAILED;
                errorMessage = e.getMessage();
            }

            long duration = System.currentTimeMillis() - startTime;
            syncHistoryService.recordHistory(task.getId(), SyncHistory.OperationType.UPLOAD, op.fileName, localPath, cloudPath, op.fileSize, status, errorMessage, duration);
            processedCount++;
            syncProgressService.updateProgress(progress, processedCount, op.fileName);
        }

        log.info("双向同步 - 开始使用文件夹pick_code下载");
        progress.setPhase("DOWNLOADING");
        progress.setCurrentFile("正在下载整个文件夹...");
        syncProgressService.broadcastProgress(task.getId());

        Path targetPath = Paths.get(localPath);
        SyncFileLockService.markDirectorySyncing(targetPath.toString());

        try {
            boolean success = apiClient.downloadFolderAndExtract(cloudDirectoryId, targetPath, (downloaded) -> {
                progress.setTransferSpeed((long) stats.getSpeed());
                syncProgressService.broadcastProgress(task.getId());
            });

            if (success) {
                log.info("文件夹下载并解压成功: {}", localPath);
                syncHistoryService.recordHistory(task.getId(), SyncHistory.OperationType.DOWNLOAD,
                        "文件夹下载: " + task.getCloudPath(), localPath, task.getCloudPath(),
                        0L, SyncHistory.OperationStatus.SUCCESS, null, 0);
            } else {
                log.error("文件夹下载失败: {}", cloudDirectoryId);
                syncHistoryService.recordHistory(task.getId(), SyncHistory.OperationType.DOWNLOAD,
                        "文件夹下载: " + task.getCloudPath(), localPath, task.getCloudPath(),
                        0L, SyncHistory.OperationStatus.FAILED, "文件夹下载失败", 0);
            }
        } finally {
            SyncFileLockService.markDirectorySyncComplete(targetPath.toString());
        }

        if (syncConcurrencyService.isRunning(task.getId())) {
            progress.setProcessedFiles(processedCount + 1);
            progress.setProgressPercent(100);
            progress.setStatus("COMPLETED");
        } else {
            SyncTask.TaskStatus ts = taskRepository.findById(task.getId()).map(SyncTask::getStatus).orElse(null);
            progress.setStatus(ts == SyncTask.TaskStatus.CANCELLED ? "CANCELLED" : "PAUSED");
        }
        syncProgressService.broadcastProgress(task.getId());

        transferStatsMap.remove(task.getId());
    }

    /**
     * 直接使用文件夹 pick_code 下载整个目录
     */
    public void executeDirectFolderDownload(SyncTask task, SyncProgressDTO progress, SyncTransferStats stats,
                                             String localPath, String cloudDirectoryId) throws Exception {
        log.info("使用文件夹pick_code直接下载整个目录: {}", cloudDirectoryId);
        log.warn("文件夹打包下载模式不支持逐文件冲突检测与处理，可能覆盖本地未同步修改");

        progress.setPhase("DOWNLOADING");
        progress.setCurrentFile("正在下载整个文件夹...");
        syncProgressService.broadcastProgress(task.getId());

        Path targetPath = Paths.get(localPath);

        SyncFileLockService.markDirectorySyncing(targetPath.toString());

        try {
            boolean success = apiClient.downloadFolderAndExtract(cloudDirectoryId, targetPath, (downloaded) -> {
                stats.updateProgress(downloaded, stats.getTotalBytes() > 0 ? stats.getTotalBytes() : downloaded);
                progress.setTransferSpeed((long) stats.getSpeed());
                progress.setEstimatedTime(stats.getEstimatedTime());
                syncProgressService.broadcastProgress(task.getId());
            });

            if (success) {
                log.info("文件夹下载并解压成功: {}", localPath);
                progress.setProcessedFiles(1);
                progress.setTotalFiles(1);
                progress.setProgressPercent(100);
                progress.setStatus("COMPLETED");

                syncHistoryService.recordHistory(task.getId(), SyncHistory.OperationType.DOWNLOAD,
                        "文件夹下载: " + task.getCloudPath(), localPath, task.getCloudPath(),
                        0L, SyncHistory.OperationStatus.SUCCESS, null, 0);
            } else {
                log.error("文件夹下载失败: {}", cloudDirectoryId);
                progress.setStatus("ERROR");

                syncHistoryService.recordHistory(task.getId(), SyncHistory.OperationType.DOWNLOAD,
                        "文件夹下载: " + task.getCloudPath(), localPath, task.getCloudPath(),
                        0L, SyncHistory.OperationStatus.FAILED, "文件夹下载失败", 0);
            }
        } finally {
            SyncFileLockService.markDirectorySyncComplete(targetPath.toString());
        }

        syncProgressService.broadcastProgress(task.getId());
    }

    /**
     * 使用文件列表方式执行同步（仅用于UPLOAD_ONLY模式）
     */
    public void executeSyncWithFileList(SyncTask task, SyncProgressDTO progress, SyncTransferStats stats,
                                         String localPath, String cloudPath, String cloudDirectoryId) throws Exception {

        progress.setPhase("SCANNING");
        syncProgressService.broadcastProgress(task.getId());

        Map<String, Path> localFiles = syncFilterService.scanLocalFilesWithPath(localPath, task);

        List<Map<String, Object>> cloudFilesFirstLevel = apiClient.getFileList(cloudDirectoryId, 1150, 0, null);
        Set<String> cloudFileNames = cloudFilesFirstLevel.stream()
                .filter(f -> "1".equals(String.valueOf(f.get("fc"))))
                .map(f -> (String) f.get("fn"))
                .collect(Collectors.toSet());

        List<SyncFileOperation> uploadOps = new ArrayList<>();
        long totalBytes = 0;

        for (Map.Entry<String, Path> entry : localFiles.entrySet()) {
            String relativePath = entry.getKey();
            String fileName = entry.getValue().getFileName().toString();
            if (!cloudFileNames.contains(fileName)) {
                try {
                    long fileSize = Files.size(entry.getValue());
                    totalBytes += fileSize;
                    uploadOps.add(new SyncFileOperation("UPLOAD", fileName, relativePath, entry.getValue(), null, fileSize));
                } catch (IOException e) {
                    log.warn("无法获取文件大小: {}", entry.getValue());
                }
            }
        }

        progress.setTotalFiles(uploadOps.size());
        progress.setPhase("UPLOADING");
        stats.setTotalBytes(totalBytes);
        progress.setTotalBytes(totalBytes);
        progress.setTransferredBytes(0);
        syncProgressService.broadcastProgress(task.getId());

        int processedCount = 0;
        long transferredBytes = 0;

        for (SyncFileOperation op : uploadOps) {
            AtomicBoolean running = syncConcurrencyService.getRunningFlag(task.getId());
            if (running != null && !running.get()) {
                log.info("同步任务被用户停止");
                break;
            }

            long startTime = System.currentTimeMillis();
            SyncHistory.OperationStatus status = SyncHistory.OperationStatus.SUCCESS;
            String errorMessage = null;

            try {
                progress.setCurrentFile(op.fileName);
                syncProgressService.broadcastProgress(task.getId());

                String targetDirId = cloudDirectoryId;
                if (op.relativePath != null && op.relativePath.contains("/")) {
                    String dirPath = op.relativePath.substring(0, op.relativePath.lastIndexOf("/"));
                    targetDirId = ensureCloudDirectory(cloudDirectoryId, dirPath);
                }

                final long baseTransferred = transferredBytes;
                String uploadedFileId = apiClient.uploadFile(op.localPath, targetDirId, (bytes) -> {
                    stats.updateProgress(baseTransferred + bytes, stats.getTotalBytes());
                    progress.setTransferSpeed((long) stats.getSpeed());
                    progress.setTransferredBytes(baseTransferred + bytes);
                    progress.setEstimatedTime(stats.getEstimatedTime());
                    syncProgressService.broadcastProgress(task.getId());
                });

                if (uploadedFileId == null) {
                    throw new RuntimeException("上传失败");
                }
                transferredBytes += op.fileSize;

                conflictDetectionService.updateMetadata(
                        task.getId(),
                        op.localPath,
                        cloudPath != null ? (cloudPath + "/" + op.relativePath) : null,
                        uploadedFileId,
                        null,
                        FileMetadataCache.SyncDirection.UPLOAD
                );

            } catch (Exception e) {
                log.error("文件上传失败: {}", op.fileName, e);
                status = SyncHistory.OperationStatus.FAILED;
                errorMessage = e.getMessage();
            }

            long duration = System.currentTimeMillis() - startTime;
            syncHistoryService.recordHistory(task.getId(), SyncHistory.OperationType.UPLOAD, op.fileName, localPath, cloudPath, op.fileSize, status, errorMessage, duration);
            processedCount++;
            syncProgressService.updateProgress(progress, processedCount, op.fileName);
        }

        if (syncConcurrencyService.isRunning(task.getId())) {
            progress.setProgressPercent(100);
            progress.setStatus("COMPLETED");
        } else {
            SyncTask.TaskStatus ts = taskRepository.findById(task.getId()).map(SyncTask::getStatus).orElse(null);
            progress.setStatus(ts == SyncTask.TaskStatus.CANCELLED ? "CANCELLED" : "PAUSED");
        }
        syncProgressService.broadcastProgress(task.getId());

        transferStatsMap.remove(task.getId());
    }

    /**
     * 执行分类轮换导致的本地旧文件删除
     */
    public void deleteLocalFilesForRotation(SyncTask task, String localPath,
                                             List<Map<String, Object>> keepFiles,
                                             SyncProgressDTO progress) {
        if (keepFiles == null) return;

        Set<String> keepNames = keepFiles.stream()
                .map(f -> (String) f.get("fn"))
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());

        Path localDir = Paths.get(localPath);
        if (!Files.isDirectory(localDir)) return;

        try (Stream<Path> stream = Files.list(localDir)) {
            List<Path> toDelete = stream
                    .filter(Files::isRegularFile)
                    .filter(p -> !keepNames.contains(p.getFileName().toString()))
                    .toList();

            int deletedCount = 0;
            long deletedBytes = 0;
            for (Path file : toDelete) {
                try {
                    long size = Files.size(file);
                    Files.delete(file);
                    deletedCount++;
                    deletedBytes += size;
                    syncHistoryService.recordHistory(task.getId(), SyncHistory.OperationType.DELETE_LOCAL,
                            file.getFileName().toString(), file.toString(), task.getCloudPath(),
                            size, SyncHistory.OperationStatus.SUCCESS,
                            "分类轮换：超出保留范围", 0);
                    log.info("分类轮换删除本地旧文件：任务={}, 文件={}", task.getTaskName(), file.getFileName());
                } catch (Exception e) {
                    syncHistoryService.recordHistory(task.getId(), SyncHistory.OperationType.DELETE_LOCAL,
                            file.getFileName().toString(), file.toString(), task.getCloudPath(),
                            null, SyncHistory.OperationStatus.FAILED,
                            "分类轮换删除失败：" + e.getMessage(), 0);
                    log.warn("分类轮换删除本地旧文件失败：任务={}, 文件={}, 错误={}",
                            task.getTaskName(), file.getFileName(), e.getMessage());
                }
            }

            if (deletedCount > 0) {
                log.info("分类轮换删除摘要：任务={}, 删除数量={}, 释放空间={}MB",
                        task.getTaskName(), deletedCount, deletedBytes / 1024 / 1024);
                if (progress != null) {
                    progress.setDeletedFiles((progress.getDeletedFiles() != null ? progress.getDeletedFiles() : 0) + deletedCount);
                    progress.setDeletedBytes((progress.getDeletedBytes() != null ? progress.getDeletedBytes() : 0L) + deletedBytes);
                    syncProgressService.broadcastProgress(task.getId());
                }
            }
        } catch (Exception e) {
            log.error("分类轮换扫描本地文件失败：任务={}, 错误={}", task.getTaskName(), e.getMessage());
        }
    }

    /**
     * 处理删除同步
     */
    public void handleDeleteSync(SyncTask task, Set<String> localFiles, Map<String, Map<String, Object>> cloudFileMap, Set<String> blacklistFileIds) throws Exception {
        List<String> filesToDelete = new ArrayList<>();

        for (Map.Entry<String, Map<String, Object>> entry : cloudFileMap.entrySet()) {
            String fileName = entry.getKey();
            Map<String, Object> fileInfo = entry.getValue();
            String fileId = (String) fileInfo.get("fid");
            String pickCode = (String) fileInfo.get("pc");

            if (!localFiles.contains(fileName) && !blacklistFileIds.contains(fileId)) {
                if (task.isKeepCloudOnLocalDelete()) {
                    syncBlacklistService.addToBlacklist(fileId, pickCode, fileName, task.getId(), "本地删除，保留云端版本");
                } else {
                    filesToDelete.add(fileId);
                }
            }
        }

        if (!filesToDelete.isEmpty()) {
            boolean deleted = apiClient.deleteFiles(filesToDelete);
            if (deleted) {
                for (String fileId : filesToDelete) {
                    String fileName = cloudFileMap.entrySet().stream()
                            .filter(e -> fileId.equals(e.getValue().get("fid")))
                            .map(Map.Entry::getKey)
                            .findFirst().orElse(fileId);
                    syncHistoryService.recordHistory(task.getId(), SyncHistory.OperationType.DELETE_CLOUD, fileName,
                            task.getLocalPath(), task.getCloudPath(), 0L,
                            SyncHistory.OperationStatus.SUCCESS, null, 0);
                }
                log.info("已删除 {} 个云端文件", filesToDelete.size());
            }
        }
    }

    /**
     * 确保云端目录存在，如果不存在则创建
     */
    public String ensureCloudDirectory(String parentDirId, String relativeDirPath) throws Exception {
        if (relativeDirPath == null || relativeDirPath.isEmpty()) {
            return parentDirId;
        }

        String[] parts = relativeDirPath.split("/");
        String currentParentId = parentDirId;

        for (String dirName : parts) {
            if (dirName.isEmpty()) continue;

            String existingDirId = findCloudDirectory(currentParentId, dirName);
            if (existingDirId != null) {
                currentParentId = existingDirId;
            } else {
                String newDirId = apiClient.createDirectory(currentParentId, dirName);
                if (newDirId == null) {
                    throw new RuntimeException("创建云端目录失败: " + dirName);
                }
                log.info("创建云端目录: {} 在父目录 {}", dirName, currentParentId);
                try { if (treeCacheService != null) treeCacheService.markDirectoryDirty(currentParentId); } catch (Exception ignored) {}
                currentParentId = newDirId;
            }
        }

        return currentParentId;
    }

    /**
     * 在父目录下查找指定名称的子目录
     */
    public String findCloudDirectory(String parentDirId, String dirName) throws Exception {
        List<Map<String, Object>> dirs = apiClient.getDirectories(parentDirId);
        for (Map<String, Object> dir : dirs) {
            String name = (String) dir.get("fn");
            if (dirName.equals(name)) {
                return (String) dir.get("fid");
            }
        }
        return null;
    }

    /**
     * 使用文件夹pick_code直接下载整个文件夹
     */
    public boolean downloadFolderByPickCode(String cloudPath, String localPath, boolean extract) {
        try {
            log.info("使用文件夹pick_code下载: {} -> {}", cloudPath, localPath);

            String cloudDirectoryId = directoryCacheService.getDirectoryId(cloudPath);
            if (cloudDirectoryId == null) {
                log.error("找不到云端目录: {}", cloudPath);
                return false;
            }

            Path targetPath = Paths.get(localPath);
            SyncFileLockService.markDirectorySyncing(targetPath.toString());

            try {
                if (extract) {
                    return apiClient.downloadFolderAndExtract(cloudDirectoryId, targetPath, null);
                } else {
                    return apiClient.downloadFolder(cloudDirectoryId, targetPath, null);
                }
            } finally {
                SyncFileLockService.markDirectorySyncComplete(targetPath.toString());
            }
        } catch (Exception e) {
            log.error("使用文件夹pick_code下载失败", e);
            return false;
        }
    }

    /**
     * 获取文件夹详情（包含pick_code）
     */
    public Map<String, Object> getFolderInfo(String cloudPath) {
        try {
            return apiClient.getFileInfoByPath(cloudPath);
        } catch (Exception e) {
            log.error("获取文件夹详情失败: {}", cloudPath, e);
            return null;
        }
    }

    /**
     * 获取指定目录下的文件列表（用于文件选择）
     */
    public List<Map<String, Object>> getFolderFiles(String cloudPath) {
        return getFolderFiles(cloudPath, null);
    }

    public List<Map<String, Object>> getFolderFiles(String cloudPath, Long cloudAccountId) {
        try {
            if (cloudAccountId != null) {
                if (Long.valueOf(-1L).equals(cloudAccountId)) {
                    String dir = cloudPath != null && cloudPath.startsWith("/") ? cloudPath : (cloudPath == null || cloudPath.isBlank() ? "/" : "/" + cloudPath);
                    Map<String, String> q = new HashMap<>();
                    q.put("dir", dir);
                    q.put("start", "0");
                    q.put("limit", "1000");
                    q.put("web", "1");
                    JsonNode json = baiduPanApiClient.xpanFileGet("list", q);
                    JsonNode listNode = json != null && json.has("list") ? json.get("list") : null;
                    List<Map<String, Object>> out = new ArrayList<>();
                    if (listNode != null && listNode.isArray()) {
                        for (JsonNode it : listNode) {
                            Map<String, Object> m = new HashMap<>();
                            String fn = it.has("server_filename") ? it.get("server_filename").asText() : null;
                            String path = it.has("path") ? it.get("path").asText() : null;
                            String fid = it.has("fs_id") ? String.valueOf(it.get("fs_id").asLong()) : path;
                            boolean isDir = it.has("isdir") && it.get("isdir").asInt() == 1;
                            long size = it.has("size") ? it.get("size").asLong() : 0L;
                            m.put("fid", fid);
                            m.put("fn", fn != null ? fn : fid);
                            m.put("fc", isDir ? "0" : "1");
                            m.put("fs", size);
                            m.put("path", path);
                            out.add(m);
                        }
                    }
                    return out;
                }
                CloudAccount account = cloudAccountService.getRequired(cloudAccountId);
                var client = storageClientFactory.get(account.getProvider());

                String basePrefix = objectStoragePathUtils.normalizeObjectStoragePrefix(cloudPath);
                String listPrefix = basePrefix == null || basePrefix.isBlank() ? "" : basePrefix + "/";
                StorageListResult res = client.list(account, listPrefix, "/", null, 1000);

                List<Map<String, Object>> out = new ArrayList<>();
                if (res != null && res.getObjects() != null) {
                    for (StorageObject o : res.getObjects()) {
                        if (o == null) continue;
                        String key = o.getKey();
                        String name = o.getName();
                        if (key == null) key = "";
                        if (name == null) name = "";

                        boolean isDir = o.getType() == StorageObjectType.DIRECTORY;
                        String safeKey = key;
                        String safeName = name;
                        if (isDir) {
                            if (safeKey.endsWith("/")) safeKey = safeKey.substring(0, safeKey.length() - 1);
                            if (safeName.endsWith("/")) safeName = safeName.substring(0, safeName.length() - 1);
                        }

                        Map<String, Object> m = new HashMap<>();
                        m.put("fid", safeKey);
                        m.put("fn", safeName);
                        m.put("fc", isDir ? "0" : "1");
                        m.put("fs", isDir ? 0L : (o.getSize() != null ? o.getSize() : 0L));
                        out.add(m);
                    }
                }
                return out;
            }

            String cloudDirectoryId = directoryCacheService.getDirectoryId(cloudPath);
            if (cloudDirectoryId == null) {
                log.error("找不到云端目录: {}", cloudPath);
                return null;
            }

            return apiClient.getFileList(cloudDirectoryId, 1150, 0, null);
        } catch (Exception e) {
            log.error("获取文件列表失败: {}", cloudPath, e);
            return null;
        }
    }

    /**
     * 计算选择统计（本地/百度/对象存储/115）
     */
    public Map<String, Object> computeSelectionStats(Map<String, Object> req) {
        String mode = String.valueOf(req != null ? req.getOrDefault("mode", "LOCAL") : "LOCAL").trim().toUpperCase();
        String localPath = req != null ? toStringOrNull(req.get("localPath")) : null;
        String cloudPath = req != null ? toStringOrNull(req.get("cloudPath")) : null;
        Long cloudAccountId = req != null ? toLongOrNull(req.get("cloudAccountId")) : null;
        List<String> specificFiles = req != null ? toStringList(req.get("specificFiles")) : List.of();
        List<String> fileTypeFilter = req != null ? toStringList(req.get("fileTypeFilter")) : List.of();
        List<String> customExtensions = req != null ? toStringList(req.get("customExtensions")) : List.of();
        List<String> excludeFileTypeFilter = req != null ? toStringList(req.get("excludeFileTypeFilter")) : List.of();
        List<String> excludeCustomExtensions = req != null ? toStringList(req.get("excludeCustomExtensions")) : List.of();
        Long maxFileSize = req != null ? toLongOrNull(req.get("maxFileSize")) : null;
        Long minFileSize = req != null ? toLongOrNull(req.get("minFileSize")) : null;

        Set<String> allowedExtensions = syncFilterService.buildAllowedExtensionsFromLists(fileTypeFilter, customExtensions);
        Set<String> excludedExtensions = syncFilterService.buildExcludedExtensionsFromLists(excludeFileTypeFilter, excludeCustomExtensions);
        Set<String> rules = new HashSet<>(specificFiles != null ? specificFiles : List.of());
        Long maxBytes = maxFileSize != null ? maxFileSize * 1024 * 1024 : null;
        Long minBytes = minFileSize != null ? minFileSize * 1024 : null;

        long totalBytes = 0L;
        long fileCount = 0L;

        try {
            if ("LOCAL".equals(mode)) {
                if (localPath == null || localPath.isBlank()) throw new BusinessException("localPath不能为空");
                Path base = Paths.get(localPath);
                if (!Files.exists(base)) {
                    return Map.of("totalBytes", 0L, "fileCount", 0L);
                }
                AtomicLong total = new AtomicLong(0L);
                AtomicLong count = new AtomicLong(0L);
                try (Stream<Path> paths = Files.walk(base)) {
                    paths.filter(Files::isRegularFile).forEach(p -> {
                        String rel = base.relativize(p).toString().replace("\\", "/");
                        long size;
                        try {
                            size = Files.size(p);
                        } catch (Exception e) {
                            return;
                        }
                        if (!syncFilterService.shouldIncludeRelativeFile(rel, size, allowedExtensions, excludedExtensions, rules, minBytes, maxBytes)) return;
                        total.addAndGet(size);
                        count.incrementAndGet();
                    });
                }
                return Map.of("totalBytes", total.get(), "fileCount", count.get());
            }

            if (cloudAccountId != null) {
                if (Long.valueOf(-1L).equals(cloudAccountId)) {
                    String basePath = baiduPathUtils.normalizeBaiduPath(cloudPath);
                    int start = 0;
                    int limit = 1000;
                    while (true) {
                        Map<String, String> q = new LinkedHashMap<>();
                        q.put("path", basePath);
                        q.put("recursion", "1");
                        q.put("start", String.valueOf(start));
                        q.put("limit", String.valueOf(limit));
                        JsonNode json = baiduPanApiClient.xpanMultimediaGet("listall", q);
                        JsonNode list = json != null && json.has("list") ? json.get("list") : null;
                        if (list != null && list.isArray()) {
                            for (JsonNode it : list) {
                                if (it.has("isdir") && it.get("isdir").asInt() == 1) continue;
                                String path = it.has("path") ? it.get("path").asText() : null;
                                if (path == null || path.isBlank()) continue;
                                String rel = path.startsWith(basePath) ? path.substring(basePath.length()) : path;
                                if (rel.startsWith("/")) rel = rel.substring(1);
                                if (rel.isBlank()) continue;
                                long size = it.has("size") ? it.get("size").asLong() : 0L;
                                if (!syncFilterService.shouldIncludeRelativeFile(rel, size, allowedExtensions, excludedExtensions, rules, minBytes, maxBytes)) continue;
                                totalBytes += size;
                                fileCount += 1;
                            }
                        }
                        int hasMore = json != null && json.has("has_more") ? json.get("has_more").asInt() : 0;
                        if (hasMore != 1) break;
                        int cursor = json != null && json.has("cursor") ? json.get("cursor").asInt() : (start + limit);
                        start = cursor;
                    }
                    return Map.of("totalBytes", totalBytes, "fileCount", fileCount);
                }

                CloudAccount account = cloudAccountService.getRequired(cloudAccountId);
                StorageProviderClient client = storageClientFactory.get(account.getProvider());
                String basePrefix = objectStoragePathUtils.normalizeObjectStoragePrefix(cloudPath);
                List<StorageObject> remoteFiles = listAllRemoteFiles(client, account, basePrefix);
                for (StorageObject obj : remoteFiles) {
                    if (obj == null || obj.getType() != StorageObjectType.FILE) continue;
                    String relative = objectStoragePathUtils.stripPrefix(obj.getKey(), basePrefix);
                    Long size = obj.getSize();
                    if (!syncFilterService.shouldIncludeRelativeFile(relative, size != null ? size : 0L, allowedExtensions, excludedExtensions, rules, minBytes, maxBytes)) continue;
                    totalBytes += size != null ? size : 0L;
                    fileCount += 1;
                }
                return Map.of("totalBytes", totalBytes, "fileCount", fileCount);
            }

            if (cloudPath == null || cloudPath.isBlank()) throw new BusinessException("cloudPath不能为空");
            String cloudDirectoryId = directoryCacheService.getDirectoryId(cloudPath);
            if (cloudDirectoryId == null) throw new BusinessException("找不到云端目录: " + cloudPath);
            List<Map<String, Object>> cloudFiles = apiClient.getAllFilesByDirectory(cloudDirectoryId, 1150);
            for (Map<String, Object> f : cloudFiles) {
                if (f == null) continue;
                String fileName = (String) f.get("fn");
                String relativePath = (String) f.get("relativePath");
                String fullRelativePath = (relativePath != null && !relativePath.isEmpty())
                        ? relativePath + "/" + fileName : fileName;
                Long size = null;
                Object sizeObj = f.get("fs");
                if (sizeObj instanceof Number n) size = n.longValue();
                if (size == null) size = 0L;
                if (!syncFilterService.shouldIncludeRelativeFile(fullRelativePath, size, allowedExtensions, excludedExtensions, rules, minBytes, maxBytes)) continue;
                totalBytes += size;
                fileCount += 1;
            }
            return Map.of("totalBytes", totalBytes, "fileCount", fileCount);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException("统计失败: " + e.getMessage(), e);
        }
    }

    private String toStringOrNull(Object value) {
        if (value == null) return null;
        String s = String.valueOf(value);
        return s != null ? s : null;
    }

    private Long toLongOrNull(Object value) {
        if (value == null) return null;
        if (value instanceof Number n) return n.longValue();
        try {
            String s = String.valueOf(value).trim();
            if (s.isBlank()) return null;
            return Long.parseLong(s);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 计算文件SHA1（使用流式计算，优化内存占用）
     */
    private String calculateSHA1(Path filePath) {
        try {
            return chunkedTransferService.calculateSHA1Streaming(filePath);
        } catch (Exception e) {
            log.warn("计算SHA1失败: {}", filePath, e);
            return null;
        }
    }

    /**
     * 解析115分类筛选下应该保留的云端文件集合
     */
    private List<Map<String, Object>> resolveTargetCloudFiles(SyncTask task, String cloudDirectoryId) throws Exception {
        String categoryCode = task.getCategoryCode() != null && !task.getCategoryCode().isBlank()
                ? task.getCategoryCode() : "4";
        String sortField = task.getCategorySortField() != null && !task.getCategorySortField().isBlank()
                ? task.getCategorySortField() : "user_utime";
        String sortAsc = Boolean.TRUE.equals(task.getCategorySortAsc()) ? "1" : "0";

        Set<String> allowedExtensions = syncFilterService.buildAllowedExtensions(task);
        Set<String> excludedExtensions = syncFilterService.buildExcludedExtensions(task);
        Set<String> specificRules = SpecificFilesMatcher.parseRules(task.getSpecificFiles());
        Long maxBytes = task.getMaxFileSize() != null ? task.getMaxFileSize() * 1024 * 1024 : null;
        Long minBytes = task.getMinFileSize() != null ? task.getMinFileSize() * 1024 : null;
        List<String> includePatterns = toStringList(task.getIncludePatterns());
        List<String> excludePatterns = toStringList(task.getExcludePatterns());

        Set<String> blacklistFileIds = syncBlacklistService.getBlacklist().stream()
                .map(FileFilterList::getFileId)
                .collect(Collectors.toSet());

        Long targetCount = null;
        Long targetSizeBytes = null;
        if (task.getCategoryFilterType() == SyncTask.CategoryFilterType.COUNT) {
            targetCount = task.getCategoryLimitValue() != null ? task.getCategoryLimitValue() : 0;
        } else if (task.getCategoryFilterType() == SyncTask.CategoryFilterType.SIZE) {
            targetSizeBytes = task.getCategoryLimitValue() != null
                    ? task.getCategoryLimitValue() * 1024L * 1024L * 1024L : 0;
        }

        List<Map<String, Object>> filteredFiles = new ArrayList<>();
        int limit = 1150;
        int offset = 0;
        long accumulatedSize = 0;
        boolean needMorePages = true;

        while (needMorePages) {
            List<Map<String, Object>> page = apiClient.getCategoryFileList(
                    cloudDirectoryId, categoryCode, sortField, sortAsc, limit, offset, null);
            if (page == null || page.isEmpty()) {
                break;
            }

            for (Map<String, Object> file : page) {
                String fileId = (String) file.get("fid");
                String fileName = (String) file.get("fn");
                Long fileSize = (Long) file.get("fs");

                if (blacklistFileIds.contains(fileId)) continue;
                if (!syncFilterService.shouldIncludeFile(fileName, fileSize, allowedExtensions, excludedExtensions,
                        specificRules, minBytes, maxBytes, includePatterns, excludePatterns)) continue;

                filteredFiles.add(file);

                if (targetCount != null && filteredFiles.size() >= targetCount) {
                    needMorePages = false;
                    break;
                }

                if (targetSizeBytes != null) {
                    long size = fileSize != null ? fileSize : 0;
                    if (accumulatedSize + size > targetSizeBytes && accumulatedSize > 0) {
                        continue;
                    }
                    accumulatedSize += size;
                    if (accumulatedSize >= targetSizeBytes) {
                        needMorePages = false;
                        break;
                    }
                }
            }

            if (page.size() < limit) {
                break;
            }
            offset += limit;
        }

        String sortKey = "upt";
        if ("file_size".equals(sortField)) sortKey = "fs";
        else if ("file_name".equals(sortField)) sortKey = "fn";

        final String finalSortKey = sortKey;
        filteredFiles.sort((a, b) -> {
            Object valA = a.get(finalSortKey);
            Object valB = b.get(finalSortKey);
            long vA = valA instanceof Number ? ((Number) valA).longValue() : 0;
            long vB = valB instanceof Number ? ((Number) valB).longValue() : 0;
            if ("file_name".equals(sortField)) {
                String sA = valA != null ? valA.toString() : "";
                String sB = valB != null ? valB.toString() : "";
                return "1".equals(sortAsc) ? sA.compareTo(sB) : sB.compareTo(sA);
            }
            return "1".equals(sortAsc) ? Long.compare(vA, vB) : Long.compare(vB, vA);
        });

        List<Map<String, Object>> result = new ArrayList<>();
        if (task.getCategoryFilterType() == SyncTask.CategoryFilterType.COUNT) {
            long count = targetCount != null ? targetCount : 0;
            for (int i = 0; i < filteredFiles.size() && i < count; i++) {
                result.add(filteredFiles.get(i));
            }
        } else if (task.getCategoryFilterType() == SyncTask.CategoryFilterType.SIZE) {
            long limitBytes = targetSizeBytes != null ? targetSizeBytes : 0;
            long accumulated = 0;
            for (Map<String, Object> file : filteredFiles) {
                Long fileSize = (Long) file.get("fs");
                long size = fileSize != null ? fileSize : 0;
                if (accumulated + size > limitBytes && accumulated > 0) {
                    continue;
                }
                accumulated += size;
                result.add(file);
                if (accumulated >= limitBytes) {
                    break;
                }
            }
        } else {
            result.addAll(filteredFiles);
        }

        log.info("115分类轮换解析完成：任务={}, 分类={}, 过滤后={}, 保留={}, 类型={}, 限制值={}",
                task.getTaskName(), categoryCode, filteredFiles.size(), result.size(),
                task.getCategoryFilterType(), task.getCategoryLimitValue());
        return result;
    }

    private List<String> toStringList(Object value) {
        if (value == null) return List.of();
        if (value instanceof List<?> list) {
            return list.stream()
                    .filter(Objects::nonNull)
                    .map(String::valueOf)
                    .map(String::trim)
                    .filter(s -> !s.isBlank())
                    .toList();
        }
        String s = String.valueOf(value).trim();
        if (s.isBlank()) return List.of();
        return List.of(s);
    }

    public List<StorageObject> listAllRemoteFiles(StorageProviderClient client, CloudAccount account, String basePrefix) throws Exception {
        List<StorageObject> all = new ArrayList<>();
        String marker = null;
        while (true) {
            StorageListResult res = client.list(account, basePrefix, null, marker, 1000);
            if (res != null && res.getObjects() != null) {
                for (StorageObject o : res.getObjects()) {
                    if (o.getType() == StorageObjectType.FILE) {
                        all.add(o);
                    }
                }
            }
            if (res == null || !res.isTruncated() || res.getNextMarker() == null || res.getNextMarker().isBlank()) {
                break;
            }
            marker = res.getNextMarker();
        }
        return all;
    }
}
