package com.synccloud.filesync.service.filewatch;

import com.synccloud.filesync.client.Cloud115ApiClient;
import com.synccloud.filesync.entity.ConflictHistory;
import com.synccloud.filesync.entity.FileMetadataCache;
import com.synccloud.filesync.entity.SyncHistory;
import com.synccloud.filesync.entity.SyncTask;
import com.synccloud.filesync.repository.ConflictHistoryRepository;
import com.synccloud.filesync.repository.FileMetadataCacheRepository;
import com.synccloud.filesync.repository.SyncHistoryRepository;
import com.synccloud.filesync.service.ConflictDetectionService;
import com.synccloud.filesync.service.ConflictResolutionService;
import com.synccloud.filesync.service.DirectoryCacheService;
import com.synccloud.filesync.service.DirectoryTreeCacheService;
import com.synccloud.filesync.service.NetworkStatusService;
import com.synccloud.filesync.service.OfflineOperationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 115网盘文件监控处理器
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FileWatch115Handler implements FileWatchHandler {

    private final Cloud115ApiClient apiClient;
    private final DirectoryCacheService directoryCacheService;
    private final DirectoryTreeCacheService treeCacheService;
    private final NetworkStatusService networkStatusService;
    private final OfflineOperationService offlineOperationService;
    private final ConflictDetectionService conflictDetectionService;
    private final ConflictResolutionService conflictResolutionService;
    private final ConflictHistoryRepository conflictHistoryRepository;
    private final FileMetadataCacheRepository metadataCacheRepository;
    private final SyncHistoryRepository syncHistoryRepository;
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
        return !"BAIDU_PAN".equalsIgnoreCase(type) && !"OBJECT_STORAGE".equalsIgnoreCase(type);
    }

    @Override
    public void handleChanges(SyncTask task, Path basePath, List<FileWatchProcessableChange> changes) {
        String cloudDirId = directoryCacheService.getDirectoryId(task.getCloudPath());
        if (cloudDirId == null) {
            log.error("找不到云端目录: {}", task.getCloudPath());
            return;
        }

        for (FileWatchProcessableChange change : changes) {
            try {
                Path filePath = change.filePath;
                String relativePath = basePath.relativize(filePath).toString().replace("\\", "/");
                String fileName = filePath.getFileName().toString();

                if (change.renameFrom != null) {
                    log.info("实时同步 - 文件重命名: {} -> {} (任务: {})",
                            change.renameFrom.getFileName(), fileName, task.getTaskName());
                    handleFileRename(task, cloudDirId, change.renameFrom, filePath, relativePath);
                    continue;
                }

                if (change.kind == java.nio.file.StandardWatchEventKinds.ENTRY_DELETE) {
                    if (task.isDeleteSyncEnabled() && !task.isKeepCloudOnLocalDelete()) {
                        handleFileDelete(task, cloudDirId, fileName, relativePath);
                    }
                } else {
                    if (Files.exists(filePath)) {
                        handleFileUpload(task, cloudDirId, filePath, relativePath, task.getUploadSpeedLimit());
                    }
                }
            } catch (Exception e) {
                log.error("处理115文件变化失败: {}", change.filePath, e);
            }
        }
    }

    private void handleFileRename(SyncTask task, String cloudDirId, Path oldPath, Path newPath, String relativePath) throws Exception {
        String oldFileName = oldPath.getFileName().toString();
        String newFileName = newPath.getFileName().toString();

        log.info("实时同步 - 重命名文件: {} -> {} (任务: {})", oldFileName, newFileName, task.getTaskName());

        String targetDirId = cloudDirId;
        if (relativePath.contains("/")) {
            String dirPath = relativePath.substring(0, relativePath.lastIndexOf("/"));
            targetDirId = ensureCloudDirectory(cloudDirId, dirPath);
        }

        if (!networkStatusService.isOnline()) {
            log.info("网络离线，记录重命名操作到离线队列: {} -> {}", oldFileName, newFileName);
            offlineOperationService.recordRename(
                    task.getId(),
                    oldFileName,
                    newFileName,
                    task.getCloudPath() + "/" + relativePath,
                    targetDirId
            );
            return;
        }

        List<Map<String, Object>> files = apiClient.getFileList(targetDirId, 100, 0, null);
        String oldFileId = null;
        for (Map<String, Object> file : files) {
            if (oldFileName.equals(file.get("fn")) && "1".equals(String.valueOf(file.get("fc")))) {
                oldFileId = (String) file.get("fid");
                break;
            }
        }

        if (oldFileId != null) {
            boolean renamed = apiClient.renameFile(oldFileId, newFileName);
            if (renamed) {
                treeCacheService.markDirectoryDirty(targetDirId);
                log.info("实时同步 - 云端文件重命名成功: {} -> {}", oldFileName, newFileName);
                return;
            }
        }

        log.warn("云端重命名失败，使用删除+上传方式: {} -> {}", oldFileName, newFileName);
        if (oldFileId != null) {
            apiClient.deleteFiles(Collections.singletonList(oldFileId));
            treeCacheService.markDirectoryDirty(targetDirId);
        }
        handleFileUpload(task, cloudDirId, newPath, relativePath, task.getUploadSpeedLimit());
    }

    private void handleFileUpload(SyncTask task, String cloudDirId, Path filePath, String relativePath, Long speedLimit) throws Exception {
        String fileName = filePath.getFileName().toString();
        log.info("实时同步 - 上传文件: {} (任务: {})", relativePath, task.getTaskName());

        String targetDirId = cloudDirId;
        if (relativePath.contains("/")) {
            String dirPath = relativePath.substring(0, relativePath.lastIndexOf("/"));
            targetDirId = ensureCloudDirectory(cloudDirId, dirPath);
        }

        if (!networkStatusService.isOnline()) {
            log.info("网络离线，记录上传操作到离线队列: {}", fileName);
            offlineOperationService.recordUpload(
                    task.getId(),
                    filePath,
                    targetDirId,
                    task.getCloudPath() + "/" + relativePath
            );
            return;
        }

        List<Map<String, Object>> existingFiles = apiClient.getFileList(targetDirId, 100, 0, null);
        Map<String, Object> existingCloudFile = null;
        for (Map<String, Object> file : existingFiles) {
            if (fileName.equals(file.get("fn")) && "1".equals(String.valueOf(file.get("fc")))) {
                existingCloudFile = file;
                break;
            }
        }

        if (existingCloudFile != null) {
            SyncTask.ConflictStrategy taskStrategy = task.getConflictStrategy();
            ConflictResolutionService.ConflictStrategy resolutionStrategy =
                    taskStrategy != null
                            ? ConflictResolutionService.ConflictStrategy.valueOf(taskStrategy.name())
                            : ConflictResolutionService.ConflictStrategy.AUTO_RENAME;

            if (resolutionStrategy == ConflictResolutionService.ConflictStrategy.AUTO_RENAME) {
                ConflictDetectionService.ConflictDetectionResult conflictResult =
                        conflictDetectionService.detectConflict(task.getId(), filePath, existingCloudFile);
                if (conflictResult != null && !conflictResult.isNeedsSync()) {
                    log.info("实时同步 - 文件未变化，跳过上传: {}", relativePath);
                    return;
                }
                FileMetadataCache.ConflictType conflictType = conflictResult != null && conflictResult.isHasConflict()
                        ? conflictResult.getConflictType()
                        : null;
                if (conflictType != null) {
                    conflictDetectionService.markAsConflict(task.getId(), filePath, conflictType);
                }

                String fileId = existingCloudFile.get("fid") != null ? String.valueOf(existingCloudFile.get("fid")) : null;
                if (fileId == null || fileId.isEmpty()) {
                    throw new RuntimeException("云端旧文件缺少fid，无法重命名");
                }

                String conflictCloudName = conflictResolver.generateCloudConflictFileName(fileName, existingFiles);
                boolean renamed = apiClient.renameFile(fileId, conflictCloudName);
                if (!renamed) {
                    syncHistoryRepository.save(SyncHistory.builder()
                            .syncTaskId(task.getId())
                            .operationType(SyncHistory.OperationType.CONFLICT_AUTO_RENAME)
                            .fileName(fileName)
                            .localPath(filePath.toString())
                            .cloudPath(task.getCloudPath() + "/" + relativePath)
                            .fileSize(null)
                            .status(SyncHistory.OperationStatus.FAILED)
                            .errorMessage("云端旧文件重命名失败")
                            .build());
                    conflictHistoryRepository.save(ConflictHistory.builder()
                            .syncTaskId(task.getId())
                            .fileName(fileName)
                            .localPath(filePath.toString())
                            .cloudPath(task.getCloudPath() + "/" + relativePath)
                            .cloudFileId(fileId)
                            .conflictType(conflictType)
                            .strategy(ConflictHistory.ConflictStrategy.AUTO_RENAME)
                            .success(false)
                            .message("云端旧文件重命名失败")
                            .build());
                    throw new RuntimeException("云端旧文件重命名失败");
                }

                treeCacheService.markDirectoryDirty(targetDirId);

                String uploadedFileId = apiClient.uploadFile(filePath, targetDirId, null, speedLimit);
                treeCacheService.markDirectoryDirty(targetDirId);
                log.info("实时同步 - 文件上传完成: {}", relativePath);

                conflictDetectionService.updateMetadata(
                        task.getId(),
                        filePath,
                        task.getCloudPath() + "/" + relativePath,
                        uploadedFileId,
                        null,
                        FileMetadataCache.SyncDirection.UPLOAD
                );

                if (conflictType != null) {
                    metadataCacheRepository.findBySyncTaskIdAndLocalPath(task.getId(), filePath.toString())
                            .ifPresent(cache -> conflictDetectionService.resolveConflict(cache.getId()));
                }

                conflictHistoryRepository.save(ConflictHistory.builder()
                        .syncTaskId(task.getId())
                        .fileName(fileName)
                        .localPath(filePath.toString())
                        .cloudPath(task.getCloudPath() + "/" + relativePath)
                        .cloudFileId(uploadedFileId)
                        .conflictType(conflictType)
                        .strategy(ConflictHistory.ConflictStrategy.AUTO_RENAME)
                        .success(true)
                        .message("云端旧文件重命名为: " + conflictCloudName + "，本地文件已上传")
                        .build());

                Long size = null;
                try {
                    if (Files.exists(filePath)) {
                        size = Files.size(filePath);
                    }
                } catch (Exception ignored) {
                }
                syncHistoryRepository.save(SyncHistory.builder()
                        .syncTaskId(task.getId())
                        .operationType(SyncHistory.OperationType.CONFLICT_AUTO_RENAME)
                        .fileName(fileName)
                        .localPath(filePath.toString())
                        .cloudPath(task.getCloudPath() + "/" + relativePath)
                        .fileSize(size)
                        .status(SyncHistory.OperationStatus.SUCCESS)
                        .errorMessage("云端旧文件重命名为: " + conflictCloudName + "，本地文件已上传")
                        .build());
                return;
            }

            ConflictDetectionService.ConflictDetectionResult conflictResult =
                    conflictDetectionService.detectConflict(task.getId(), filePath, existingCloudFile);
            if (conflictResult != null && conflictResult.isHasConflict()) {
                conflictDetectionService.markAsConflict(task.getId(), filePath, conflictResult.getConflictType());
                ConflictResolutionService.ConflictResolutionResult resolutionResult =
                        conflictResolutionService.resolveConflict(task.getId(), filePath, existingCloudFile, resolutionStrategy, targetDirId);
                if (resolutionResult == null || !resolutionResult.isSuccess()) {
                    throw new RuntimeException(resolutionResult != null ? resolutionResult.getErrorMessage() : "冲突处理失败");
                }
                return;
            }

            String fileId = existingCloudFile.get("fid") != null ? String.valueOf(existingCloudFile.get("fid")) : null;
            if (fileId != null && !fileId.isEmpty()) {
                log.info("删除云端旧文件: {}", fileName);
                apiClient.deleteFiles(Collections.singletonList(fileId));
                treeCacheService.markDirectoryDirty(targetDirId);
            }
        }

        String uploadedFileId = apiClient.uploadFile(filePath, targetDirId, null, speedLimit);
        treeCacheService.markDirectoryDirty(targetDirId);
        log.info("实时同步 - 文件上传完成: {}", relativePath);

        conflictDetectionService.updateMetadata(
                task.getId(),
                filePath,
                task.getCloudPath() + "/" + relativePath,
                uploadedFileId,
                null,
                FileMetadataCache.SyncDirection.UPLOAD
        );
    }

    private void handleFileDelete(SyncTask task, String cloudDirId, String fileName, String relativePath) throws Exception {
        log.info("实时同步 - 删除文件: {} (任务: {})", relativePath, task.getTaskName());

        String targetDirId = cloudDirId;
        if (relativePath.contains("/")) {
            String dirPath = relativePath.substring(0, relativePath.lastIndexOf("/"));
            String[] parts = dirPath.split("/");
            for (String part : parts) {
                List<Map<String, Object>> dirs = apiClient.getDirectories(targetDirId);
                boolean found = false;
                for (Map<String, Object> dir : dirs) {
                    if (part.equals(dir.get("fn"))) {
                        targetDirId = (String) dir.get("fid");
                        found = true;
                        break;
                    }
                }
                if (!found) {
                    log.warn("找不到目录: {}", dirPath);
                    return;
                }
            }
        }

        if (!networkStatusService.isOnline()) {
            log.info("网络离线，记录删除操作到离线队列: {}", fileName);
            offlineOperationService.recordDeleteCloud(
                    task.getId(),
                    fileName,
                    task.getCloudPath() + "/" + relativePath,
                    targetDirId
            );
            return;
        }

        List<Map<String, Object>> files = apiClient.getFileList(targetDirId, 100, 0, null);
        for (Map<String, Object> file : files) {
            if (fileName.equals(file.get("fn")) && "1".equals(String.valueOf(file.get("fc")))) {
                String fileId = (String) file.get("fid");
                apiClient.deleteFiles(Collections.singletonList(fileId));
                treeCacheService.markDirectoryDirty(targetDirId);
                log.info("实时同步 - 云端文件已删除: {}", relativePath);
                return;
            }
        }

        log.warn("实时同步 - 云端未找到文件: {}", relativePath);
    }

    private String ensureCloudDirectory(String parentDirId, String relativeDirPath) throws Exception {
        if (relativeDirPath == null || relativeDirPath.isEmpty()) {
            return parentDirId;
        }

        String[] parts = relativeDirPath.split("/");
        String currentParentId = parentDirId;

        for (String dirName : parts) {
            if (dirName.isEmpty()) continue;

            List<Map<String, Object>> dirs = apiClient.getDirectories(currentParentId);
            String existingDirId = null;
            for (Map<String, Object> dir : dirs) {
                if (dirName.equals(dir.get("fn"))) {
                    existingDirId = (String) dir.get("fid");
                    break;
                }
            }

            if (existingDirId != null) {
                currentParentId = existingDirId;
            } else {
                String newDirId = apiClient.createDirectory(currentParentId, dirName);
                if (newDirId == null) {
                    throw new RuntimeException("创建云端目录失败: " + dirName);
                }
                treeCacheService.markDirectoryDirty(currentParentId);
                currentParentId = newDirId;
            }
        }

        return currentParentId;
    }
}
