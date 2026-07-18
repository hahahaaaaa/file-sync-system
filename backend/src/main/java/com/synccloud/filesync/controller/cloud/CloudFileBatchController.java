package com.synccloud.filesync.controller.cloud;

import com.synccloud.filesync.client.Cloud115ApiClient;
import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.entity.SyncHistory;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.SyncHistoryRepository;
import com.synccloud.filesync.service.DirectoryCacheService;
import com.synccloud.filesync.service.DirectoryTreeCacheService;
import com.synccloud.filesync.service.OAuthService;
import com.synccloud.filesync.storage.StorageProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 云端文件批量操作控制器
 */
@Slf4j
@RestController
@RequestMapping("/cloud/file")
@RequiredArgsConstructor
public class CloudFileBatchController {

    private final Cloud115ApiClient apiClient;
    private final DirectoryCacheService directoryCacheService;
    private final DirectoryTreeCacheService treeCacheService;
    private final SyncHistoryRepository historyRepository;
    private final OAuthService oAuthService;

    @PostMapping("/batch-rename")
    public ApiResponse<Boolean> batchRename(@RequestBody List<Map<String, String>> items) {
        if (items == null || items.isEmpty()) {
            throw new BusinessException("参数缺失");
        }
        
        // 收集涉及的父目录，用于最后统一刷新缓存
        java.util.Set<String> parentCids = new java.util.HashSet<>();
        boolean allOk = true;
        java.util.List<String> failedItems = new java.util.ArrayList<>();
        
        // 串行执行，避免并行触发风控，且统一控制缓存刷新
        for (Map<String, String> req : items) {
            String fileId = req.get("file_id");
            String newName = req.get("file_name");
            String parentCid = req.get("parent_cid");
            String oldNameFromReq = req.get("old_name");
            String fullPath = null;

            if (fileId == null || newName == null) {
                failedItems.add(fileId != null ? fileId : "unknown");
                allOk = false;
                continue;
            }
            long start = System.currentTimeMillis();
            try {
                boolean ok = apiClient.renameFile(fileId, newName);

                if (parentCid != null && !parentCid.isEmpty()) {
                    parentCids.add(parentCid);
                    try {
                        Map<String, Object> dir = directoryCacheService.getDirectoryInfo(parentCid);
                        String dirPath = dir != null ? (String) dir.get("path") : null;
                        if (dirPath != null) fullPath = (dirPath.endsWith("/") ? dirPath : dirPath + "/") + newName;
                    } catch (Exception ignored) {}
                } else {
                    Map<String, Object> info = null;
                    try { info = apiClient.getFileInfo(fileId); } catch (Exception ignored) {}
                    String parentId = info != null ? (String) info.getOrDefault("parent_id", info.get("pid")) : null;
                    if (parentId != null) {
                        parentCids.add(parentId);
                        try {
                            Map<String, Object> dir = directoryCacheService.getDirectoryInfo(parentId);
                            String dirPath = dir != null ? (String) dir.get("path") : null;
                            if (dirPath != null) fullPath = (dirPath.endsWith("/") ? dirPath : dirPath + "/") + newName;
                        } catch (Exception ignored) {}
                    }
                }
                historyRepository.save(SyncHistory.builder()
                        .syncTaskId(0L)
                        .provider(StorageProvider.CLOUD115)
                        .cloudAccountId(getActiveCloudAccountId())
                        .operationType(SyncHistory.OperationType.RENAME)
                        .fileName(newName)
                        .cloudPath(fullPath != null ? fullPath : fileId)
                        .status(ok ? SyncHistory.OperationStatus.SUCCESS : SyncHistory.OperationStatus.FAILED)
                        .errorMessage(oldNameFromReq != null ? ("oldName=" + oldNameFromReq) : null)
                        .durationMs(System.currentTimeMillis() - start)
                        .build());
                if (!ok) {
                    allOk = false;
                    failedItems.add(fileId);
                }
            } catch (Exception e) {
                allOk = false;
                failedItems.add(fileId);
                historyRepository.save(SyncHistory.builder()
                        .syncTaskId(0L)
                        .provider(StorageProvider.CLOUD115)
                        .cloudAccountId(getActiveCloudAccountId())
                        .operationType(SyncHistory.OperationType.RENAME)
                        .fileName(newName)
                        .cloudPath(fullPath != null ? fullPath : fileId)
                        .status(SyncHistory.OperationStatus.FAILED)
                        .errorMessage(e.getMessage())
                        .build());
            }
        }
        
        // 统一刷新缓存，避免每个文件都触发API
        for (String parentCid : parentCids) {
            try {
                directoryCacheService.invalidateContentCache(parentCid);
                directoryCacheService.invalidateChildrenCache(parentCid);
                treeCacheService.markDirectoryDirty(parentCid);
            } catch (Exception ignored) {}
        }
        
        if (!allOk) {
            log.warn("批量重命名部分失败: {}", failedItems);
            throw new BusinessException("部分重命名失败");
        }
        return ApiResponse.success("批量重命名成功", true);
    }

