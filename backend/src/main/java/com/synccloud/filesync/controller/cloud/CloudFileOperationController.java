package com.synccloud.filesync.controller.cloud;

import com.synccloud.filesync.client.Cloud115ApiClient;
import com.synccloud.filesync.config.SyncProperties;
import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.entity.SyncHistory;
import com.synccloud.filesync.repository.SyncHistoryRepository;
import com.synccloud.filesync.service.DirectoryCacheService;
import com.synccloud.filesync.service.DirectoryTreeCacheService;
import com.synccloud.filesync.service.OAuthService;
import com.synccloud.filesync.storage.StorageProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * 云端文件操作控制器
 */
@Slf4j
@RestController
@RequestMapping("/cloud/file")
@RequiredArgsConstructor
public class CloudFileOperationController {

    private final Cloud115ApiClient apiClient;
    private final DirectoryCacheService directoryCacheService;
    private final DirectoryTreeCacheService treeCacheService;
    private final SyncHistoryRepository historyRepository;
    private final SyncProperties syncProperties;
    private final OAuthService oAuthService;

    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<Boolean> upload(
            @RequestPart("file") MultipartFile file,
            @RequestParam(defaultValue = "0") String cid,
            @RequestParam(required = false) String filename,
            @RequestParam(required = false) Long speedLimitKBps
    ) {
        if (file == null || file.isEmpty()) return ApiResponse.error("文件为空");
        Long maxMb = syncProperties.getManualUploadMaxSizeMB();
        if (maxMb != null && maxMb > 0 && file.getSize() > maxMb * 1024 * 1024) {
            return ApiResponse.error("文件超过最大上传限制: " + maxMb + "MB");
        }
        String name = filename != null && !filename.isBlank()
                ? filename
                : (file.getOriginalFilename() != null ? file.getOriginalFilename() : ("upload_" + System.currentTimeMillis()));
        String targetCid = (cid == null || cid.isBlank()) ? "0" : cid;
        long start = System.currentTimeMillis();
        Path tempFile = null;
        try {
            tempFile = Files.createTempFile("cloud115-upload-", "-" + name.replaceAll("[\\\\/:*?\"<>|]", "_"));
            file.transferTo(tempFile.toFile());
            apiClient.uploadFile(tempFile, targetCid, null, speedLimitKBps, null);

            try {
                directoryCacheService.invalidateContentCache(targetCid);
                directoryCacheService.invalidateChildrenCache(targetCid);
                treeCacheService.markDirectoryDirty(targetCid);
            } catch (Exception ignored) {
            }

            String cloudPath = null;
            try {
                Map<String, Object> dir = directoryCacheService.getDirectoryInfo(targetCid);
                String dirPath = dir != null ? (String) dir.get("path") : null;
                if (dirPath != null) cloudPath = (dirPath.endsWith("/") ? dirPath : dirPath + "/") + name;
            } catch (Exception ignored) {
            }

            historyRepository.save(SyncHistory.builder()
                    .syncTaskId(0L)
                    .provider(StorageProvider.CLOUD115)
                    .cloudAccountId(getActiveCloudAccountId())
                    .operationType(SyncHistory.OperationType.UPLOAD)
                    .fileName(name)
                    .cloudPath(cloudPath)
                    .fileSize(file.getSize())
                    .status(SyncHistory.OperationStatus.SUCCESS)
                    .durationMs(System.currentTimeMillis() - start)
                    .build());

            return ApiResponse.success("上传成功", true);
        } catch (Exception e) {
            historyRepository.save(SyncHistory.builder()
                    .syncTaskId(0L)
                    .provider(StorageProvider.CLOUD115)
                    .cloudAccountId(getActiveCloudAccountId())
                    .operationType(SyncHistory.OperationType.UPLOAD)
                    .fileName(name)
                    .cloudPath(null)
                    .fileSize(file.getSize())
                    .status(SyncHistory.OperationStatus.FAILED)
                    .errorMessage(e.getMessage())
                    .durationMs(System.currentTimeMillis() - start)
                    .build());
            log.error("上传失败", e);
            return ApiResponse.error("上传失败: " + e.getMessage());
        } finally {
            if (tempFile != null) {
                try {
                    Files.deleteIfExists(tempFile);
                } catch (Exception ignored) {
                }
            }
        }
    }

