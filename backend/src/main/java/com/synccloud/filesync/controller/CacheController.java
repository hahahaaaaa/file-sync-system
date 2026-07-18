package com.synccloud.filesync.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.entity.CloudAccount;
import com.synccloud.filesync.entity.DirectoryCache;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.client.BaiduPanApiClient;
import com.synccloud.filesync.service.DirectoryCacheService;
import com.synccloud.filesync.model.cache.CacheStatus;
import com.synccloud.filesync.service.DirectoryTreeCacheService;
import com.synccloud.filesync.client.Cloud115ApiClient;
import com.synccloud.filesync.service.CloudAccountService;
import com.synccloud.filesync.storage.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 缓存控制器
 */
@Slf4j
@RestController
@RequestMapping("/cache")
@RequiredArgsConstructor
public class CacheController {
    
    private final DirectoryCacheService cacheService;
    private final DirectoryTreeCacheService treeCacheService;
    private final Cloud115ApiClient apiClient;
    private final BaiduPanApiClient baiduPanApiClient;
    private final CloudAccountService cloudAccountService;
    private final StorageClientFactory storageClientFactory;
    
    /**
     * 获取所有目录缓存
     */
    @GetMapping("/directories")
    public ApiResponse<List<DirectoryCache>> getAllCaches() {
        return ApiResponse.success(cacheService.getAllCaches());
    }
    
    /**
     * 刷新指定目录缓存
     */
    @PostMapping("/directories/refresh")
    public ApiResponse<String> refreshCache(@RequestParam String path) {
        String directoryId = cacheService.refreshCache(path);
        return directoryId != null 
                ? ApiResponse.success("缓存已刷新", directoryId)
                : ApiResponse.error("找不到目录");
    }
    
    /**
     * 清除所有缓存
     */
    @DeleteMapping("/directories")
    public ApiResponse<Void> clearAllCache() {
        cacheService.clearAllCache();
        return ApiResponse.success("已清除所有缓存", null);
    }
    
    /**
     * 获取目录ID
     */
    @GetMapping("/directories/resolve")
    public ApiResponse<String> resolveDirectory(@RequestParam String path) {
        String directoryId = treeCacheService.resolvePathToId(path).orElseGet(() -> cacheService.getDirectoryId(path));
        return directoryId != null
                ? ApiResponse.success(directoryId)
                : ApiResponse.error("找不到目录");
    }
    
