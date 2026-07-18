package com.synccloud.filesync.service;

import com.synccloud.filesync.dto.SyncPreviewDTO;
import com.synccloud.filesync.dto.SyncProgressDTO;
import com.synccloud.filesync.dto.SyncStatsDTO;
import com.synccloud.filesync.dto.SyncTaskDTO;
import com.synccloud.filesync.entity.FileFilterList;
import com.synccloud.filesync.entity.SyncHistory;
import com.synccloud.filesync.entity.SyncTask;
import com.synccloud.filesync.service.sync.SyncBlacklistService;
import com.synccloud.filesync.service.sync.SyncConcurrencyService;
import com.synccloud.filesync.service.sync.SyncExecutionService;
import com.synccloud.filesync.service.sync.SyncHistoryService;
import com.synccloud.filesync.service.sync.SyncPauseResumeService;
import com.synccloud.filesync.service.sync.SyncPreviewService;
import com.synccloud.filesync.service.sync.SyncProgressService;
import com.synccloud.filesync.service.sync.SyncStatsExportService;
import com.synccloud.filesync.service.sync.SyncTaskService;
import com.synccloud.filesync.service.sync.engine.BaiduSyncEngine;
import com.synccloud.filesync.service.sync.engine.ObjectStorageSyncEngine;
import com.synccloud.filesync.service.sync.engine.SyncDownloadExecutor;
import com.synccloud.filesync.service.sync.engine.SyncEngine;
import com.synccloud.filesync.service.sync.engine.SyncFileOperationResolver;
import com.synccloud.filesync.service.util.SyncFileLockService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 文件同步引擎服务
 * <p>
 * 已重构为薄门面（Facade），所有业务逻辑委托给 com.synccloud.filesync.service.sync 与
 * com.synccloud.filesync.service.sync.engine 包下的专用服务。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FileSyncService {

    private final SyncTaskService syncTaskService;
    private final SyncExecutionService syncExecutionService;
    private final SyncProgressService syncProgressService;
    private final SyncPauseResumeService syncPauseResumeService;
    private final SyncConcurrencyService syncConcurrencyService;
    private final SyncBlacklistService syncBlacklistService;
    private final SyncPreviewService syncPreviewService;
    private final SyncStatsExportService syncStatsExportService;
    private final SyncHistoryService syncHistoryService;
    private final SyncEngine syncEngine;
    private final BaiduSyncEngine baiduSyncEngine;
    private final ObjectStorageSyncEngine objectStorageSyncEngine;
    private final SyncFileOperationResolver syncFileOperationResolver;
    private final SyncDownloadExecutor syncDownloadExecutor;

    // ================== 初始化 ==================

    @jakarta.annotation.PostConstruct
    public void init() {
        syncExecutionService.init();
    }

    // ================== 静态文件锁方法 ==================

    public static boolean isFileSyncing(String filePath) {
        return SyncFileLockService.isFileSyncing(filePath);
    }

    public static void markFileSyncing(String filePath) {
        SyncFileLockService.markFileSyncing(filePath);
    }

    public static void markFileSyncComplete(String filePath) {
        SyncFileLockService.markFileSyncComplete(filePath);
    }

    // ================== 同步任务 CRUD ==================

    @Transactional
    public SyncTask createSyncTask(SyncTaskDTO dto) {
        return syncTaskService.createSyncTask(dto);
    }

    @Transactional
    public SyncTask updateSyncTask(Long id, SyncTaskDTO dto) {
        return syncTaskService.updateSyncTask(id, dto);
    }

    public List<SyncTask> getAllTasks() {
        return syncTaskService.getAllTasks();
    }

    public Optional<SyncTask> getTask(Long id) {
        return syncTaskService.getTask(id);
    }

    @Transactional
    public void deleteTask(Long id) {
        syncTaskService.deleteTask(id);
    }

    public String getTaskDisplayName(Long taskId) {
        return syncTaskService.getTaskDisplayName(taskId);
    }

    // ================== 同步执行 ==================

    @Async
    public void startSync(Long taskId) {
        syncExecutionService.startSync(taskId);
    }

    @Async
    public void startSync(Long taskId, LocalDateTime nextSyncTime) {
        syncExecutionService.startSync(taskId, nextSyncTime);
    }

    // ================== 引擎委托（文件夹/文件操作） ==================

    public boolean downloadFolderByPickCode(String cloudPath, String localPath, boolean extract) {
        return syncEngine.downloadFolderByPickCode(cloudPath, localPath, extract);
    }

    public Map<String, Object> getFolderInfo(String cloudPath) {
        return syncEngine.getFolderInfo(cloudPath);
    }

    public List<Map<String, Object>> getFolderFiles(String cloudPath) {
        return syncEngine.getFolderFiles(cloudPath);
    }

    public List<Map<String, Object>> getFolderFiles(String cloudPath, Long cloudAccountId) {
        return syncEngine.getFolderFiles(cloudPath, cloudAccountId);
    }

    public Map<String, Object> computeSelectionStats(Map<String, Object> req) {
        return syncEngine.computeSelectionStats(req);
    }

    // ================== 暂停/恢复 ==================

    public void pauseSync(Long taskId) {
        syncPauseResumeService.pauseSync(taskId);
    }

    public void stopSync(Long taskId) {
        syncPauseResumeService.stopSync(taskId);
    }

    public Set<Long> getPausedTaskIds() {
        return syncPauseResumeService.getPausedTaskIds();
    }

    // ================== 进度 ==================

    public void updateProgress(SyncProgressDTO progress, int processed, String currentFile) {
        syncProgressService.updateProgress(progress, processed, currentFile);
    }

    public void broadcastProgress(Long taskId) {
        syncProgressService.broadcastProgress(taskId);
    }

    public SyncProgressDTO getProgress(Long taskId) {
        return syncProgressService.getProgress(taskId);
    }

    public List<SyncProgressDTO> getAllRunningProgress() {
        return syncProgressService.getAllRunningProgress();
    }

    // ================== 历史记录 ==================

    @Transactional
    public void recordHistory(Long taskId, SyncHistory.OperationType type, String fileName, String localPath,
                              String cloudPath, Long fileSize, SyncHistory.OperationStatus status,
                              String errorMessage, long durationMs) {
        syncHistoryService.recordHistory(taskId, type, fileName, localPath, cloudPath, fileSize, status, errorMessage, durationMs);
    }

    public void recordAccountIssuePause(Long taskId, String reason, String errorCode, String captchaUrl) {
        syncHistoryService.recordAccountIssuePause(taskId, reason, errorCode, captchaUrl);
    }

    // ================== 黑白名单 ==================

    @Transactional
    public void addToBlacklist(String fileId, String pickCode, String fileName, Long taskId, String reason) {
        syncBlacklistService.addToBlacklist(fileId, pickCode, fileName, taskId, reason);
    }

    @Transactional
    public void addToWhitelist(String fileId, String pickCode, String fileName, Long taskId, String reason) {
        syncBlacklistService.addToWhitelist(fileId, pickCode, fileName, taskId, reason);
    }

    public List<FileFilterList> getBlacklist(String keyword, String startDate, String endDate) {
        return syncBlacklistService.getBlacklist(keyword, startDate, endDate);
    }

    public List<FileFilterList> getWhitelist(String keyword, String startDate, String endDate) {
        return syncBlacklistService.getWhitelist(keyword, startDate, endDate);
    }

    public List<FileFilterList> getBlacklist() {
        return syncBlacklistService.getBlacklist();
    }

    public List<FileFilterList> getWhitelist() {
        return syncBlacklistService.getWhitelist();
    }

    @Transactional
    public void removeFromFilterList(Long id) {
        syncBlacklistService.removeFromFilterList(id);
    }

    @Transactional
    public int batchRemoveBlacklistByFileIds(List<String> fileIds) {
        return syncBlacklistService.batchRemoveBlacklistByFileIds(fileIds);
    }

    public long getTotalSyncedBytes() {
        return syncBlacklistService.getTotalSyncedBytes();
    }

    public List<FileFilterList> getBlacklistByTaskId(Long taskId) {
        return syncBlacklistService.getBlacklistByTaskId(taskId);
    }

    public List<FileFilterList> getWhitelistByTaskId(Long taskId) {
        return syncBlacklistService.getWhitelistByTaskId(taskId);
    }

    public Set<String> buildBlacklistForTask(Long taskId) {
        return syncBlacklistService.buildBlacklistForTask(taskId);
    }

    public boolean downloadBlacklistFile(Long filterListId, String localPath) {
        return syncBlacklistService.downloadBlacklistFile(filterListId, localPath);
    }

    // ================== 预览 ==================

    public SyncPreviewDTO previewSync(Long taskId) {
        return syncPreviewService.previewSync(taskId);
    }

    // ================== 统计 ==================

    public SyncStatsDTO getSyncStats(Long taskId, String granularity) {
        return syncStatsExportService.getSyncStats(taskId, granularity);
    }

    public SyncStatsDTO.OverallSummary getOverallSummary() {
        return syncStatsExportService.getOverallSummary();
    }

    public SyncStatsDTO.OverallSummary getOverallSummary(Long taskId) {
        return syncStatsExportService.getOverallSummary(taskId);
    }

    // ================== 并发控制 ==================

    public boolean tryAcquireSyncPermit() {
        return syncConcurrencyService.tryAcquireSyncPermit();
    }

    public void releaseSyncPermit() {
        syncConcurrencyService.releaseSyncPermit();
    }

    public void setMaxConcurrentTasks(int max) {
        syncConcurrencyService.setMaxConcurrentTasks(max);
    }

    public int getMaxConcurrentTasks() {
        return syncConcurrencyService.getMaxConcurrentTasks();
    }

    public int getCurrentRunningTasks() {
        return syncConcurrencyService.getCurrentRunningTasks();
    }

    public Map<String, Object> getConcurrencyStatus() {
        return syncConcurrencyService.getConcurrencyStatus();
    }

    // ================== 导入/导出 ==================

    public String exportAllTasks() {
        return syncStatsExportService.exportAllTasks();
    }

    public String exportTask(Long taskId) {
        return syncStatsExportService.exportTask(taskId);
    }

    @Transactional
    public int importTasks(String jsonConfig) {
        return syncStatsExportService.importTasks(jsonConfig);
    }

    // ================== 已弃用的内部类（保留用于向后兼容） ==================

    @Deprecated /** @deprecated 使用 {@link com.synccloud.filesync.model.sync.SyncPausedContext} */
    private static class PausedContext { public PausedContext() {} }

    @Deprecated /** @deprecated 使用 {@link com.synccloud.filesync.model.sync.SyncTransferStats} */
    private static class TransferStats { public TransferStats() {} }

    @Deprecated /** @deprecated 使用 {@link com.synccloud.filesync.model.sync.SyncFileOperation} */
    private static class FileOperation {
        FileOperation(String type, String fileName, String relativePath, Path localPath, Map<String, Object> cloudFile, long fileSize) {}
    }

    @Deprecated /** @deprecated 已移除，不再使用 */
    private static class DownloadResult {
        DownloadResult(FileOperation op, SyncHistory.OperationStatus status, String errorMessage, long duration) {}
    }

    @Deprecated /** @deprecated 使用 {@link com.synccloud.filesync.model.sync.SyncHistoryCloudInfo} */
    private static class SyncHistoryCloudInfo {
        private SyncHistoryCloudInfo(com.synccloud.filesync.storage.StorageProvider provider, Long cloudAccountId) {}
    }

    @Deprecated /** @deprecated 使用 {@link com.synccloud.filesync.model.baidu.BaiduRemoteFile} */
    private static final class BaiduRemoteFile {
        private BaiduRemoteFile(String fsId, String path, String fileName, long size, long mtime) {}
    }

    @Deprecated /** @deprecated 使用 {@link com.synccloud.filesync.model.objectstorage.ObjectStorageOpType} */
    private enum ObjectStorageOpType { UPLOAD, DOWNLOAD, SKIP, CONFLICT_AUTO_RENAME, CONFLICT_OVERWRITE_CLOUD, CONFLICT_KEEP_CLOUD }

    @Deprecated /** @deprecated 使用 {@link com.synccloud.filesync.model.objectstorage.ObjectStorageOp} */
    private record ObjectStorageOp(ObjectStorageOpType type, String relativePath, Path localFile, com.synccloud.filesync.storage.StorageObject remoteObject) { }
}