    /**
     * 重命名文件/文件夹
     */
    @PostMapping("/rename")
    public ApiResponse<Boolean> renameFile(@RequestBody Map<String, String> request) {
        String fileId = request.get("file_id");
        String newName = request.get("file_name");
        String parentCid = request.get("parent_cid");
        String oldNameFromReq = request.get("old_name");
        String fullPath = null;
        
        if (fileId == null || newName == null) {
            return ApiResponse.error("参数缺失");
        }
        
        try {
            long start = System.currentTimeMillis();
            boolean success = apiClient.renameFile(fileId, newName);
            if (success) {
                try {
                    String oldName = oldNameFromReq;
                    
                    if (parentCid != null && !parentCid.isEmpty()) {
                        directoryCacheService.invalidateChildrenCache(parentCid);
                        directoryCacheService.invalidateContentCache(parentCid);
                        treeCacheService.markDirectoryDirty(parentCid);
                        try {
                            Map<String, Object> dir = directoryCacheService.getDirectoryInfo(parentCid);
                            String dirPath = dir != null ? (String) dir.get("path") : null;
                            if (dirPath != null) fullPath = (dirPath.endsWith("/") ? dirPath : dirPath + "/") + newName;
                        } catch (Exception ignored) {}
                    } else {
                        // try to find parent from info if not provided
                         Map<String, Object> info = apiClient.getFileInfo(fileId);
                         if (info != null) {
                            String parentId = (String) info.getOrDefault("parent_id", info.get("pid"));
                             if (parentId != null) {
                                directoryCacheService.invalidateChildrenCache(parentId);
                                directoryCacheService.invalidateContentCache(parentId);
                                treeCacheService.markDirectoryDirty(parentId);
                                try {
                                    Map<String, Object> dir = directoryCacheService.getDirectoryInfo(parentId);
                                    String dirPath = dir != null ? (String) dir.get("path") : null;
                                    if (dirPath != null) fullPath = (dirPath.endsWith("/") ? dirPath : dirPath + "/") + newName;
                                } catch (Exception ignored) {}
                             }
                         }
                    }
                    
                    historyRepository.save(SyncHistory.builder()
                            .syncTaskId(0L)
                            .provider(StorageProvider.CLOUD115)
                            .cloudAccountId(getActiveCloudAccountId())
                            .operationType(SyncHistory.OperationType.RENAME)
                            .fileName(newName)
                            .cloudPath(fullPath != null ? fullPath : fileId)
                            .status(SyncHistory.OperationStatus.SUCCESS)
                            .errorMessage(oldName != null ? ("oldName=" + oldName) : null)
                            .durationMs(System.currentTimeMillis() - start)
                            .build());
                } catch (Exception ignored) {}
                return ApiResponse.success("重命名成功", true);
            }
            historyRepository.save(SyncHistory.builder()
                    .syncTaskId(0L)
                    .provider(StorageProvider.CLOUD115)
                    .cloudAccountId(getActiveCloudAccountId())
                    .operationType(SyncHistory.OperationType.RENAME)
                    .fileName(newName)
                    .cloudPath(fullPath != null ? fullPath : fileId)
                    .status(SyncHistory.OperationStatus.FAILED)
                    .errorMessage("rename failed")
                    .build());
            return ApiResponse.error("重命名失败");
        } catch (Exception e) {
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
            log.error("重命名失败", e);
            return ApiResponse.error("重命名失败: " + e.getMessage());
        }
    }

