package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.dto.DuplicateDeleteRequest;
import com.synccloud.filesync.dto.DuplicateGroupDTO;
import com.synccloud.filesync.dto.DuplicateProgressDTO;
import com.synccloud.filesync.dto.DuplicateTaskDTO;
import com.synccloud.filesync.dto.PendingDuplicateStatsDTO;
import com.synccloud.filesync.entity.DuplicateHistory;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.service.Cloud115AccountIssueService;
import com.synccloud.filesync.service.DuplicateDetectorService;
import com.synccloud.filesync.service.RateLimitService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * 重复文件控制器
 */
@Slf4j
@RestController
@RequestMapping("/duplicates")
@RequiredArgsConstructor
public class DuplicateController {
    
    private final DuplicateDetectorService duplicateService;
    private final Cloud115AccountIssueService cloud115AccountIssueService;
    private final RateLimitService rateLimitService;
    
    // ==================== 任务管理 ====================
    
    /**
     * 获取所有排重任务
     */
    @GetMapping("/tasks")
    public ApiResponse<List<DuplicateTaskDTO>> getAllTasks() {
        return ApiResponse.success(duplicateService.getAllTasks());
    }
    
    /**
     * 创建排重任务
     */
    @PostMapping("/tasks")
    public ApiResponse<DuplicateTaskDTO> createTask(@RequestBody DuplicateTaskDTO taskDTO) {
        return ApiResponse.success(duplicateService.createTask(taskDTO));
    }
    
    /**
     * 更新排重任务
     */
    @PutMapping("/tasks/{taskId}")
    public ApiResponse<DuplicateTaskDTO> updateTask(@PathVariable Long taskId, @RequestBody DuplicateTaskDTO taskDTO) {
        taskDTO.setId(taskId);
        return ApiResponse.success(duplicateService.updateTask(taskDTO));
    }
    
    /**
     * 删除排重任务
     */
    @DeleteMapping("/tasks/{taskId}")
    public ApiResponse<Void> deleteTask(@PathVariable Long taskId) {
        duplicateService.deleteTask(taskId);
        return ApiResponse.success("任务已删除", null);
    }
    
    /**
     * 启动任务扫描
     */
    @PostMapping("/tasks/{taskId}/run")
    public ApiResponse<Void> runTask(@PathVariable Long taskId) {
        if (duplicateService.isScanning()) {
            return ApiResponse.error("扫描任务已在进行中");
        }
        if (rateLimitService.isRateLimited()) {
            long remaining = rateLimitService.getRemainingWaitSeconds();
            CompletableFuture<Void> future = new CompletableFuture<>();
            rateLimitService.addPendingRequest(
                    "duplicate-run-" + taskId + "-" + System.currentTimeMillis(),
                    "排重任务运行: " + taskId,
                    () -> {
                        duplicateService.runTask(taskId);
                        return null;
                    },
                    future
            );
            return ApiResponse.error("API风控中，已加入队列，剩余 " + remaining + " 秒");
        }
        if (cloud115AccountIssueService != null && cloud115AccountIssueService.isBlocked()) {
            duplicateService.runTask(taskId);
            return ApiResponse.error("115账号异常：请在手机App完成验证/激活后，在系统设置页点击“已完成验证，继续运行”", "911");
        }
        duplicateService.runTask(taskId);
        return ApiResponse.success("任务已启动", null);
    }

    @PostMapping("/tasks/{taskId}/pause")
    public ApiResponse<Void> pauseTask(@PathVariable Long taskId) {
        duplicateService.pauseTask(taskId);
        return ApiResponse.success("任务已暂停", null);
    }

    @PostMapping("/tasks/{taskId}/resume")
    public ApiResponse<Void> resumeTask(@PathVariable Long taskId) {
        if (duplicateService.isScanning()) {
            return ApiResponse.error("扫描任务已在进行中");
        }
        if (rateLimitService.isRateLimited()) {
            long remaining = rateLimitService.getRemainingWaitSeconds();
            CompletableFuture<Void> future = new CompletableFuture<>();
            rateLimitService.addPendingRequest(
                    "duplicate-resume-" + taskId + "-" + System.currentTimeMillis(),
                    "排重任务恢复: " + taskId,
                    () -> {
                        duplicateService.resumeTask(taskId);
                        return null;
                    },
                    future
            );
            return ApiResponse.error("API风控中，已加入队列，剩余 " + remaining + " 秒");
        }
        duplicateService.resumeTask(taskId);
        return ApiResponse.success("任务已恢复", null);
    }
    
