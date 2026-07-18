package com.synccloud.filesync.service.sync.engine;

import com.synccloud.filesync.dto.SyncProgressDTO;
import com.synccloud.filesync.entity.FileMetadataCache;
import com.synccloud.filesync.entity.SyncHistory;
import com.synccloud.filesync.entity.SyncTask;
import com.synccloud.filesync.model.sync.SyncFileOperation;
import com.synccloud.filesync.service.ConflictDetectionService;
import com.synccloud.filesync.service.sync.SyncHistoryService;
import com.synccloud.filesync.service.sync.SyncProgressService;
import com.synccloud.filesync.service.util.SyncFileLockService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 同步文件操作解析器
 * 职责：解析同步任务到具体的文件操作列表，处理目标路径、空文件等
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SyncFileOperationResolver {

    private final SyncProgressService syncProgressService;
    private final SyncHistoryService syncHistoryService;
    private final ConflictDetectionService conflictDetectionService;

    public Path resolveTargetPath(String localPath, SyncFileOperation op) {
        if (op.relativePath != null && op.relativePath.contains("/")) {
            return Paths.get(localPath, op.relativePath);
        }
        return Paths.get(localPath, op.fileName);
    }

    public void handleZeroSizeDownload(SyncTask task, SyncFileOperation op, String localPath, String cloudPath,
                                        SyncProgressDTO progress, AtomicInteger processedCount) {
        long startTimeZero = System.currentTimeMillis();
        SyncHistory.OperationStatus statusZero = SyncHistory.OperationStatus.SUCCESS;
        String errorZero = null;
        Path targetPathZero = resolveTargetPath(localPath, op);
        try {
            Files.createDirectories(targetPathZero.getParent());
            SyncFileLockService.markFileSyncing(targetPathZero.toString());
            if (Files.exists(targetPathZero)) {
                try (var os = Files.newOutputStream(targetPathZero)) { /* truncate to zero */ }
            } else {
                Files.createFile(targetPathZero);
            }
            if (op.cloudFile != null) {
                String cloudFileId = op.cloudFile.get("fid") != null ? String.valueOf(op.cloudFile.get("fid")) : null;
                conflictDetectionService.updateMetadata(
                        task.getId(), targetPathZero,
                        cloudPath != null ? (cloudPath + "/" + op.relativePath) : null,
                        cloudFileId, op.cloudFile, FileMetadataCache.SyncDirection.DOWNLOAD);
            }
        } catch (Exception e) {
            statusZero = SyncHistory.OperationStatus.FAILED;
            errorZero = e.getMessage();
        } finally {
            try { SyncFileLockService.markFileSyncComplete(targetPathZero.toString()); } catch (Exception ignored) {}
        }
        int processedZero = processedCount.incrementAndGet();
        progress.setProcessedFiles(processedZero);
        syncProgressService.broadcastProgress(task.getId());
        long durationZero = System.currentTimeMillis() - startTimeZero;
        syncHistoryService.recordHistory(task.getId(), SyncHistory.OperationType.DOWNLOAD,
                op.fileName, localPath, cloudPath, op.fileSize,
                statusZero, errorZero, durationZero);
    }

    public Long safeSize(Path localFile) {
        if (localFile == null) return null;
        try {
            return Files.size(localFile);
        } catch (Exception e) {
            return null;
        }
    }
}