    /**
     * 移动文件/文件夹
     */
    @PostMapping("/move")
    public ApiResponse<Boolean> moveFiles(@RequestBody Map<String, Object> request) {
        String idsStr = (String) request.get("file_ids");
        String toCid = (String) request.get("to_cid");
        
        if (idsStr == null || toCid == null) {
            return ApiResponse.error("参数缺失");
        }
        
        List<String> fileIds = List.of(idsStr.split(","));
        
        try {
            // Collect source parent directories for cache invalidation
            java.util.Set<String> sourceParentIds = new java.util.HashSet<>();
            java.util.Map<String, String> sourceParentPaths = new java.util.HashMap<>();
            java.util.Map<String, Map<String, Object>> fileInfoMap = new java.util.HashMap<>();
            try {
                for (String id : fileIds) {
                    Map<String, Object> info = directoryCacheService.getDirectoryInfo(id);
                    if (info != null) {
                        fileInfoMap.put(id, info);
                        String parentId = (String) info.getOrDefault("parent_id", info.get("pid"));
                        if (parentId != null) {
                            sourceParentIds.add(parentId);
                            Map<String, Object> parentInfo = directoryCacheService.getDirectoryInfo(parentId);
                            if (parentInfo != null && parentInfo.get("path") != null) {
                                sourceParentPaths.put(parentId, (String) parentInfo.get("path"));
                            }
                        }
                    }
                }
            } catch (Exception e) {
                log.warn("获取源目录信息失败: {}", e.getMessage());
            }
            
            long start = System.currentTimeMillis();
            boolean success = apiClient.moveFiles(fileIds, toCid);
            if (success) {
                String targetDirPath = null;
                try {
                    Map<String, Object> targetInfo = directoryCacheService.getDirectoryInfo(toCid);
                    if (targetInfo != null) {
                        targetDirPath = (String) targetInfo.get("path");
                    }
                    directoryCacheService.invalidateChildrenCache(toCid);
                    directoryCacheService.invalidateContentCache(toCid);
                    treeCacheService.markDirectoryDirty(toCid);
                    // Invalidate source parents
                    for (String pid : sourceParentIds) {
                        directoryCacheService.invalidateChildrenCache(pid);
                        directoryCacheService.invalidateContentCache(pid);
                        treeCacheService.markDirectoryDirty(pid);
                    }
                } catch (Exception e) {
                    log.warn("刷新缓存失败: {}", e.getMessage());
                }
                // 记录历史（逐个文件）
                for (String id : fileIds) {
                    String fileName = null;
                    String cloudPathStr = null;
                    try {
                        Map<String, Object> info = fileInfoMap.get(id);
                        fileName = info != null ? (String) info.getOrDefault("file_name", info.get("fn")) : id;
                        if (targetDirPath != null) {
                            cloudPathStr = (targetDirPath.endsWith("/") ? targetDirPath : targetDirPath + "/") + fileName;
                        }
                    } catch (Exception ignored) {}
                    historyRepository.save(SyncHistory.builder()
                            .syncTaskId(0L)
                            .provider(StorageProvider.CLOUD115)
                            .cloudAccountId(getActiveCloudAccountId())
                            .operationType(SyncHistory.OperationType.MOVE)
                            .fileName(fileName != null ? fileName : id)
                            .cloudPath(cloudPathStr != null ? cloudPathStr : toCid)
                            .status(SyncHistory.OperationStatus.SUCCESS)
                            .durationMs(System.currentTimeMillis() - start)
                            .build());
                }
                return ApiResponse.success("移动成功", true);
            }
            for (String id : fileIds) {
                historyRepository.save(SyncHistory.builder()
                        .syncTaskId(0L)
                        .provider(StorageProvider.CLOUD115)
                        .cloudAccountId(getActiveCloudAccountId())
                        .operationType(SyncHistory.OperationType.MOVE)
                        .fileName(id)
                        .cloudPath(toCid)
                        .status(SyncHistory.OperationStatus.FAILED)
                        .errorMessage("move failed")
                        .build());
            }
            return ApiResponse.error("移动失败");
        } catch (Exception e) {
            for (String id : fileIds) {
                historyRepository.save(SyncHistory.builder()
                        .syncTaskId(0L)
                        .provider(StorageProvider.CLOUD115)
                        .cloudAccountId(getActiveCloudAccountId())
                        .operationType(SyncHistory.OperationType.MOVE)
                        .fileName(id)
                        .cloudPath(toCid)
                        .status(SyncHistory.OperationStatus.FAILED)
                        .errorMessage(e.getMessage())
                        .build());
            }
            log.error("移动失败", e);
            return ApiResponse.error("移动失败: " + e.getMessage());
        }
    }

