package com.synccloud.filesync.controller.sync;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.entity.FileFilterList;
import com.synccloud.filesync.service.sync.SyncBlacklistService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 同步配置控制器 - 黑白名单、过滤配置
 */
@Slf4j
@RestController
@RequestMapping("/sync")
@RequiredArgsConstructor
public class SyncConfigController {

    private final SyncBlacklistService syncBlacklistService;
    private final ObjectMapper objectMapper;

    /**
     * 获取黑名单（支持关键词搜索和日期筛选）
     */
    @GetMapping("/blacklist")
    public ApiResponse<List<FileFilterList>> getBlacklist(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String startDate,
            @RequestParam(required = false) String endDate) {
        return ApiResponse.success(syncBlacklistService.getBlacklist(keyword, startDate, endDate));
    }

    /**
     * 获取白名单（支持关键词搜索和日期筛选）
     */
    @GetMapping("/whitelist")
    public ApiResponse<List<FileFilterList>> getWhitelist(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String startDate,
            @RequestParam(required = false) String endDate) {
        return ApiResponse.success(syncBlacklistService.getWhitelist(keyword, startDate, endDate));
    }

    @GetMapping("/whitelist/export")
    public ResponseEntity<byte[]> exportWhitelist() {
        try {
            byte[] json = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(syncBlacklistService.getWhitelist());
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=whitelist.json")
                    .contentType(MediaType.parseMediaType("application/json; charset=UTF-8"))
                    .body(json);
        } catch (Exception e) {
            byte[] msg = ("导出失败: " + e.getMessage()).getBytes();
            return ResponseEntity.internalServerError()
                    .contentType(MediaType.TEXT_PLAIN)
                    .body(msg);
        }
    }

    @PostMapping("/whitelist/import")
    public ApiResponse<Integer> importWhitelist(@RequestBody List<WhitelistImportItem> items) {
        if (items == null || items.isEmpty()) {
            return ApiResponse.success("未导入任何数据", 0);
        }
        int ok = 0;
        for (WhitelistImportItem it : items) {
            if (it == null) continue;
            String fileId = it.fileId();
            if (fileId == null || fileId.isBlank()) continue;
            try {
                syncBlacklistService.addToWhitelist(fileId, it.pickCode(), it.fileName(), it.taskId(), it.reason());
                ok++;
            } catch (Exception ignored) {
            }
        }
        return ApiResponse.success("已导入 " + ok + " 条", ok);
    }

    /**
     * 导出黑名单
     */
    @GetMapping("/blacklist/export")
    public ResponseEntity<byte[]> exportBlacklist() {
        try {
            byte[] json = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(syncBlacklistService.getBlacklist());
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=blacklist.json")
                    .contentType(MediaType.parseMediaType("application/json; charset=UTF-8"))
                    .body(json);
        } catch (Exception e) {
            byte[] msg = ("导出失败: " + e.getMessage()).getBytes();
            return ResponseEntity.internalServerError()
                    .contentType(MediaType.TEXT_PLAIN)
                    .body(msg);
        }
    }

    /**
     * 导入黑名单
     */
    @PostMapping("/blacklist/import")
    public ApiResponse<Integer> importBlacklist(@RequestBody List<BlacklistImportItem> items) {
        if (items == null || items.isEmpty()) {
            return ApiResponse.success("未导入任何数据", 0);
        }
        int ok = 0;
        for (BlacklistImportItem it : items) {
            if (it == null) continue;
            String fileId = it.fileId();
            if (fileId == null || fileId.isBlank()) continue;
            try {
                syncBlacklistService.addToBlacklist(fileId, it.pickCode(), it.fileName(), it.taskId(), it.reason());
                ok++;
            } catch (Exception ignored) {
            }
        }
        return ApiResponse.success("已导入 " + ok + " 条", ok);
    }

    /**
     * 添加到黑名单
     */
    @PostMapping("/blacklist")
    public ApiResponse<Void> addToBlacklist(
            @RequestParam String fileId,
            @RequestParam(required = false) String pickCode,
            @RequestParam(required = false) String fileName,
            @RequestParam(required = false) Long taskId,
            @RequestParam(required = false) String reason) {
        syncBlacklistService.addToBlacklist(fileId, pickCode, fileName, taskId, reason);
        return ApiResponse.success("已添加到黑名单", null);
    }