    /**
     * 启用/禁用定时任务
     */
    @PostMapping("/tasks/{taskId}/schedule")
    public ApiResponse<Void> toggleSchedule(@PathVariable Long taskId, @RequestParam boolean enabled) {
        duplicateService.toggleTaskSchedule(taskId, enabled);
        return ApiResponse.success(enabled ? "定时任务已启用" : "定时任务已禁用", null);
    }
    
    // ==================== 扫描操作 ====================
    
    /**
     * 开始扫描重复文件（无任务模式）
     */
    @PostMapping("/scan")
    public ApiResponse<Void> startScan(@RequestBody(required = false) Map<String, List<String>> request) {
        if (duplicateService.isScanning()) {
            throw new BusinessException("扫描任务已在进行中");
        }
        
        List<String> cloudDirectories = null;
        List<String> localDirectories = null;
        
        if (request != null) {
            cloudDirectories = request.get("cloudDirectories");
            localDirectories = request.get("localDirectories");
        }
        
        if (cloud115AccountIssueService != null && cloud115AccountIssueService.isBlocked()) {
            throw new BusinessException("115账号异常：请在手机App完成验证/激活后，在系统设置页点击“已完成验证，继续运行”");
        }
        
        if (rateLimitService.isRateLimited()) {
            long remaining = rateLimitService.getRemainingWaitSeconds();
            CompletableFuture<Void> future = new CompletableFuture<>();
            List<String> finalCloudDirectories = cloudDirectories;
            List<String> finalLocalDirectories = localDirectories;
            rateLimitService.addPendingRequest(
                    "duplicate-scan-" + System.currentTimeMillis(),
                    "排重扫描任务",
                    () -> {
                        duplicateService.scanDuplicatesAsync(finalCloudDirectories, finalLocalDirectories);
                        return null;
                    },
                    future
            );
            return ApiResponse.error("API风控中，已加入队列，剩余 " + remaining + " 秒");
        }
        
        duplicateService.scanDuplicatesAsync(cloudDirectories, localDirectories);
        return ApiResponse.success("扫描任务已启动", null);
    }
    
    /**
     * 获取扫描进度
     */
    @GetMapping("/progress")
    public ApiResponse<DuplicateProgressDTO> getProgress() {
        return ApiResponse.success(duplicateService.getProgress());
    }
    
    /**
     * 检查扫描状态
     */
    @GetMapping("/status")
    public ApiResponse<Boolean> isScanning() {
        return ApiResponse.success(duplicateService.isScanning());
    }
    
    // ==================== 重复组管理 ====================
    
    /**
     * 获取待处理的重复组
     */
    @GetMapping("/groups")
    public ApiResponse<List<DuplicateGroupDTO>> getPendingGroups(
            @RequestParam(required = false) Long taskId) {
        return ApiResponse.success(duplicateService.getPendingDuplicateGroups(taskId));
    }

    @GetMapping("/groups/count")
    public ApiResponse<Long> getPendingGroupCount(@RequestParam(required = false) Long taskId) {
        return ApiResponse.success(duplicateService.getPendingDuplicateGroupCount(taskId));
    }

    @GetMapping("/groups/stats")
    public ApiResponse<PendingDuplicateStatsDTO> getPendingGroupStats(@RequestParam(required = false) Long taskId) {
        return ApiResponse.success(duplicateService.getPendingDuplicateStats(taskId));
    }
    
    /**
     * 处理重复组（删除/保留）
     */
    @PostMapping("/groups/{groupId}/process")
    public ApiResponse<Boolean> processGroup(
            @PathVariable Long groupId,
            @RequestBody DuplicateDeleteRequest request) {
        boolean success = duplicateService.processDuplicateGroup(
                groupId,
                request.getKeepFileIds(),
                request.getDeleteFileIds()
        );
        if (!success) {
            throw new BusinessException("处理失败");
        }
        return ApiResponse.success(true);
    }
    