    /**
     * 复制文件/文件夹
     */
    @PostMapping("/copy")
    public ApiResponse<Boolean> copyFiles(@RequestBody Map<String, Object> request) {
        String idsStr = (String) request.get("file_ids"); // 前端传 file_ids (逗号分隔)
        String pid = (String) request.get("pid"); // 目标目录ID
        
        if (idsStr == null || pid == null) {
            return ApiResponse.error("参数缺失");
        }
        
        List<String> fileIds = List.of(idsStr.split(","));
        
        try {
            long start = System.currentTimeMillis();
            boolean success = apiClient.copyFiles(fileIds, pid);
            if (success) {
                try {
                    Map<String, Object> targetInfo = directoryCacheService.getDirectoryInfo(pid);
                    if (targetInfo != null && targetInfo.get("path") != null) {
                        directoryCacheService.refreshCache((String) targetInfo.get("path"));
                    }
                    directoryCacheService.invalidateChildrenCache(pid);
                    directoryCacheService.invalidateContentCache(pid);
                    treeCacheService.markDirectoryDirty(pid);
                } catch (Exception ignored) {}
                for (String id : fileIds) {
                    String fileName = null;
                    String cloudPathStr = null;
                    try {
                        Map<String, Object> info = apiClient.getFileInfo(id);
                        fileName = info != null ? (String) info.getOrDefault("file_name", info.get("fn")) : id;
                        Map<String, Object> dir = directoryCacheService.getDirectoryInfo(pid);
                        String dirPath = dir != null ? (String) dir.get("path") : null;
                        if (dirPath != null) cloudPathStr = (dirPath.endsWith("/") ? dirPath : dirPath + "/") + fileName;
                    } catch (Exception ignored) {}
                    historyRepository.save(SyncHistory.builder()
                            .syncTaskId(0L)
                            .provider(StorageProvider.CLOUD115)
                            .cloudAccountId(getActiveCloudAccountId())
                            .operationType(SyncHistory.OperationType.COPY)
                            .fileName(fileName != null ? fileName : id)
                            .cloudPath(cloudPathStr != null ? cloudPathStr : pid)
                            .status(SyncHistory.OperationStatus.SUCCESS)
                            .durationMs(System.currentTimeMillis() - start)
                            .build());
                }
                return ApiResponse.success("复制成功", true);
            }
            for (String id : fileIds) {
                historyRepository.save(SyncHistory.builder()
                        .syncTaskId(0L)
                        .provider(StorageProvider.CLOUD115)
                        .cloudAccountId(getActiveCloudAccountId())
                        .operationType(SyncHistory.OperationType.COPY)
                        .fileName(id)
                        .cloudPath(pid)
                        .status(SyncHistory.OperationStatus.FAILED)
                        .errorMessage("copy failed")
                        .build());
            }
            return ApiResponse.error("复制失败");
        } catch (Exception e) {
            for (String id : fileIds) {
                historyRepository.save(SyncHistory.builder()
                        .syncTaskId(0L)
                        .provider(StorageProvider.CLOUD115)
                        .cloudAccountId(getActiveCloudAccountId())
                        .operationType(SyncHistory.OperationType.COPY)
                        .fileName(id)
                        .cloudPath(pid)
                        .status(SyncHistory.OperationStatus.FAILED)
                        .errorMessage(e.getMessage())
                        .build());
            }
            log.error("复制失败", e);
            return ApiResponse.error("复制失败: " + e.getMessage());
        }
    }