    /**
     * 添加到白名单
     */
    @PostMapping("/whitelist")
    public ApiResponse<Void> addToWhitelist(
            @RequestParam String fileId,
            @RequestParam(required = false) String pickCode,
            @RequestParam(required = false) String fileName,
            @RequestParam(required = false) Long taskId,
            @RequestParam(required = false) String reason) {
        syncBlacklistService.addToWhitelist(fileId, pickCode, fileName, taskId, reason);
        return ApiResponse.success("已添加到白名单", null);
    }

    /**
     * 从黑/白名单移除
     */
    @DeleteMapping("/filterlist/{id}")
    public ApiResponse<Void> removeFromFilterList(@PathVariable Long id) {
        syncBlacklistService.removeFromFilterList(id);
        return ApiResponse.success("已移除", null);
    }

    /**
     * 手动下载黑名单文件
     */
    @PostMapping("/blacklist/{id}/download")
    public ApiResponse<Boolean> downloadBlacklistFile(
            @PathVariable Long id,
            @RequestParam String localPath) {
        if (isWindowsClientPath(localPath)) {
            return ApiResponse.error("Windows 客户端路径不能交给后端黑名单下载接口，请使用 Windows 客户端下载");
        }
        boolean success = syncBlacklistService.downloadBlacklistFile(id, localPath);
        return success ? ApiResponse.success("下载成功", true) : ApiResponse.error("下载失败");
    }

    /**
     * 批量下载黑名单文件
     */
    @PostMapping("/blacklist/batch-download")
    public ApiResponse<Integer> batchDownloadBlacklistFiles(
            @RequestBody List<Long> filterListIds,
            @RequestParam String localPath) {
        if (isWindowsClientPath(localPath)) {
            return ApiResponse.error("Windows 客户端路径不能交给后端黑名单下载接口，请使用 Windows 客户端下载");
        }
        int successCount = 0;
        for (Long id : filterListIds) {
            if (syncBlacklistService.downloadBlacklistFile(id, localPath)) {
                successCount++;
            }
        }
        return ApiResponse.success("成功下载 " + successCount + " 个文件", successCount);
    }

    /**
     * 批量添加到黑名单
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
                syncBlacklistService.addToBlacklist(fileId, it.pickCode(), it.fileName(), it.taskId(), it.reason());
                ok++;
            } catch (Exception ignored) {
            }
        }
        return ApiResponse.success("已添加 " + ok + " 条", ok);
    }

    /**
     * 批量从黑名单移除（按ID列表）
     */
    @PostMapping("/blacklist/batch-remove")
    public ApiResponse<Integer> batchRemoveFromBlacklist(@RequestBody List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return ApiResponse.success("未移除任何数据", 0);
        }
        int ok = 0;
        for (Long id : ids) {
            try {
                syncBlacklistService.removeFromFilterList(id);
                ok++;
            } catch (Exception ignored) {
            }
        }
        return ApiResponse.success("已移除 " + ok + " 条", ok);
    }

    /**
     * 按fileId批量从黑名单移除
     */
    @PostMapping("/blacklist/remove-by-fileid")
    public ApiResponse<Integer> batchRemoveBlacklistByFileId(@RequestBody List<String> fileIds) {
        if (fileIds == null || fileIds.isEmpty()) {
            return ApiResponse.success("未移除任何数据", 0);
        }
        int ok = syncBlacklistService.batchRemoveBlacklistByFileIds(fileIds);
        return ApiResponse.success("已移除 " + ok + " 条", ok);
    }

    // ==================== 任务级黑白名单 ====================

    @GetMapping("/blacklist/task/{taskId}")
    public ApiResponse<List<FileFilterList>> getBlacklistByTask(@PathVariable Long taskId) {
        return ApiResponse.success(syncBlacklistService.getBlacklistByTaskId(taskId));
    }

    @GetMapping("/whitelist/task/{taskId}")
    public ApiResponse<List<FileFilterList>> getWhitelistByTask(@PathVariable Long taskId) {
        return ApiResponse.success(syncBlacklistService.getWhitelistByTaskId(taskId));
    }

    public record WhitelistImportItem(String fileId, String pickCode, String fileName, Long taskId, String reason) {
    }

    public record BlacklistImportItem(String fileId, String pickCode, String fileName, Long taskId, String reason) {
    }

    public record BlacklistBatchItem(String fileId, String pickCode, String fileName, Long taskId, String reason) {
    }

    private boolean isWindowsClientPath(String path) {
        if (path == null || path.isBlank()) {
            return false;
        }
        String normalized = path.replace('/', '\\');
        return normalized.matches("^[A-Za-z]:\\\\.*")
                || normalized.startsWith("\\\\?\\")
                || normalized.startsWith("\\\\");
    }
}
