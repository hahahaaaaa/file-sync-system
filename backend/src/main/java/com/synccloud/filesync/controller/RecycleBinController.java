package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.entity.SyncHistory;
import com.synccloud.filesync.entity.OAuthToken;
import com.synccloud.filesync.repository.OAuthTokenRepository;
import com.synccloud.filesync.repository.SyncHistoryRepository;
import com.synccloud.filesync.service.RecycleBinService;
import com.synccloud.filesync.storage.StorageProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 回收站控制器 — 通过 RecycleBinService 接口解耦，支持多云存储扩展
 */
@Slf4j
@RestController
@RequestMapping("/recycle-bin")
@RequiredArgsConstructor
public class RecycleBinController {

    private final RecycleBinService recycleBinService;
    private final SyncHistoryRepository historyRepository;
    private final OAuthTokenRepository oAuthTokenRepository;

    /**
     * 获取回收站文件列表
     */
    @GetMapping("/list")
    public ApiResponse<Map<String, Object>> list(
            @RequestParam(defaultValue = "30") int limit,
            @RequestParam(defaultValue = "0") int offset,
            @RequestParam(required = false) String accountId) {
        log.debug("获取回收站列表: limit={}, offset={}, accountId={}", limit, offset, accountId);
        try {
            Map<String, Object> result = recycleBinService.list(limit, offset, accountId);
            long total = result.get("total") instanceof Number n ? n.longValue() : 0L;
            log.info("获取回收站列表成功: 共 {} 条, offset={}, accountId={}", total, offset, accountId);
            return ApiResponse.success(result);
        } catch (Exception e) {
            log.error("获取回收站列表失败: limit={}, offset={}, accountId={}", limit, offset, accountId, e);
            return ApiResponse.error("获取回收站列表失败: " + e.getMessage());
        }
    }

    /**
     * 还原回收站文件/文件夹
     * 请求体：{ "tids": ["id1", "id2", ...], "accountId": "xxx", "fileNames": {"id1": "name1", ...}, "filePaths": {"id1": "path1", ...} }
     */
    @PostMapping("/revert")
    public ApiResponse<Map<String, Object>> revert(@RequestBody Map<String, Object> request) {
        Object tidsObj = request.get("tids");
        if (!(tidsObj instanceof List<?> rawList) || rawList.isEmpty()) {
            return ApiResponse.error("参数缺失：tids 不能为空");
        }
        List<String> tids = rawList.stream().map(Object::toString).toList();
        String accountId = request.get("accountId") instanceof String s ? s : null;
        Map<String, String> fileNames = extractStringMap(request, "fileNames");
        Map<String, String> filePaths = extractStringMap(request, "filePaths");
        log.info("还原回收站文件: tids={}, accountId={}", tids, accountId);
        long start = System.currentTimeMillis();
        try {
            Map<String, Object> result = recycleBinService.revert(tids, accountId);
            boolean state = Boolean.TRUE.equals(result.get("state"));
            long cost = System.currentTimeMillis() - start;

            if (state) {
                log.info("还原回收站文件成功: tids={}, accountId={}, 耗时={}ms", tids, accountId, cost);
                saveHistory(tids, SyncHistory.OperationType.RECYCLE_BIN_REVERT,
                        SyncHistory.OperationStatus.SUCCESS, null, cost, accountId, fileNames, filePaths);
                return ApiResponse.success("还原成功", result);
            } else {
                String msg = String.valueOf(result.get("message"));
                log.warn("还原回收站文件失败: tids={}, accountId={}, msg={}, 耗时={}ms", tids, accountId, msg, cost);
                saveHistory(tids, SyncHistory.OperationType.RECYCLE_BIN_REVERT,
                        SyncHistory.OperationStatus.FAILED, msg, cost, accountId, fileNames, filePaths);
                return ApiResponse.error("还原失败: " + msg);
            }
        } catch (Exception e) {
            long cost = System.currentTimeMillis() - start;
            log.error("还原回收站文件异常: tids={}, accountId={}, 耗时={}ms", tids, accountId, cost, e);
            saveHistory(tids, SyncHistory.OperationType.RECYCLE_BIN_REVERT,
                    SyncHistory.OperationStatus.FAILED, e.getMessage(), cost, accountId, fileNames, filePaths);
            return ApiResponse.error("还原失败: " + e.getMessage());
        }
    }