    /**
     * 删除文件/文件夹
     */
    @PostMapping("/delete")
    public ApiResponse<Boolean> deleteFiles(@RequestBody Map<String, Object> request) {
        String idsStr = (String) request.get("file_ids");
        if (idsStr == null) {
            return ApiResponse.error("参数缺失");
        }
        
        List<String> fileIds = List.of(idsStr.split(","));
        
        // 尝试从请求中获取文件名等信息，减少API调用
        List<Map<String, Object>> filesInfo = (List<Map<String, Object>>) request.get("files");
        
        try {
            Map<String, String> fileNames = new java.util.HashMap<>();
            java.util.Set<String> parentIdsToInvalidate = new java.util.HashSet<>();
            
            // 优化：优先使用前端传递的文件信息，避免任何 getFileInfo API 调用
            if (filesInfo != null && !filesInfo.isEmpty()) {
                for (Map<String, Object> file : filesInfo) {
                    String id = (String) (file.get("id") != null ? file.get("id") : file.get("fid"));
                    if (id == null) continue;
                    
                    String fn = (String) (file.get("name") != null ? file.get("name") : file.get("fn"));
                    if (fn != null) fileNames.put(id, fn);
                    
                    String pid = (String) (file.get("pid") != null ? file.get("pid") : file.get("parent_id"));
                    if (pid != null) {
                        parentIdsToInvalidate.add(pid);
                    }
                }
                // 注：不再查询 getDirectoryInfo 来构建完整路径，避免触发额外 API。
                // 115 文件列表 API 已经返回了 fid/pid/fn，历史记录使用文件名即可。
            }
            
            long start = System.currentTimeMillis();
            boolean success = apiClient.deleteFiles(fileIds);
            if (success) {
                try {
                    // 只清除缓存并标记 dirty，不立即重新加载（避免触发额外API调用）
                    for (String parentId : parentIdsToInvalidate) {
                        log.info("删除后清除目录缓存: {}", parentId);
                        directoryCacheService.invalidateChildrenCache(parentId);
                        directoryCacheService.invalidateContentCache(parentId);
                        treeCacheService.markDirectoryDirty(parentId);
                    }
                    log.info("删除操作完成，已标记 {} 个目录缓存为 dirty", parentIdsToInvalidate.size());
                } catch (Exception e) {
                    log.warn("删除后刷新缓存失败: {}", e.getMessage());
                }
                for (String id : fileIds) {
                    String fn = fileNames.getOrDefault(id, id);
                    historyRepository.save(SyncHistory.builder()
                            .syncTaskId(0L)
                            .provider(StorageProvider.CLOUD115)
                            .cloudAccountId(getActiveCloudAccountId())
                            .operationType(SyncHistory.OperationType.DELETE_CLOUD)
                            .fileName(fn)
                            .cloudPath(fn)
                            .status(SyncHistory.OperationStatus.SUCCESS)
                            .durationMs(System.currentTimeMillis() - start)
                            .build());
                }
                return ApiResponse.success("删除成功", true);
            }
            for (String id : fileIds) {
                String fn = fileNames.getOrDefault(id, id);
                historyRepository.save(SyncHistory.builder()
                        .syncTaskId(0L)
                        .provider(StorageProvider.CLOUD115)
                        .cloudAccountId(getActiveCloudAccountId())
                        .operationType(SyncHistory.OperationType.DELETE_CLOUD)
                        .fileName(fn)
                        .cloudPath(fn)
                        .status(SyncHistory.OperationStatus.FAILED)
                        .errorMessage("delete failed")
                        .build());
            }
            return ApiResponse.error("删除失败");
        } catch (Exception e) {
            for (String id : fileIds) {
                String fn = id;
                historyRepository.save(SyncHistory.builder()
                        .syncTaskId(0L)
                        .provider(StorageProvider.CLOUD115)
                        .cloudAccountId(getActiveCloudAccountId())
                        .operationType(SyncHistory.OperationType.DELETE_CLOUD)
                        .fileName(fn)
                        .cloudPath(fn)
                        .status(SyncHistory.OperationStatus.FAILED)
                        .errorMessage(e.getMessage())
                        .build());
            }
            log.error("删除失败", e);
            return ApiResponse.error("删除失败: " + e.getMessage());
        }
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
