package com.synccloud.filesync.controller.cloud;

import com.synccloud.filesync.client.Cloud115ApiClient;
import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.service.DirectoryCacheService;
import com.synccloud.filesync.service.DirectoryTreeCacheService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 云端文件查询控制器
 */
@Slf4j
@RestController
@RequestMapping("/cloud/file")
@RequiredArgsConstructor
public class CloudFileQueryController {

    private final Cloud115ApiClient apiClient;
    private final DirectoryCacheService directoryCacheService;
    private final DirectoryTreeCacheService treeCacheService;

    /**
     * 获取文件列表
     */
    @GetMapping("/list")
    public ApiResponse<Map<String, Object>> listFiles(
            @RequestParam(defaultValue = "0") String cid,
            @RequestParam(defaultValue = "100") int limit,
            @RequestParam(defaultValue = "0") int offset,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String suffix,
            @RequestParam(required = false) String order,
            @RequestParam(defaultValue = "0") int desc,
            @RequestParam(defaultValue = "false") boolean force) {
        try {
            Map<String, Object> result = new java.util.HashMap<>();
            List<Map<String, Object>> files;
            int total = 0;
            
            // 115 map: order (file_name, file_size, file_type, user_utime)
            // asc: 1=asc, 0=desc. Controller receives desc: 1=desc, 0=asc.
            String ascParam = null;
            if (order != null) {
                ascParam = (desc == 1) ? "0" : "1";
            }

            boolean canUseTreeCache = !force && (type == null || type.isEmpty()) && (suffix == null || suffix.isEmpty()) && (order == null || order.isEmpty());
            
            if (canUseTreeCache) {
                try {
                    files = treeCacheService.listDirectoryContent(cid, limit, offset);
                    total = treeCacheService.getDirectoryTotalCount(cid);
                } catch (Exception e) {
                    Map<String, Object> paged = apiClient.getPagedFileList(cid, limit, offset, type, suffix, order, ascParam);
                    files = (List<Map<String, Object>>) paged.get("data");
                    total = (int) paged.get("total");
                }
            } else if (!force && (type == null || type.isEmpty()) && (suffix == null || suffix.isEmpty()) && (order == null || order.isEmpty()) && offset == 0 && limit >= 100) {
                files = directoryCacheService.getDirectoryContentCached(cid);
                total = files.size();
            } else {
                try {
                    if (order == null) directoryCacheService.invalidateContentCache(cid);
                } catch (Exception e) {
                    log.warn("刷新缓存失败: {}", e.getMessage());
                }
                Map<String, Object> paged = apiClient.getPagedFileList(cid, limit, offset, type, suffix, order, ascParam);
                files = (List<Map<String, Object>>) paged.get("data");
                total = (int) paged.get("total");
            }
            
            result.put("data", files);
            result.put("total", total);
            return ApiResponse.success(result);
        } catch (Exception e) {
            log.error("获取文件列表失败", e);
            return ApiResponse.error("获取文件列表失败: " + e.getMessage());
        }
    }

    /**
     * 搜索文件
     */
    @GetMapping("/search")
    public ApiResponse<Map<String, Object>> searchFiles(
            @RequestParam String search_value,
            @RequestParam(defaultValue = "100") int limit,
            @RequestParam(defaultValue = "0") int offset,
            @RequestParam(required = false) String cid) {
        try {
            Map<String, Object> result = apiClient.searchFiles(search_value, limit, offset, cid);
            return ApiResponse.success(result);
        } catch (Exception e) {
            log.error("搜索失败", e);
            throw new BusinessException("搜索失败: " + e.getMessage(), e);
        }
    }
}
