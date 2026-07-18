package com.synccloud.filesync.service.sync;

import com.synccloud.filesync.config.SyncProperties;
import com.synccloud.filesync.dto.SyncTaskDTO;
import com.synccloud.filesync.entity.SyncTask;
import com.synccloud.filesync.repository.FileMetadataCacheRepository;
import com.synccloud.filesync.repository.SyncHistoryRepository;
import com.synccloud.filesync.repository.SyncTaskRepository;
import com.synccloud.filesync.service.CloudAccountService;
import com.synccloud.filesync.storage.StorageClientFactory;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

/**
 * 同步任务CRUD服务
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SyncTaskService {

    private final SyncTaskRepository taskRepository;
    private final CloudAccountService cloudAccountService;
    private final SyncProperties syncProperties;
    private final StorageClientFactory storageClientFactory;
    private final FileMetadataCacheRepository metadataCacheRepository;
    private final SyncHistoryRepository historyRepository;
    private final SyncProgressService syncProgressService;
    private final SyncConcurrencyService syncConcurrencyService;

    /**
     * 创建同步任务
     */
    @Transactional
    public SyncTask createSyncTask(SyncTaskDTO dto) {
        SyncTask task = SyncTask.builder()
                .taskName(dto.getTaskName())
                .localPath(dto.getLocalPath())
                .cloudPath(dto.getCloudPath())
                .cloudAccountId(dto.getCloudAccountId())
                .cloudAccountType(dto.getCloudAccountType())
                .executionMode(dto.getExecutionMode() != null ? dto.getExecutionMode() : SyncTask.ExecutionMode.SERVER)
                .syncDirection(dto.getSyncDirection())
                .syncFrequency(dto.getSyncFrequency())
                .cronExpression(dto.getCronExpression())
                .deleteSyncEnabled(dto.isDeleteSyncEnabled())
                .keepCloudOnLocalDelete(dto.isKeepCloudOnLocalDelete())
                .enabled(dto.isEnabled())
                .fileTypeFilter(dto.getFileTypeFilter() != null ? String.join(",", dto.getFileTypeFilter()) : null)
                .customExtensions(dto.getCustomExtensions() != null ? String.join(",", dto.getCustomExtensions()) : null)
                .excludeFileTypeFilter(dto.getExcludeFileTypeFilter() != null ? String.join(",", dto.getExcludeFileTypeFilter()) : null)
                .excludeCustomExtensions(dto.getExcludeCustomExtensions() != null ? String.join(",", dto.getExcludeCustomExtensions()) : null)
                .downloadThreads(dto.getDownloadThreads() != null ? dto.getDownloadThreads() : 2)
                .downloadMode(dto.getDownloadMode() != null ? dto.getDownloadMode() : SyncTask.DownloadMode.RECURSIVE_FILES)
                .realTimeSync(dto.isRealTimeSync())
                .conflictStrategy(dto.getConflictStrategy() != null ? dto.getConflictStrategy() : SyncTask.ConflictStrategy.AUTO_RENAME)
                .hashCompareEnabled(dto.getHashCompareEnabled() != null ? dto.getHashCompareEnabled() : false)
                .maxFileSize(dto.getMaxFileSize())
                .minFileSize(dto.getMinFileSize())
                .uploadSpeedLimit(dto.getUploadSpeedLimit())
                .specificFiles(dto.getSpecificFiles() != null ? String.join(",", dto.getSpecificFiles()) : null)
                .includePatterns(dto.getIncludePatterns() != null ? String.join(",", dto.getIncludePatterns()) : null)
                .excludePatterns(dto.getExcludePatterns() != null ? String.join(",", dto.getExcludePatterns()) : null)
                .categoryFilterEnabled(dto.getCategoryFilterEnabled() != null ? dto.getCategoryFilterEnabled() : false)
                .categoryCode(dto.getCategoryCode())
                .categoryFilterType(dto.getCategoryFilterType())
                .categoryLimitValue(dto.getCategoryLimitValue())
                .categorySortField(dto.getCategorySortField() != null ? dto.getCategorySortField() : "user_utime")
                .categorySortAsc(dto.getCategorySortAsc() != null ? dto.getCategorySortAsc() : false)
                .status(SyncTask.TaskStatus.PENDING)
                .build();

        SyncTask saved = taskRepository.save(task);
        log.info("创建同步任务: id={}, name={}, direction={}, localPath={}, cloudPath={}",
                saved.getId(), saved.getTaskName(), saved.getSyncDirection(), saved.getLocalPath(), saved.getCloudPath());
        return saved;
    }

    /**
     * 更新同步任务
     */
    @Transactional
    public SyncTask updateSyncTask(Long id, SyncTaskDTO dto) {
        SyncTask task = taskRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("任务不存在: " + id));

        task.setTaskName(dto.getTaskName());
        task.setLocalPath(dto.getLocalPath());
        task.setCloudPath(dto.getCloudPath());
        task.setCloudAccountId(dto.getCloudAccountId());
        task.setCloudAccountType(dto.getCloudAccountType());
        if (dto.getExecutionMode() != null) {
            task.setExecutionMode(dto.getExecutionMode());
        }
        task.setSyncDirection(dto.getSyncDirection());
        task.setSyncFrequency(dto.getSyncFrequency());
        task.setCronExpression(dto.getCronExpression());
        task.setDeleteSyncEnabled(dto.isDeleteSyncEnabled());
        task.setKeepCloudOnLocalDelete(dto.isKeepCloudOnLocalDelete());
        task.setEnabled(dto.isEnabled());
        task.setFileTypeFilter(dto.getFileTypeFilter() != null ? String.join(",", dto.getFileTypeFilter()) : null);
        task.setCustomExtensions(dto.getCustomExtensions() != null ? String.join(",", dto.getCustomExtensions()) : null);
        task.setExcludeFileTypeFilter(dto.getExcludeFileTypeFilter() != null ? String.join(",", dto.getExcludeFileTypeFilter()) : null);
        task.setExcludeCustomExtensions(dto.getExcludeCustomExtensions() != null ? String.join(",", dto.getExcludeCustomExtensions()) : null);
        task.setDownloadThreads(dto.getDownloadThreads() != null ? dto.getDownloadThreads() : 3);
        task.setDownloadMode(dto.getDownloadMode() != null ? dto.getDownloadMode() : SyncTask.DownloadMode.RECURSIVE_FILES);
        task.setRealTimeSync(dto.isRealTimeSync());
        task.setConflictStrategy(dto.getConflictStrategy() != null ? dto.getConflictStrategy() : SyncTask.ConflictStrategy.AUTO_RENAME);
        task.setHashCompareEnabled(dto.getHashCompareEnabled() != null ? dto.getHashCompareEnabled() : false);
        task.setMaxFileSize(dto.getMaxFileSize());
        task.setMinFileSize(dto.getMinFileSize());
        task.setUploadSpeedLimit(dto.getUploadSpeedLimit());
        task.setSpecificFiles(dto.getSpecificFiles() != null ? String.join(",", dto.getSpecificFiles()) : null);
        task.setIncludePatterns(dto.getIncludePatterns() != null ? String.join(",", dto.getIncludePatterns()) : null);
        task.setExcludePatterns(dto.getExcludePatterns() != null ? String.join(",", dto.getExcludePatterns()) : null);
        task.setCategoryFilterEnabled(dto.getCategoryFilterEnabled() != null ? dto.getCategoryFilterEnabled() : false);
        task.setCategoryCode(dto.getCategoryCode());
        task.setCategoryFilterType(dto.getCategoryFilterType());
        task.setCategoryLimitValue(dto.getCategoryLimitValue());
        task.setCategorySortField(dto.getCategorySortField() != null ? dto.getCategorySortField() : "user_utime");
        task.setCategorySortAsc(dto.getCategorySortAsc() != null ? dto.getCategorySortAsc() : false);

        SyncTask saved = taskRepository.save(task);
        log.info("更新同步任务: id={}, name={}, direction={}, enabled={}", id, saved.getTaskName(), saved.getSyncDirection(), saved.isEnabled());
        return saved;
    }

    /**
     * 获取所有同步任务
     */
    public List<SyncTask> getAllTasks() {
        return taskRepository.findAll();
    }

    /**
     * 获取任务详情
     */
    public Optional<SyncTask> getTask(Long id) {
        return taskRepository.findById(id);
    }

    /**
     * 删除同步任务（级联清理关联数据）
     */
    @Transactional
    public void deleteTask(Long id) {
        log.info("删除同步任务: id={}", id);
        // 清理文件元数据缓存
        metadataCacheRepository.deleteBySyncTaskId(id);
        // 清理同步历史记录
        historyRepository.deleteBySyncTaskId(id);
        // 清理内存中的进度状态
        syncProgressService.clearTaskState(id);
        syncConcurrencyService.removeTask(id);
        taskRepository.deleteById(id);
        log.info("同步任务删除完成: id={}", id);
    }

    /**
     * 获取任务显示名称
     */
    public String getTaskDisplayName(Long taskId) {
        if (taskId == null) return null;
        try {
            return taskRepository.findById(taskId)
                    .map(t -> t.getTaskName() != null && !t.getTaskName().isBlank() ? t.getTaskName() : String.valueOf(t.getId()))
                    .orElse(String.valueOf(taskId));
        } catch (Exception e) {
            return String.valueOf(taskId);
        }
    }
}
