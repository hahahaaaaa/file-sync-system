package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.dto.UnifiedHistoryView;
import com.synccloud.filesync.entity.SyncHistory;
import com.synccloud.filesync.service.HistoryService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;

/**
 * 历史记录控制器
 */
@Slf4j
@RestController
@RequestMapping("/history")
@RequiredArgsConstructor
public class HistoryController {
    
    private final HistoryService historyService;
    
    /**
     * 获取统一历史记录（分页，支持筛选）
     */
    @GetMapping("/unified")
    public ApiResponse<Page<UnifiedHistoryView>> getUnifiedHistory(
            @RequestParam(required = false) String source,
            @RequestParam(required = false) Long taskId,
            @RequestParam(required = false) String operationType,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(historyService.getUnifiedHistory(source, taskId, operationType, status, page, size));
    }

    /**
     * 获取历史记录（分页，支持筛选）
     */
    @GetMapping
    public ApiResponse<Page<SyncHistory>> getHistory(
            @RequestParam(required = false) Long taskId,
            @RequestParam(required = false) String operationType,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(historyService.getHistory(taskId, operationType, status, page, size));
    }
    
    /**
     * 导出CSV
     */
    @GetMapping("/export")
    public ResponseEntity<byte[]> exportCsv(
            @RequestParam(required = false) String source,
            @RequestParam(required = false) Long taskId,
            @RequestParam(required = false) String operationType,
            @RequestParam(required = false) String status) {
        
        String csv = historyService.exportToCsv(
                normalizeNullable(source),
                taskId,
                normalizeNullable(operationType),
                normalizeNullable(status)
        );
        String csvWithBom = "\uFEFF" + csv;
        byte[] bytes = csvWithBom.getBytes(StandardCharsets.UTF_8);
        
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=sync_history.csv")
                .contentType(MediaType.parseMediaType("text/csv; charset=UTF-8"))
                .body(bytes);
    }
    
    /**
     * 获取任务统计
     */
    @GetMapping("/stats/{taskId}")
    public ApiResponse<HistoryService.TaskStatistics> getTaskStats(@PathVariable Long taskId) {
        return ApiResponse.success(historyService.getTaskStatistics(taskId));
    }

    @GetMapping("/unified/stats")
    public ApiResponse<HistoryService.TaskStatistics> getUnifiedStats(
            @RequestParam(required = false) String source,
            @RequestParam(required = false) Long taskId,
            @RequestParam(required = false) String operationType) {
        return ApiResponse.success(historyService.getUnifiedTaskStatistics(normalizeNullable(source), taskId, normalizeNullable(operationType)));
    }

    @DeleteMapping("/clear")
    public ApiResponse<Void> clearAll() {
        historyService.clearAllHistory();
        return ApiResponse.success("已清空历史记录", null);
    }

    private String normalizeNullable(String v) {
        if (v == null) return null;
        String t = v.trim();
        if (t.isEmpty()) return null;
        if ("null".equalsIgnoreCase(t) || "undefined".equalsIgnoreCase(t)) return null;
        return t;
    }
}