    @PostMapping("/rollback-rename")
    public ApiResponse<Boolean> rollbackRename(@RequestBody Map<String, String> request) {
        String fileId = request.get("file_id");
        if (fileId == null || fileId.isEmpty()) {
            return ApiResponse.error("参数缺失");
        }
        try {
            SyncHistory last = historyRepository.findTopByOperationTypeAndCloudPathOrderByOperationTimeDesc(SyncHistory.OperationType.RENAME, fileId);
            if (last == null || last.getErrorMessage() == null) {
                return ApiResponse.error("未找到可回滚记录");
            }
            String oldName = null;
            Matcher m = Pattern.compile("oldName=(.+)").matcher(last.getErrorMessage());
            if (m.find()) {
                oldName = m.group(1);
            }
            if (oldName == null || oldName.isEmpty()) {
                return ApiResponse.error("未找到旧名称");
            }
            boolean ok = apiClient.renameFile(fileId, oldName);
            if (ok) {
                try {
                    Map<String, Object> info = apiClient.getFileInfo(fileId);
                    if (info != null) {
                        String parentId = (String) info.getOrDefault("parent_id", info.get("pid"));
                        if (parentId != null) {
                            directoryCacheService.invalidateChildrenCache(parentId);
                            directoryCacheService.invalidateContentCache(parentId);
                            treeCacheService.markDirectoryDirty(parentId);
                        }
                    }
                } catch (Exception ignored) {}
                return ApiResponse.success("回滚成功", true);
            }
            return ApiResponse.error("回滚失败");
        } catch (Exception e) {
            return ApiResponse.error("回滚失败: " + e.getMessage());
        }
    }

