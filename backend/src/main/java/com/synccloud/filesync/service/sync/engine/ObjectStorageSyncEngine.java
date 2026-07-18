package com.synccloud.filesync.service.sync.engine;

import com.synccloud.filesync.dto.SyncProgressDTO;
import com.synccloud.filesync.entity.CloudAccount;
import com.synccloud.filesync.entity.SyncHistory;
import com.synccloud.filesync.entity.SyncTask;
import com.synccloud.filesync.model.objectstorage.ObjectStorageOp;
import com.synccloud.filesync.model.objectstorage.ObjectStorageOpType;
import com.synccloud.filesync.service.CloudAccountService;
import com.synccloud.filesync.service.cloud.objectstorage.ObjectStoragePathUtils;
import com.synccloud.filesync.service.sync.SyncConcurrencyService;
import com.synccloud.filesync.service.sync.SyncFilterService;
import com.synccloud.filesync.service.sync.SyncHistoryService;
import com.synccloud.filesync.service.sync.SyncProgressService;
import com.synccloud.filesync.service.util.SyncFileLockService;
import com.synccloud.filesync.storage.StorageClientFactory;
import com.synccloud.filesync.storage.StorageListResult;
import com.synccloud.filesync.storage.StorageObject;
import com.synccloud.filesync.storage.StorageObjectType;
import com.synccloud.filesync.storage.StorageProviderClient;
import com.synccloud.filesync.util.RateLimitedInputStream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.BufferedInputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class ObjectStorageSyncEngine {

    private final StorageClientFactory storageClientFactory;
    private final CloudAccountService cloudAccountService;
    private final SyncProgressService syncProgressService;
    private final SyncHistoryService syncHistoryService;
    private final SyncFilterService syncFilterService;
    private final ObjectStoragePathUtils objectStoragePathUtils;
    private final SyncConcurrencyService syncConcurrencyService;

    public void executeObjectStorageSync(SyncTask task, SyncProgressDTO progress, String localPath, String cloudPath) throws Exception {
        CloudAccount account = cloudAccountService.getRequired(task.getCloudAccountId());
        StorageProviderClient client = storageClientFactory.get(account.getProvider());

        String basePrefix = objectStoragePathUtils.normalizeObjectStoragePrefix(cloudPath);
        progress.setPhase("SCANNING");
        progress.setStatus("RUNNING");
        syncProgressService.broadcastProgress(task.getId());

        if (task.getSyncDirection() == SyncTask.SyncDirection.BIDIRECTIONAL) {
            executeObjectStorageBidirectionalSync(task, progress, account, client, localPath, cloudPath, basePrefix);
            return;
        }

        if (task.getSyncDirection() == SyncTask.SyncDirection.UPLOAD_ONLY) {
            Map<String, Path> localFiles = syncFilterService.scanLocalFilesWithPath(localPath, task);
            progress.setTotalFiles(localFiles.size());
            progress.setProcessedFiles(0);
            syncProgressService.broadcastProgress(task.getId());

            int processed = 0;
            for (Map.Entry<String, Path> e : localFiles.entrySet()) {
                if (!syncConcurrencyService.isRunning(task.getId())) break;
                String relativePath = e.getKey();
                Path filePath = e.getValue();
                String key = objectStoragePathUtils.joinObjectKey(basePrefix, relativePath);
                long start = System.currentTimeMillis();
                try {
                    Long localSize = Files.size(filePath);
                    boolean skip = false;
                    try {
                        var meta = client.head(account, key);
                        if (meta != null && meta.getSize() != null && meta.getSize().equals(localSize)) {
                            skip = true;
                        }
                    } catch (Exception ignored) {
                    }
                    if (skip) {
                        syncHistoryService.recordHistory(task.getId(), SyncHistory.OperationType.SKIP, filePath.getFileName().toString(),
                                localPath, cloudPath, localSize, SyncHistory.OperationStatus.SKIPPED, "云端已存在且大小一致，跳过上传", System.currentTimeMillis() - start);
                    } else {
                        try (InputStream raw = new BufferedInputStream(Files.newInputStream(filePath), 64 * 1024)) {
                            InputStream in = raw;
                            if (task.getUploadSpeedLimit() != null && task.getUploadSpeedLimit() > 0) {
                                in = new RateLimitedInputStream(raw, task.getUploadSpeedLimit() * 1024, null);
                            }
                            client.uploadStream(account, in, localSize != null ? localSize : 0L, key);
                        }
                        syncHistoryService.recordHistory(task.getId(), SyncHistory.OperationType.UPLOAD, filePath.getFileName().toString(),
                                localPath, cloudPath, localSize, SyncHistory.OperationStatus.SUCCESS, null, System.currentTimeMillis() - start);
                    }
                } catch (Exception ex) {
                    syncHistoryService.recordHistory(task.getId(), SyncHistory.OperationType.UPLOAD, filePath.getFileName().toString(),
                            localPath, cloudPath, null, SyncHistory.OperationStatus.FAILED, ex.getMessage(), System.currentTimeMillis() - start);
                }
                processed++;
                progress.setProcessedFiles(processed);
                progress.setCurrentFile(relativePath);
                if (progress.getTotalFiles() > 0) {
                    progress.setProgressPercent((double) processed / progress.getTotalFiles() * 100);
                }
                syncProgressService.broadcastProgress(task.getId());
            }
            return;
        }

        if (task.getSyncDirection() == SyncTask.SyncDirection.DOWNLOAD_ONLY) {
            List<StorageObject> remoteFiles = listAllRemoteFiles(client, account, basePrefix);
            remoteFiles = remoteFiles.stream()
                    .filter(obj -> {
                        String relative = objectStoragePathUtils.stripPrefix(obj.getKey(), basePrefix);
                        return syncFilterService.shouldIncludeRemoteObject(relative, obj, task);
                    })
                    .toList();
            progress.setTotalFiles(remoteFiles.size());
            progress.setProcessedFiles(0);
            syncProgressService.broadcastProgress(task.getId());

            int processed = 0;
            for (StorageObject obj : remoteFiles) {
                if (!syncConcurrencyService.isRunning(task.getId())) break;
                String relative = objectStoragePathUtils.stripPrefix(obj.getKey(), basePrefix);
                Path targetPath = Paths.get(localPath, relative);
                long start = System.currentTimeMillis();
                try {
                    if (targetPath.getParent() != null) {
                        Files.createDirectories(targetPath.getParent());
                    }
                    boolean skip = Files.exists(targetPath) && obj.getSize() != null && Files.size(targetPath) == obj.getSize();
                    if (skip) {
                        syncHistoryService.recordHistory(task.getId(), SyncHistory.OperationType.SKIP, targetPath.getFileName().toString(),
                                localPath, cloudPath, obj.getSize(), SyncHistory.OperationStatus.SKIPPED, "本地已存在且大小一致，跳过下载", System.currentTimeMillis() - start);
                    } else {
                        SyncFileLockService.markFileSyncing(targetPath.toString());
                        try {
                            client.downloadTo(account, obj.getKey(), targetPath);
                        } finally {
                            SyncFileLockService.markFileSyncComplete(targetPath.toString());
                        }
                        syncHistoryService.recordHistory(task.getId(), SyncHistory.OperationType.DOWNLOAD, targetPath.getFileName().toString(),
                                localPath, cloudPath, obj.getSize(), SyncHistory.OperationStatus.SUCCESS, null, System.currentTimeMillis() - start);
                    }
                } catch (Exception ex) {
                    syncHistoryService.recordHistory(task.getId(), SyncHistory.OperationType.DOWNLOAD, targetPath.getFileName().toString(),
                            localPath, cloudPath, obj.getSize(), SyncHistory.OperationStatus.FAILED, ex.getMessage(), System.currentTimeMillis() - start);
                }
                processed++;
                progress.setProcessedFiles(processed);
                progress.setCurrentFile(relative);
                if (progress.getTotalFiles() > 0) {
                    progress.setProgressPercent((double) processed / progress.getTotalFiles() * 100);
                }
                syncProgressService.broadcastProgress(task.getId());
            }
        }
    }

    public void executeObjectStorageBidirectionalSync(
            SyncTask task,
            SyncProgressDTO progress,
            CloudAccount account,
            StorageProviderClient client,
            String localPath,
            String cloudPath,
            String basePrefix
    ) throws Exception {
        Map<String, Path> localFiles = syncFilterService.scanLocalFilesWithPath(localPath, task);
        List<StorageObject> remoteFiles = listAllRemoteFiles(client, account, basePrefix);

        Map<String, StorageObject> remoteMap = new HashMap<>();
        for (StorageObject obj : remoteFiles) {
            String relative = objectStoragePathUtils.stripPrefix(obj.getKey(), basePrefix);
            if (!syncFilterService.shouldIncludeRemoteObject(relative, obj, task)) continue;
            remoteMap.putIfAbsent(relative, obj);
        }

        List<ObjectStorageOp> ops = new ArrayList<>();
        for (Map.Entry<String, Path> e : localFiles.entrySet()) {
            String relative = e.getKey();
            Path localFile = e.getValue();
            StorageObject remote = remoteMap.get(relative);
            if (remote == null) {
                ops.add(new ObjectStorageOp(ObjectStorageOpType.UPLOAD, relative, localFile, null));
                continue;
            }
            Long remoteSize = remote.getSize();
            long localSize = 0;
            try {
                localSize = Files.size(localFile);
            } catch (Exception ignored) {
            }
            if (remoteSize != null && localSize == remoteSize) {
                ops.add(new ObjectStorageOp(ObjectStorageOpType.SKIP, relative, localFile, remote));
                continue;
            }
            SyncTask.ConflictStrategy strategy = task.getConflictStrategy() != null ? task.getConflictStrategy() : SyncTask.ConflictStrategy.AUTO_RENAME;
            if (strategy == SyncTask.ConflictStrategy.OVERWRITE_CLOUD) {
                ops.add(new ObjectStorageOp(ObjectStorageOpType.CONFLICT_OVERWRITE_CLOUD, relative, localFile, remote));
            } else if (strategy == SyncTask.ConflictStrategy.KEEP_CLOUD) {
                ops.add(new ObjectStorageOp(ObjectStorageOpType.CONFLICT_KEEP_CLOUD, relative, localFile, remote));
            } else {
                ops.add(new ObjectStorageOp(ObjectStorageOpType.CONFLICT_AUTO_RENAME, relative, localFile, remote));
            }
        }
        for (Map.Entry<String, StorageObject> e : remoteMap.entrySet()) {
            String relative = e.getKey();
            if (!localFiles.containsKey(relative)) {
                ops.add(new ObjectStorageOp(ObjectStorageOpType.DOWNLOAD, relative, null, e.getValue()));
            }
        }

        progress.setPhase("SYNCING");
        progress.setTotalFiles(ops.size());
        progress.setProcessedFiles(0);
        progress.setProgressPercent(0);
        syncProgressService.broadcastProgress(task.getId());

        int processed = 0;
        for (ObjectStorageOp op : ops) {
            if (!syncConcurrencyService.isRunning(task.getId())) break;
            progress.setCurrentFile(op.relativePath());
            syncProgressService.broadcastProgress(task.getId());
            long start = System.currentTimeMillis();

            String fileName = Paths.get(op.relativePath()).getFileName().toString();
            try {
                switch (op.type()) {
                    case SKIP -> syncHistoryService.recordHistory(task.getId(), SyncHistory.OperationType.SKIP, fileName, localPath, cloudPath,
                            op.remoteObject() != null ? op.remoteObject().getSize() : null,
                            SyncHistory.OperationStatus.SKIPPED, "本地与云端大小一致，跳过", System.currentTimeMillis() - start);
                    case UPLOAD -> executeObjectStorageUploadOne(task, account, client, localPath, cloudPath, basePrefix, op.relativePath(), op.localFile(), start);
                    case DOWNLOAD -> executeObjectStorageDownloadOne(task, account, client, localPath, cloudPath, op.relativePath(), op.remoteObject(), start);
                    case CONFLICT_OVERWRITE_CLOUD -> {
                        syncHistoryService.recordHistory(task.getId(), SyncHistory.OperationType.CONFLICT_OVERWRITE_CLOUD, fileName, localPath, cloudPath,
                                safeSize(op.localFile()), SyncHistory.OperationStatus.SUCCESS, null, 0);
                        executeObjectStorageUploadOne(task, account, client, localPath, cloudPath, basePrefix, op.relativePath(), op.localFile(), start);
                    }
                    case CONFLICT_KEEP_CLOUD -> {
                        syncHistoryService.recordHistory(task.getId(), SyncHistory.OperationType.CONFLICT_KEEP_CLOUD, fileName, localPath, cloudPath,
                                op.remoteObject() != null ? op.remoteObject().getSize() : null, SyncHistory.OperationStatus.SUCCESS, null, 0);
                        executeObjectStorageDownloadOne(task, account, client, localPath, cloudPath, op.relativePath(), op.remoteObject(), start);
                    }
                    case CONFLICT_AUTO_RENAME -> {
                        boolean renamed = renameLocalConflictCopy(Paths.get(localPath, op.relativePath()), task.getId(), localPath, cloudPath);
                        if (!renamed) {
                            syncHistoryService.recordHistory(task.getId(), SyncHistory.OperationType.CONFLICT_AUTO_RENAME, fileName, localPath, cloudPath,
                                    safeSize(op.localFile()), SyncHistory.OperationStatus.FAILED, "冲突副本重命名失败", 0);
                        } else {
                            syncHistoryService.recordHistory(task.getId(), SyncHistory.OperationType.CONFLICT_AUTO_RENAME, fileName, localPath, cloudPath,
                                    safeSize(op.localFile()), SyncHistory.OperationStatus.SUCCESS, null, 0);
                        }
                        executeObjectStorageDownloadOne(task, account, client, localPath, cloudPath, op.relativePath(), op.remoteObject(), start);
                    }
                }
            } catch (Exception ex) {
                SyncHistory.OperationType opType = switch (op.type()) {
                    case DOWNLOAD, CONFLICT_KEEP_CLOUD, CONFLICT_AUTO_RENAME -> SyncHistory.OperationType.DOWNLOAD;
                    case UPLOAD, CONFLICT_OVERWRITE_CLOUD -> SyncHistory.OperationType.UPLOAD;
                    case SKIP -> SyncHistory.OperationType.SKIP;
                };
                syncHistoryService.recordHistory(task.getId(), opType, fileName, localPath, cloudPath,
                        op.remoteObject() != null ? op.remoteObject().getSize() : safeSize(op.localFile()),
                        SyncHistory.OperationStatus.FAILED, ex.getMessage(), System.currentTimeMillis() - start);
            }

            processed++;
            progress.setProcessedFiles(processed);
            if (progress.getTotalFiles() > 0) {
                progress.setProgressPercent((double) processed / progress.getTotalFiles() * 100);
            }
            syncProgressService.broadcastProgress(task.getId());
        }
    }

    public void executeObjectStorageUploadOne(
            SyncTask task,
            CloudAccount account,
            StorageProviderClient client,
            String localPath,
            String cloudPath,
            String basePrefix,
            String relativePath,
            Path filePath,
            long start
    ) throws Exception {
        if (filePath == null) return;
        String key = objectStoragePathUtils.joinObjectKey(basePrefix, relativePath);
        Long localSize = safeSize(filePath);
        try (InputStream raw = new BufferedInputStream(Files.newInputStream(filePath), 64 * 1024)) {
            InputStream in = raw;
            if (task.getUploadSpeedLimit() != null && task.getUploadSpeedLimit() > 0) {
                in = new RateLimitedInputStream(raw, task.getUploadSpeedLimit() * 1024, null);
            }
            client.uploadStream(account, in, localSize != null ? localSize : 0L, key);
        }
        syncHistoryService.recordHistory(task.getId(), SyncHistory.OperationType.UPLOAD, filePath.getFileName().toString(),
                localPath, cloudPath, localSize, SyncHistory.OperationStatus.SUCCESS, null, System.currentTimeMillis() - start);
    }

    public void executeObjectStorageDownloadOne(
            SyncTask task,
            CloudAccount account,
            StorageProviderClient client,
            String localPath,
            String cloudPath,
            String relativePath,
            StorageObject obj,
            long start
    ) throws Exception {
        if (obj == null || obj.getKey() == null) return;
        Path targetPath = Paths.get(localPath, relativePath);
        if (targetPath.getParent() != null) {
            Files.createDirectories(targetPath.getParent());
        }
        SyncFileLockService.markFileSyncing(targetPath.toString());
        try {
            client.downloadTo(account, obj.getKey(), targetPath);
        } finally {
            SyncFileLockService.markFileSyncComplete(targetPath.toString());
        }
        syncHistoryService.recordHistory(task.getId(), SyncHistory.OperationType.DOWNLOAD, targetPath.getFileName().toString(),
                localPath, cloudPath, obj.getSize(), SyncHistory.OperationStatus.SUCCESS, null, System.currentTimeMillis() - start);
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

    private Long safeSize(Path localFile) {
        if (localFile == null) return null;
        try {
            return Files.size(localFile);
        } catch (Exception e) {
            return null;
        }
    }

    private boolean renameLocalConflictCopy(Path original, Long taskId, String localPath, String cloudPath) {
        try {
            if (!Files.exists(original)) return true;
            Path conflictPath = buildConflictCopyPath(original);
            if (conflictPath.getParent() != null) {
                Files.createDirectories(conflictPath.getParent());
            }
            Files.move(original, conflictPath, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            syncHistoryService.recordHistory(taskId, SyncHistory.OperationType.RENAME, original.getFileName().toString(), localPath, cloudPath, null,
                    SyncHistory.OperationStatus.SUCCESS, "本地冲突副本: " + conflictPath.getFileName(), 0);
            return true;
        } catch (Exception e) {
            syncHistoryService.recordHistory(taskId, SyncHistory.OperationType.RENAME, original.getFileName().toString(), localPath, cloudPath, null,
                    SyncHistory.OperationStatus.FAILED, e.getMessage(), 0);
            return false;
        }
    }

    private Path buildConflictCopyPath(Path original) {
        String fileName = original.getFileName().toString();
        int dot = fileName.lastIndexOf('.');
        String base = dot > 0 ? fileName.substring(0, dot) : fileName;
        String ext = dot > 0 ? fileName.substring(dot) : "";
        String ts = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH-mm-ss"));
        String newName = base + " (冲突副本 " + ts + ")" + ext;
        return original.getParent() != null ? original.getParent().resolve(newName) : Paths.get(newName);
    }
}
