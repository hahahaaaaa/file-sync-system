package com.synccloud.filesync.service;

import com.synccloud.filesync.dto.DuplicateGroupDTO;
import com.synccloud.filesync.dto.DuplicateProgressDTO;
import com.synccloud.filesync.dto.DuplicateTaskDTO;
import com.synccloud.filesync.dto.PendingDuplicateStatsDTO;
import com.synccloud.filesync.entity.DuplicateHistory;
import com.synccloud.filesync.service.duplicate.DuplicateGroupProcessor;
import com.synccloud.filesync.service.duplicate.DuplicateHistoryService;
import com.synccloud.filesync.service.duplicate.DuplicateScanOrchestrator;
import com.synccloud.filesync.service.duplicate.DuplicateTaskService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.quartz.Scheduler;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;

import jakarta.annotation.PostConstruct;
import java.util.List;

/**
 * 重复文件检测服务（协调门面）
 * <p>
 * 对外提供全部 API，内部委托给细粒度服务：
 * <ul>
 *   <li>{@link DuplicateTaskService} - 任务 CRUD、启停</li>
 *   <li>{@link DuplicateGroupProcessor} - 重复组处理、删除、白名单</li>
 *   <li>{@link DuplicateHistoryService} - 历史记录、统计</li>
 *   <li>{@link DuplicateScanOrchestrator} - 扫描编排、进度追踪</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DuplicateDetectorService {

    private final DuplicateTaskService taskService;
    private final DuplicateGroupProcessor groupProcessor;
    private final DuplicateHistoryService historyService;
    private final DuplicateScanOrchestrator scanOrchestrator;
    private final Scheduler scheduler;

    // ==================== 初始化 ====================

    @PostConstruct
    public void registerSchedulerContext() {
        try {
            scheduler.getContext().put("duplicateService", this);
        } catch (org.quartz.SchedulerException e) {
            log.warn("注册Scheduler上下文失败: {}", e.getMessage());
        }
    }

    // ==================== 委托：算法 ====================

    public String extractBaseCode(String filename) {
        return groupProcessor.extractBaseCode(filename);
    }

    // ==================== 委托：过滤 ====================

    public boolean isWhitelisted(String fileId, String baseCode) {
        return groupProcessor.isWhitelisted(fileId, baseCode);
    }

    public void addToWhitelist(String fileId, String pickCode, String fileName, String reason) {
        groupProcessor.addToWhitelist(fileId, pickCode, fileName, reason);
    }

    public void addToBlacklist(String fileId, String pickCode, String fileName, String reason) {
        groupProcessor.addToBlacklist(fileId, pickCode, fileName, reason);
    }

    // ==================== 委托：扫描 ====================

    public void scanDuplicatesAsync(List<String> cloudDirectories, List<String> localDirectories) {
        scanOrchestrator.scanDuplicatesAsync(cloudDirectories, localDirectories);
    }

    public DuplicateProgressDTO getProgress() {
        return scanOrchestrator.getProgress();
    }

    public boolean isScanning() {
        return scanOrchestrator.isScanning();
    }

    // ==================== 任务管理 ====================

    public List<DuplicateTaskDTO> getAllTasks() {
        return taskService.getAllTasks();
    }

    public DuplicateTaskDTO createTask(DuplicateTaskDTO dto) {
        return taskService.createTask(dto);
    }

    public DuplicateTaskDTO updateTask(DuplicateTaskDTO dto) {
        return taskService.updateTask(dto);
    }

    public void deleteTask(Long taskId) {
        taskService.deleteTask(taskId);
    }

    public void runTask(Long taskId) {
        taskService.runTask(taskId);
    }

    public void toggleTaskSchedule(Long taskId, boolean enabled) {
        taskService.toggleTaskSchedule(taskId, enabled);
    }

    // ==================== 暂停/恢复 ====================

    public boolean pauseTask(Long taskId) {
        return taskService.pauseTask(taskId);
    }

    public boolean resumeTask(Long taskId) {
        return taskService.resumeTask(taskId);
    }

    // ==================== 重复组查询 ====================

    public List<DuplicateGroupDTO> getPendingDuplicateGroups(Long taskId) {
        return groupProcessor.getPendingDuplicateGroups(taskId);
    }

    // ==================== 统计 ====================

    public PendingDuplicateStatsDTO getPendingDuplicateStats(Long taskId) {
        return historyService.getPendingDuplicateStats(taskId);
    }

    public long getPendingDuplicateGroupCount(Long taskId) {
        return historyService.getPendingDuplicateGroupCount(taskId);
    }

    public void updateTaskStats(Long taskId) {
        historyService.updateTaskStats(taskId);
    }

    // ==================== 重复组操作 ====================

    public boolean processDuplicateGroup(Long groupId, List<String> keepFileIds, List<String> deleteFileIds) {
        return groupProcessor.processDuplicateGroup(groupId, keepFileIds, deleteFileIds);
    }

    public boolean batchDeleteFiles(List<String> deleteFileIds) {
        return groupProcessor.batchDeleteFiles(deleteFileIds);
    }

    public boolean deleteAllFilesInGroup(Long groupId) {
        return groupProcessor.deleteAllFilesInGroup(groupId);
    }

    public void clearAllGroups(Long taskId) {
        groupProcessor.clearAllGroups(taskId);
    }

    // ==================== 历史记录 ====================

    public void recordHistory(Long taskId, DuplicateHistory.OperationType operationType,
            String fileName, String filePath, String fileId, Long fileSize, String sha1,
            Long groupId, DuplicateHistory.OperationStatus status, String errorMessage) {
        historyService.recordHistory(taskId, operationType, fileName, filePath, fileId, fileSize, sha1,
                groupId, status, errorMessage);
    }

    public Page<DuplicateHistory> getHistory(Long taskId, int page, int size) {
        return historyService.getHistory(taskId, page, size);
    }

    public long getSavedSpace() {
        return historyService.getSavedSpace();
    }
}