    /**
     * 实时获取云端目录列表
     * @param parentId 父目录ID，为空或"0"表示根目录
     */
    @GetMapping("/cloud-directories")
    public ApiResponse<List<Map<String, Object>>> getCloudDirectories(
            @RequestParam(required = false, defaultValue = "0") String parentId,
            @RequestParam(required = false) String cloudAccountType,
            @RequestParam(required = false) String cloudAccountId) {
        try {
            String typeRaw = cloudAccountType != null ? cloudAccountType.trim() : "";
            String type = typeRaw.isBlank() ? "CLOUD115" : typeRaw.toUpperCase(Locale.ROOT);
            if ("115".equals(type) || "CLOUD_115".equals(type) || "CLOUD115".equals(type)) type = "CLOUD115";
            if ("BAIDU".equals(type) || "BAIDUPAN".equals(type)) type = "BAIDU_PAN";
            if ("OSS".equals(type) || "OBJECT".equals(type)) type = "OBJECT_STORAGE";

            if ("BAIDU_PAN".equals(type)) {
                String dir = normalizeBaiduDir(parentId);
                Map<String, String> q = new HashMap<>();
                q.put("dir", dir);
                q.put("start", "0");
                q.put("limit", "1000");
                q.put("web", "1");
                Long accId = parseLongOrNull(cloudAccountId);
                JsonNode json = baiduPanApiClient.xpanFileGet("list", q, accId);
                JsonNode listNode = json != null && json.has("list") ? json.get("list") : null;
                List<Map<String, Object>> directories = new ArrayList<>();
                if (listNode != null && listNode.isArray()) {
                    for (JsonNode it : listNode) {
                        if (it == null) continue;
                        boolean isDir = it.has("isdir") && it.get("isdir").asInt() == 1;
                        if (!isDir) continue;
                        String path = it.has("path") ? it.get("path").asText() : null;
                        String name = it.has("server_filename") ? it.get("server_filename").asText()
                                : (it.has("filename") ? it.get("filename").asText() : null);
                        Map<String, Object> m = new HashMap<>();
                        m.put("fid", path);
                        m.put("fn", name);
                        m.put("fc", "0");
                        directories.add(m);
                    }
                }
                return ApiResponse.success(directories);
            }

            if ("OBJECT_STORAGE".equals(type)) {
                Long accId = parseLongOrNull(cloudAccountId);
                if (accId == null) {
                    return ApiResponse.error("缺少cloudAccountId");
                }
                CloudAccount account = cloudAccountService.getRequired(accId);
                StorageProviderClient client = storageClientFactory.get(account.getProvider());
                String prefix = normalizeObjectPrefix(parentId);
                StorageListResult res = client.list(account, prefix, "/", null, 1000);
                List<Map<String, Object>> directories = new ArrayList<>();
                if (res != null && res.getObjects() != null) {
                    for (StorageObject o : res.getObjects()) {
                        if (o == null || o.getType() != StorageObjectType.DIRECTORY) continue;
                        Map<String, Object> m = new HashMap<>();
                        m.put("fid", o.getKey());
                        m.put("fn", o.getName());
                        m.put("fc", "0");
                        directories.add(m);
                    }
                }
                return ApiResponse.success(directories);
            }

            List<Map<String, Object>> directories;
            if (cloudAccountId != null && !cloudAccountId.isBlank()) {
                directories = apiClient.getDirectoryList(parentId, cloudAccountId.trim());
            } else {
                try {
                    directories = treeCacheService.listChildDirectories(parentId);
                } catch (Exception e) {
                    directories = apiClient.getDirectoryList(parentId);
                }
            }
            return ApiResponse.success(directories);
        } catch (Exception e) {
            log.error("获取云端目录失败", e);
            return ApiResponse.error("获取云端目录失败: " + e.getMessage());
        }
    }
    
    /**
     * 获取目录信息
     * @param dirId 目录 ID 或路径
     */
    @GetMapping("/directory-info")
    public ApiResponse<Map<String, Object>> getDirectoryInfo(
            @RequestParam String dirId,
            @RequestParam(required = false) String cloudAccountType,
            @RequestParam(required = false) String cloudAccountId) {
        try {
            String typeRaw = cloudAccountType != null ? cloudAccountType.trim() : "";
            String type = typeRaw.isBlank() ? "CLOUD115" : typeRaw.toUpperCase(Locale.ROOT);
            if ("115".equals(type) || "CLOUD_115".equals(type) || "CLOUD115".equals(type)) type = "CLOUD115";
            if ("BAIDU".equals(type) || "BAIDUPAN".equals(type)) type = "BAIDU_PAN";
            if ("OSS".equals(type) || "OBJECT".equals(type)) type = "OBJECT_STORAGE";

            if ("BAIDU_PAN".equals(type)) {
                Map<String, Object> m = new HashMap<>();
                m.put("id", dirId);
                m.put("path", dirId);
                m.put("name", deriveNameFromPath(dirId));
                m.put("fn", deriveNameFromPath(dirId));
                return ApiResponse.success(m);
            }

            if ("OBJECT_STORAGE".equals(type)) {
                Map<String, Object> m = new HashMap<>();
                m.put("id", dirId);
                m.put("path", dirId);
                m.put("name", deriveNameFromPath(dirId));
                m.put("fn", deriveNameFromPath(dirId));
                return ApiResponse.success(m);
            }

            if (cloudAccountId != null && !cloudAccountId.isBlank()) {
                String actualDirId = dirId;
                if (dirId != null && !dirId.isBlank() && dirId.startsWith("/")) {
                    try {
                        Map<String, Object> pathInfo = apiClient.getFileInfoByPath(dirId, cloudAccountId.trim());
                        if (pathInfo != null && pathInfo.get("file_id") != null) {
                            actualDirId = String.valueOf(pathInfo.get("file_id"));
                            log.debug("路径 {} 解析为 ID: {}", dirId, actualDirId);
                        }
                    } catch (Exception e) {
                        log.warn("通过路径获取目录信息失败，尝试从缓存解析：{}", dirId, e);
                    }
                }
                if (actualDirId != null && !actualDirId.isBlank()) {
                    Map<String, Object> info = apiClient.getFileInfo(actualDirId, cloudAccountId.trim());
                    if (info != null) return ApiResponse.success(info);
                }
                throw new BusinessException("找不到目录信息");
            }
            
            if (dirId != null && !dirId.isBlank() && dirId.startsWith("/")) {
                String resolvedId = cacheService.getDirectoryId(dirId);
                if (resolvedId != null && !resolvedId.isBlank()) {
                    Map<String, Object> info = treeCacheService.getDirectoryInfo(resolvedId).orElse(null);
                    if (info == null) {
                        info = cacheService.getDirectoryInfo(resolvedId);
                    }
                    if (info != null) return ApiResponse.success(info);
                }
                throw new BusinessException("找不到目录：" + dirId);
            }
            
            Map<String, Object> info = treeCacheService.getDirectoryInfo(dirId).orElse(null);
            if (info == null) {
                info = cacheService.getDirectoryInfo(dirId);
            }
            if (info == null) throw new BusinessException("找不到目录信息");
            return ApiResponse.success(info);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("获取目录信息失败", e);
            throw new BusinessException("获取目录信息失败：" + e.getMessage(), e);
        }
    }

