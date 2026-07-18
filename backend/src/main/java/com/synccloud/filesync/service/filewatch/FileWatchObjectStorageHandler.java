package com.synccloud.filesync.service.filewatch;

import com.synccloud.filesync.entity.CloudAccount;
import com.synccloud.filesync.entity.FileMetadataCache;
import com.synccloud.filesync.entity.SyncHistory;
import com.synccloud.filesync.entity.SyncTask;
import com.synccloud.filesync.repository.SyncHistoryRepository;
import com.synccloud.filesync.service.CloudAccountService;
import com.synccloud.filesync.service.ConflictDetectionService;
import com.synccloud.filesync.service.FileSyncService;
import com.synccloud.filesync.service.NetworkStatusService;
import com.synccloud.filesync.storage.StorageClientFactory;
import com.synccloud.filesync.storage.StorageObjectMetadata;
import com.synccloud.filesync.storage.StorageProviderClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 对象存储文件监控处理器
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FileWatchObjectStorageHandler implements FileWatchHandler {

    private final CloudAccountService cloudAccountService;
    private final StorageClientFactory storageClientFactory;
    private final NetworkStatusService networkStatusService;
    private final SyncHistoryRepository syncHistoryRepository;
    private final ConflictDetectionService conflictDetectionService;
    private final FileWatchConflictResolver conflictResolver;

    @Override
    public boolean supports(SyncTask task) {
        Long cloudAccountId = task.getCloudAccountId();
        String type = task.getCloudAccountType();
        if (type == null || type.isBlank()) {
            if (cloudAccountId == null) type = "CLOUD115";
            else if (Long.valueOf(-1L).equals(cloudAccountId)) type = "BAIDU_PAN";
            else type = "OBJECT_STORAGE";
        }
        return "OBJECT_STORAGE".equalsIgnoreCase(type);
    }

    @Override
    public void handleChanges(SyncTask task, Path basePath, List<FileWatchProcessableChange> changes) {
        CloudAccount cloudAccount = cloudAccountService.get(task.getCloudAccountId()).orElse(null);
        if (cloudAccount == null) {
            log.error("云账号不存在: {}", task.getCloudAccountId());
            return;
        }
        StorageProviderClient objectClient = storageClientFactory.get(cloudAccount.getProvider());
        String objectBasePrefix = normalizeObjectStoragePrefix(task.getCloudPath());

        for (FileWatchProcessableChange change : changes) {
            try {
                Path filePath = change.filePath;
                String relativePath = basePath.relativize(filePath).toString().replace("\\", "/");

                if (change.renameFrom != null) {
                    handleObjectStorageRename(task, cloudAccount, objectClient, objectBasePrefix, basePath, change.renameFrom, filePath);
                    continue;
                }

                if (change.kind == java.nio.file.StandardWatchEventKinds.ENTRY_DELETE) {
                    if (task.isDeleteSyncEnabled() && !task.isKeepCloudOnLocalDelete()) {
                        handleObjectStorageDelete(task, cloudAccount, objectClient, objectBasePrefix, relativePath, filePath);
                    }
                } else {
                    if (Files.exists(filePath)) {
                        handleObjectStorageUpload(task, cloudAccount, objectClient, objectBasePrefix, relativePath, filePath);
                    }
                }
            } catch (Exception e) {
                log.error("处理对象存储文件变化失败: {}", change.filePath, e);
            }
        }
    }

    private void handleObjectStorageRename(
            SyncTask task,
            CloudAccount account,
            StorageProviderClient client,
            String basePrefix,
            Path basePath,
            Path oldPath,
            Path newPath
    ) throws Exception {
        if (account == null || client == null) return;
        if (!networkStatusService.isOnline()) {
            log.info("网络离线，跳过对象存储重命名: {} -> {}", oldPath.getFileName(), newPath.getFileName());
            return;
        }
        String oldRelative = basePath.relativize(oldPath).toString().replace("\\", "/");
        String newRelative = basePath.relativize(newPath).toString().replace("\\", "/");
        String oldKey = joinObjectKey(basePrefix, oldRelative);
        String newKey = joinObjectKey(basePrefix, newRelative);
        if (oldKey.equals(newKey)) return;

        client.rename(account, oldKey, newKey);
        syncHistoryRepository.save(SyncHistory.builder()
                .syncTaskId(task.getId())
                .provider(account.getProvider())
                .cloudAccountId(account.getId())
                .operationType(SyncHistory.OperationType.RENAME)
                .fileName(newPath.getFileName().toString())
                .localPath(newPath.toString())
                .cloudPath(newKey)
                .fileSize(null)
                .status(SyncHistory.OperationStatus.SUCCESS)
                .errorMessage(null)
                .build());
        log.info("实时同步 - 对象存储重命名完成: {} -> {}", oldRelative, newRelative);
    }

    private void handleObjectStorageDelete(
            SyncTask task,
            CloudAccount account,
            StorageProviderClient client,
            String basePrefix,
            String relativePath,
            Path deletedPath
    ) throws Exception {
        if (account == null || client == null) return;
        if (!networkStatusService.isOnline()) {
            log.info("网络离线，跳过对象存储删除: {}", relativePath);
            return;
        }
        String key = joinObjectKey(basePrefix, relativePath);
        client.delete(account, Collections.singletonList(key));
        syncHistoryRepository.save(SyncHistory.builder()
                .syncTaskId(task.getId())
                .provider(account.getProvider())
                .cloudAccountId(account.getId())
                .operationType(SyncHistory.OperationType.DELETE_CLOUD)
                .fileName(deletedPath.getFileName().toString())
                .localPath(deletedPath.toString())
                .cloudPath(key)
                .fileSize(null)
                .status(SyncHistory.OperationStatus.SUCCESS)
                .errorMessage(null)
                .build());
        log.info("实时同步 - 对象存储删除完成: {}", relativePath);
    }

    private void handleObjectStorageUpload(
            SyncTask task,
            CloudAccount account,
            StorageProviderClient client,
            String basePrefix,
            String relativePath,
            Path filePath
    ) throws Exception {
        if (account == null || client == null) return;
        if (!networkStatusService.isOnline()) {
            log.info("网络离线，跳过对象存储上传: {}", relativePath);
            return;
        }
        String key = joinObjectKey(basePrefix, relativePath);
        Long localSize = null;
        try {
            localSize = Files.size(filePath);
        } catch (Exception ignored) {
        }

        StorageObjectMetadata remoteMeta = null;
        try {
            remoteMeta = client.head(account, key);
        } catch (Exception ignored) {
        }

        if (remoteMeta != null && remoteMeta.getSize() != null && localSize != null && remoteMeta.getSize().equals(localSize)) {
            syncHistoryRepository.save(SyncHistory.builder()
                    .syncTaskId(task.getId())
                    .provider(account.getProvider())
                    .cloudAccountId(account.getId())
                    .operationType(SyncHistory.OperationType.SKIP)
                    .fileName(filePath.getFileName().toString())
                    .localPath(filePath.toString())
                    .cloudPath(key)
                    .fileSize(localSize)
                    .status(SyncHistory.OperationStatus.SKIPPED)
                    .errorMessage("云端已存在且大小一致，跳过上传")
                    .build());
            return;
        }

        if (remoteMeta != null) {
            SyncTask.ConflictStrategy strategy = task.getConflictStrategy() != null ? task.getConflictStrategy() : SyncTask.ConflictStrategy.AUTO_RENAME;
            if (strategy == SyncTask.ConflictStrategy.KEEP_CLOUD) {
                FileSyncService.markFileSyncing(filePath.toString());
                try {
                    client.downloadTo(account, key, filePath);
                } finally {
                    FileSyncService.markFileSyncComplete(filePath.toString());
                }
                syncHistoryRepository.save(SyncHistory.builder()
                        .syncTaskId(task.getId())
                        .provider(account.getProvider())
                        .cloudAccountId(account.getId())
                        .operationType(SyncHistory.OperationType.CONFLICT_KEEP_CLOUD)
                        .fileName(filePath.getFileName().toString())
                        .localPath(filePath.toString())
                        .cloudPath(key)
                        .fileSize(remoteMeta.getSize())
                        .status(SyncHistory.OperationStatus.SUCCESS)
                        .errorMessage("检测到冲突，按策略保留云端版本覆盖本地")
                        .build());
                conflictDetectionService.updateMetadata(task.getId(), filePath, key, key, toCloudFileInfo(remoteMeta), FileMetadataCache.SyncDirection.DOWNLOAD);
                return;
            }
            if (strategy == SyncTask.ConflictStrategy.AUTO_RENAME) {
                String conflictKey = conflictResolver.generateObjectStorageConflictKey(key, client, account);
                client.rename(account, key, conflictKey);
                syncHistoryRepository.save(SyncHistory.builder()
                        .syncTaskId(task.getId())
                        .provider(account.getProvider())
                        .cloudAccountId(account.getId())
                        .operationType(SyncHistory.OperationType.CONFLICT_AUTO_RENAME)
                        .fileName(filePath.getFileName().toString())
                        .localPath(filePath.toString())
                        .cloudPath(key)
                        .fileSize(localSize)
                        .status(SyncHistory.OperationStatus.SUCCESS)
                        .errorMessage("云端旧对象重命名为: " + conflictKey)
                        .build());
            } else if (strategy == SyncTask.ConflictStrategy.OVERWRITE_CLOUD) {
                syncHistoryRepository.save(SyncHistory.builder()
                        .syncTaskId(task.getId())
                        .provider(account.getProvider())
                        .cloudAccountId(account.getId())
                        .operationType(SyncHistory.OperationType.CONFLICT_OVERWRITE_CLOUD)
                        .fileName(filePath.getFileName().toString())
                        .localPath(filePath.toString())
                        .cloudPath(key)
                        .fileSize(localSize)
                        .status(SyncHistory.OperationStatus.SUCCESS)
                        .errorMessage("检测到冲突，按策略覆盖云端")
                        .build());
            }
        }

        client.uploadFile(account, filePath, key);
        log.info("实时同步 - 对象存储上传完成: {}", relativePath);
        syncHistoryRepository.save(SyncHistory.builder()
                .syncTaskId(task.getId())
                .provider(account.getProvider())
                .cloudAccountId(account.getId())
                .operationType(SyncHistory.OperationType.UPLOAD)
                .fileName(filePath.getFileName().toString())
                .localPath(filePath.toString())
                .cloudPath(key)
                .fileSize(localSize)
                .status(SyncHistory.OperationStatus.SUCCESS)
                .errorMessage(null)
                .build());
        conflictDetectionService.updateMetadata(task.getId(), filePath, key, key, null, FileMetadataCache.SyncDirection.UPLOAD);
    }

    private Map<String, Object> toCloudFileInfo(StorageObjectMetadata meta) {
        if (meta == null) return null;
        Map<String, Object> m = new HashMap<>();
        if (meta.getEtag() != null) m.put("sha1", meta.getEtag());
        if (meta.getSize() != null) m.put("fs", meta.getSize());
        if (meta.getLastModified() != null) {
            long ts = meta.getLastModified().atZone(ZoneId.systemDefault()).toEpochSecond();
            m.put("upt", ts);
        }
        return m;
    }

    private String normalizeObjectStoragePrefix(String cloudPath) {
        if (cloudPath == null) return "";
        String p = cloudPath.trim();
        if (p.startsWith("/")) p = p.substring(1);
        if (p.isEmpty()) return "";
        if (p.endsWith("/")) p = p.substring(0, p.length() - 1);
        return p;
    }

    private String joinObjectKey(String basePrefix, String relativePath) {
        String rel = relativePath != null ? relativePath.replace("\\", "/") : "";
        if (rel.startsWith("/")) rel = rel.substring(1);
        if (basePrefix == null || basePrefix.isBlank()) return rel;
        if (rel.isBlank()) return basePrefix;
        return basePrefix + "/" + rel;
    }
}