    /**
     * 删除回收站文件/文件夹，或清空回收站
     * 请求体：{ "tids": ["id1", "id2", ...], "accountId": "xxx", "fileNames": {"id1": "name1", ...}, "filePaths": {"id1": "path1", ...} }  — tids 为空数组时清空回收站
     */
    @PostMapping("/delete")
    public ApiResponse<Boolean> delete(@RequestBody Map<String, Object> request) {
        Object tidsObj = request.get("tids");
        List<String> tids = null;
        if (tidsObj instanceof List<?> rawList && !rawList.isEmpty()) {
            tids = rawList.stream().map(Object::toString).toList();
        }
        String accountId = request.get("accountId") instanceof String s ? s : null;
        Map<String, String> fileNames = extractStringMap(request, "fileNames");
        Map<String, String> filePaths = extractStringMap(request, "filePaths");
        boolean isClear = (tids == null || tids.isEmpty());
        log.info(isClear ? "清空回收站: accountId={}" : "删除回收站文件: tids={}, accountId={}",
                isClear ? accountId : tids, isClear ? null : accountId);
        long start = System.currentTimeMillis();
        try {
            boolean success = recycleBinService.delete(tids, accountId);
            long cost = System.currentTimeMillis() - start;
            if (success) {
                log.info(isClear ? "清空回收站成功: accountId={}, 耗时={}ms" : "删除回收站文件成功: tids={}, accountId={}, 耗时={}ms",
                        isClear ? accountId : tids, isClear ? cost : accountId, isClear ? null : cost);
                List<String> histTids = isClear ? List.of("ALL") : tids;
                Map<String, String> histFileNames = isClear ? Map.of("ALL", "清空回收站") : fileNames;
                Map<String, String> histFilePaths = isClear ? Map.of("ALL", "") : filePaths;
                saveHistory(histTids, SyncHistory.OperationType.RECYCLE_BIN_DELETE,
                        SyncHistory.OperationStatus.SUCCESS, isClear ? "清空回收站" : null, cost, accountId, histFileNames, histFilePaths);
                return ApiResponse.success(isClear ? "回收站已清空" : "删除成功", true);
            } else {
                log.warn(isClear ? "清空回收站失败: accountId={}, 耗时={}ms" : "删除回收站文件失败: tids={}, accountId={}, 耗时={}ms",
                        isClear ? accountId : tids, isClear ? cost : accountId, isClear ? null : cost);
                List<String> histTids = isClear ? List.of("ALL") : (tids != null ? tids : List.of());
                Map<String, String> histFileNames = isClear ? Map.of("ALL", "清空回收站") : fileNames;
                Map<String, String> histFilePaths = isClear ? Map.of("ALL", "") : filePaths;
                saveHistory(histTids, SyncHistory.OperationType.RECYCLE_BIN_DELETE,
                        SyncHistory.OperationStatus.FAILED, "API返回失败", cost, accountId, histFileNames, histFilePaths);
                return ApiResponse.error("删除失败");
            }
        } catch (Exception e) {
            long cost = System.currentTimeMillis() - start;
            log.error(isClear ? "清空回收站异常: accountId={}, 耗时={}ms" : "删除回收站文件异常: tids={}, accountId={}, 耗时={}ms",
                    isClear ? accountId : tids, isClear ? cost : accountId, isClear ? null : cost, e);
            List<String> histTids = isClear ? List.of("ALL") : (tids != null ? tids : List.of());
            Map<String, String> histFileNames = isClear ? Map.of("ALL", "清空回收站") : fileNames;
            Map<String, String> histFilePaths = isClear ? Map.of("ALL", "") : filePaths;
            saveHistory(histTids, SyncHistory.OperationType.RECYCLE_BIN_DELETE,
                    SyncHistory.OperationStatus.FAILED, e.getMessage(), cost, accountId, histFileNames, histFilePaths);
            return ApiResponse.error("删除失败: " + e.getMessage());
        }
    }

    // ---- 内部辅助 ----

    @SuppressWarnings("unchecked")
    private Map<String, String> extractStringMap(Map<String, Object> request, String key) {
        Object obj = request.get(key);
        if (obj instanceof Map<?, ?> map) {
            try {
                return (Map<String, String>) map;
            } catch (ClassCastException e) {
                Map<String, String> result = new java.util.HashMap<>();
                map.forEach((k, v) -> result.put(String.valueOf(k), String.valueOf(v)));
                return result;
            }
        }
        return Collections.emptyMap();
    }

    /**
     * 通过 accountId 字符串查找 OAuthToken 数据库主键ID
     */
    private Long resolveCloudAccountId(String accountId) {
        if (accountId == null || accountId.isBlank()) return null;
        // 先尝试按数据库主键查找
        try {
            Long dbId = Long.parseLong(accountId);
            if (oAuthTokenRepository.findById(dbId).isPresent()) {
                return dbId;
            }
        } catch (NumberFormatException ignored) {}
        // 按 accountId 字段查找，返回数据库主键
        return oAuthTokenRepository.findByAccountId(accountId)
                .map(OAuthToken::getId)
                .orElse(null);
    }

    private void saveHistory(List<String> tids, SyncHistory.OperationType opType,
                             SyncHistory.OperationStatus status, String errorMessage,
                             long durationMs, String accountId,
                             Map<String, String> fileNames, Map<String, String> filePaths) {
        try {
            Long cloudAccountId = resolveCloudAccountId(accountId);
            for (String tid : tids) {
                String displayName = fileNames.getOrDefault(tid, tid);
                String cloudPath = filePaths.getOrDefault(tid, "");
                // 拼接完整云端路径：原目录 + 文件名
                if (!cloudPath.isEmpty() && !displayName.equals(tid)) {
                    cloudPath = cloudPath.endsWith("/") ? cloudPath + displayName : cloudPath + "/" + displayName;
                } else if (cloudPath.isEmpty()) {
                    cloudPath = displayName;
                }
                historyRepository.save(SyncHistory.builder()
                        .syncTaskId(0L)
                        .provider(StorageProvider.CLOUD115)
                        .cloudAccountId(cloudAccountId)
                        .operationType(opType)
                        .fileName(displayName)
                        .cloudPath(cloudPath)
                        .status(status)
                        .errorMessage(errorMessage)
                        .durationMs(durationMs)
                        .build());
            }
        } catch (Exception e) {
            log.warn("写入回收站历史记录失败: opType={}, tids={}", opType, tids, e);
        }
    }
}