    /**
     * 删除重复组中的所有文件
     */
    @DeleteMapping("/groups/{groupId}/all")
    public ApiResponse<Boolean> deleteAllFilesInGroup(@PathVariable Long groupId) {
        boolean success = duplicateService.deleteAllFilesInGroup(groupId);
        if (!success) {
            throw new BusinessException("删除失败");
        }
        return ApiResponse.success("已删除该组所有文件", true);
    }
    
    /**
     * 批量处理重复组
     */
    @PostMapping("/groups/batch-process")
    public ApiResponse<Integer> batchProcess(@RequestBody List<DuplicateDeleteRequest> requests) {
        int successCount = 0;
        for (DuplicateDeleteRequest request : requests) {
            if (duplicateService.processDuplicateGroup(
                    request.getGroupId(),
                    request.getKeepFileIds(),
                    request.getDeleteFileIds())) {
                successCount++;
            }
        }
        return ApiResponse.success("成功处理 " + successCount + " 组", successCount);
    }
    
    /**
     * 跨组批量删除选中文件（一次API请求）
     */
    @PostMapping("/groups/batch-delete")
    public ApiResponse<Boolean> batchDeleteSelected(@RequestBody Map<String, List<String>> request) {
        List<String> deleteFileIds = request.get("deleteFileIds");
        if (deleteFileIds == null || deleteFileIds.isEmpty()) {
            throw new BusinessException("参数缺失");
        }
        boolean success = duplicateService.batchDeleteFiles(deleteFileIds);
        if (!success) {
            throw new BusinessException("删除失败");
        }
        return ApiResponse.success(true);
    }
    
    /**
     * 清空所有待处理重复组（不删除文件，只清除记录）
     */
    @DeleteMapping("/groups/clear")
    public ApiResponse<Void> clearAllGroups(@RequestParam(required = false) Long taskId) {
        duplicateService.clearAllGroups(taskId);
        return ApiResponse.success("已清空所有重复组记录", null);
    }
    
    /**
     * 获取已释放空间大小
     */
    @GetMapping("/stats/saved-space")
    public ApiResponse<Long> getSavedSpace() {
        return ApiResponse.success(duplicateService.getSavedSpace());
    }
    
    // ==================== 黑白名单 ====================
    
    /**
     * 添加文件到排重白名单（跳过排重检查）
     */
    @PostMapping("/whitelist")
    public ApiResponse<Void> addToWhitelist(
            @RequestParam String fileId,
            @RequestParam(required = false) String pickCode,
            @RequestParam(required = false) String fileName,
            @RequestParam(required = false) String reason) {
        duplicateService.addToWhitelist(fileId, pickCode, fileName, reason);
        return ApiResponse.success("已添加到排重白名单", null);
    }
    
    /**
     * 添加文件到排重黑名单（排除在排重范围外）
     */
    @PostMapping("/blacklist")
    public ApiResponse<Void> addToBlacklist(
            @RequestParam String fileId,
            @RequestParam(required = false) String pickCode,
            @RequestParam(required = false) String fileName,
            @RequestParam(required = false) String reason) {
        duplicateService.addToBlacklist(fileId, pickCode, fileName, reason);
        return ApiResponse.success("已添加到排重黑名单", null);
    }

    /**
     * 批量添加到排重黑名单
     */
    @PostMapping("/blacklist/batch")
    public ApiResponse<Integer> batchAddToBlacklist(@RequestBody List<BlacklistBatchItem> items) {
        if (items == null || items.isEmpty()) {
            return ApiResponse.success("未添加任何数据", 0);
        }
        int ok = 0;
        for (BlacklistBatchItem it : items) {
            if (it == null) continue;
            String fileId = it.fileId();
            if (fileId == null || fileId.isBlank()) continue;
            try {
                duplicateService.addToBlacklist(fileId, it.pickCode(), it.fileName(), it.reason());
                ok++;
            } catch (Exception ignored) {
            }
        }
        return ApiResponse.success("已添加 " + ok + " 条", ok);
    }

    public record BlacklistBatchItem(String fileId, String pickCode, String fileName, String reason) {
    }
    
    // ==================== 历史记录 ====================
    
    /**
     * 获取排重历史记录
     */
    @GetMapping("/history")
    public ApiResponse<Page<DuplicateHistory>> getHistory(
            @RequestParam(required = false) Long taskId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(duplicateService.getHistory(taskId, page, size));
    }
}