    @PostMapping("/rollback-batch")
    public ApiResponse<Map<String, Object>> rollbackBatch(@RequestBody Map<String, Object> request) {
        Object idsObj = request.get("history_ids");
        if (!(idsObj instanceof List<?>)) {
            return ApiResponse.error("参数缺失");
        }
        List<?> rawIds = (List<?>) idsObj;
        if (rawIds.isEmpty()) {
            return ApiResponse.error("参数缺失");
        }
        List<Long> historyIds = new java.util.ArrayList<>();
        for (Object o : rawIds) {
            if (o instanceof Number) {
                historyIds.add(((Number) o).longValue());
            } else if (o instanceof String) {
                try { historyIds.add(Long.parseLong((String) o)); } catch (Exception ignored) {}
            }
        }
        if (historyIds.isEmpty()) {
            return ApiResponse.error("参数缺失");
        }
        List<SyncHistory> histories = historyRepository.findAllById(historyIds);
        // Sort by time descending to rollback latest changes first
        histories.sort((a, b) -> b.getOperationTime().compareTo(a.getOperationTime()));
        
        int successCount = 0;
        int failCount = 0;
        
        for (SyncHistory h : histories) {
            try {
                if (h.getOperationType() != SyncHistory.OperationType.RENAME) continue;
                
                String oldName = null;
                if (h.getErrorMessage() != null) {
                    Matcher m = Pattern.compile("oldName=(.+)").matcher(h.getErrorMessage());
                    if (m.find()) {
                        oldName = m.group(1);
                    }
                }
                
                if (oldName == null || oldName.isEmpty()) {
                    failCount++;
                    continue;
                }
                
                String cloudPathStr = h.getCloudPath();
                String fileIdResolved = null;
                if (cloudPathStr != null && cloudPathStr.matches("^\\d+$")) {
                    fileIdResolved = cloudPathStr;
                } else if (cloudPathStr != null && cloudPathStr.contains("/")) {
                    int idx = cloudPathStr.lastIndexOf("/");
                    String dirPath = cloudPathStr.substring(0, idx);
                    String currentName = cloudPathStr.substring(idx + 1);
                    String parentId = directoryCacheService.getDirectoryId(dirPath);
                    if (parentId != null) {
                        List<Map<String, Object>> files = apiClient.getFileList(parentId, 200, 0, null);
                        for (Map<String, Object> f : files) {
                            String name = (String) f.getOrDefault("fn", f.get("file_name"));
                            String isFile = String.valueOf(f.getOrDefault("fc", "1"));
                            if (currentName.equals(name) && "1".equals(isFile)) {
                                fileIdResolved = (String) f.get("fid");
                                break;
                            }
                        }
                    }
                }
                if (fileIdResolved == null) {
                    failCount++;
                    continue;
                }
                boolean ok = apiClient.renameFile(fileIdResolved, oldName);
                if (ok) {
                    successCount++;
                    // Invalidate cache
                    try {
                        Map<String, Object> info = apiClient.getFileInfo(fileIdResolved);
                        if (info != null) {
                            String parentId = (String) info.getOrDefault("parent_id", info.get("pid"));
                            if (parentId != null) {
                                directoryCacheService.invalidateChildrenCache(parentId);
                                directoryCacheService.invalidateContentCache(parentId);
                            }
                        }
                    } catch (Exception ignored) {}
                    
                    // Log rollback history
                    String newCloudPathStr = null;
                    try {
                        Map<String, Object> info2 = apiClient.getFileInfo(fileIdResolved);
                        String parentId2 = info2 != null ? (String) info2.getOrDefault("parent_id", info2.get("pid")) : null;
                        Map<String, Object> dir2 = parentId2 != null ? directoryCacheService.getDirectoryInfo(parentId2) : null;
                        String dirPath2 = dir2 != null ? (String) dir2.get("path") : null;
                        if (dirPath2 != null) newCloudPathStr = (dirPath2.endsWith("/") ? dirPath2 : dirPath2 + "/") + oldName;
                    } catch (Exception ignored) {}
                    historyRepository.save(SyncHistory.builder()
                            .syncTaskId(0L)
                            .provider(StorageProvider.CLOUD115)
                            .cloudAccountId(getActiveCloudAccountId())
                            .operationType(SyncHistory.OperationType.RENAME)
                            .fileName(oldName)
                            .cloudPath(newCloudPathStr != null ? newCloudPathStr : cloudPathStr)
                            .status(SyncHistory.OperationStatus.SUCCESS)
                            .errorMessage("Rollback from " + h.getFileName())
                            .build());
                } else {
                    failCount++;
                }
            } catch (Exception e) {
                failCount++;
                log.error("Rollback failed for history " + h.getId(), e);
            }
        }
        
        Map<String, Object> result = new java.util.HashMap<>();
        result.put("success", successCount);
        result.put("failed", failCount);
        return ApiResponse.success(result);
    }

    private Long getActiveCloudAccountId() {
        try {
            return oAuthService.getActiveToken(StorageProvider.CLOUD115)
                    .map(t -> t.getId())
                    .orElse(null);
        } catch (Exception e) {
            return null;
        }
    }
}