    private Long parseLongOrNull(String value) {
        if (value == null) return null;
        String s = value.trim();
        if (s.isBlank() || "-1".equals(s) || "null".equalsIgnoreCase(s)) return null;
        try {
            return Long.parseLong(s);
        } catch (Exception e) {
            return null;
        }
    }

    private String normalizeBaiduDir(String cid) {
        if (cid == null || cid.isBlank() || "0".equals(cid)) return "/";
        String d = cid.trim();
        if (!d.startsWith("/")) d = "/" + d;
        return d;
    }

    private String normalizeObjectPrefix(String parentId) {
        if (parentId == null) return "";
        String p = parentId.trim();
        if (p.isEmpty() || "0".equals(p) || "root".equalsIgnoreCase(p)) return "";
        while (p.startsWith("/")) p = p.substring(1);
        if (!p.endsWith("/")) p = p + "/";
        return p;
    }

    private String deriveNameFromPath(String path) {
        if (path == null) return null;
        String p = path.trim();
        while (p.endsWith("/")) p = p.substring(0, p.length() - 1);
        if (p.isEmpty() || "/".equals(p)) return "根目录";
        int idx = p.lastIndexOf('/');
        return idx >= 0 ? p.substring(idx + 1) : p;
    }

    @GetMapping("/directory-tree/status")
    public ApiResponse<CacheStatus> getDirectoryTreeStatus() {
        return ApiResponse.success(treeCacheService.getStatus());
    }

    @PostMapping("/directory-tree/refresh")
    public ApiResponse<CacheStatus> refreshDirectoryTree(@RequestParam(defaultValue = "false") boolean full) {
        CacheStatus status = treeCacheService.refreshNow(full);
        String msg = status != null ? status.message() : null;
        if (msg != null && msg.startsWith("refresh failed")) {
            return ApiResponse.error("刷新缓存失败: " + msg);
        }
        return ApiResponse.success(status);
    }

    @DeleteMapping("/directory-tree")
    public ApiResponse<CacheStatus> clearDirectoryTree() {
        CacheStatus status = treeCacheService.clearAll();
        String msg = status != null ? status.message() : null;
        if (msg != null && msg.startsWith("skip clear")) {
            return ApiResponse.error("清除缓存失败: " + msg);
        }
        return ApiResponse.success(status);
    }
}
