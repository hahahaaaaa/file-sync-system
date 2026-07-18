package com.synccloud.filesync.controller.sync;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.service.sync.SyncBlacklistService;
import com.synccloud.filesync.service.sync.SyncConcurrencyService;
import com.synccloud.filesync.service.sync.SyncPreviewService;
import com.synccloud.filesync.service.sync.SyncStatsExportService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * 同步统计控制器 - 预览、统计、导入导出、并发状态
 */
@Slf4j
@RestController
@RequestMapping("/sync")
@RequiredArgsConstructor
public class SyncStatsController {

    private final SyncPreviewService syncPreviewService;
    private final SyncStatsExportService syncStatsExportService;
    private final SyncConcurrencyService syncConcurrencyService;
    private final SyncBlacklistService syncBlacklistService;

    /**
     * 获取总同步字节数
     */
    @GetMapping("/stats/total-synced")
    public ApiResponse<Long> getTotalSyncedBytes() {
        return ApiResponse.success(syncBlacklistService.getTotalSyncedBytes());
    }

    // ==================== 同步预览 ====================

    @PostMapping("/tasks/{id}/preview")
    public ApiResponse<com.synccloud.filesync.dto.SyncPreviewDTO> previewSync(@PathVariable Long id) {
        return ApiResponse.success(syncPreviewService.previewSync(id));
    }

    // ==================== 同步统计仪表盘 ====================

    @GetMapping("/stats")
    public ApiResponse<com.synccloud.filesync.dto.SyncStatsDTO> getSyncStats(
            @RequestParam(required = false) Long taskId,
            @RequestParam(defaultValue = "day") String granularity) {
        return ApiResponse.success(syncStatsExportService.getSyncStats(taskId, granularity));
    }

    @GetMapping("/stats/overall")
    public ApiResponse<com.synccloud.filesync.dto.SyncStatsDTO.OverallSummary> getOverallStats() {
        return ApiResponse.success(syncStatsExportService.getOverallSummary());
    }

    // ==================== 并发控制 ====================

    @GetMapping("/concurrency/status")
    public ApiResponse<Map<String, Object>> getConcurrencyStatus() {
        return ApiResponse.success(syncConcurrencyService.getConcurrencyStatus());
    }

    @PutMapping("/concurrency/config")
    public ApiResponse<Void> updateConcurrencyConfig(@RequestBody Map<String, Integer> req) {
        Integer max = req.get("maxConcurrentTasks");
        if (max != null) {
            syncConcurrencyService.setMaxConcurrentTasks(max);
        }
        return ApiResponse.success("更新成功", null);
    }

    // ==================== 导入/导出配置 ====================

    @GetMapping("/tasks/export")
    public ResponseEntity<byte[]> exportAllTasks() {
        try {
            byte[] json = syncStatsExportService.exportAllTasks().getBytes(StandardCharsets.UTF_8);
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=sync-tasks-export.json")
                    .contentType(MediaType.parseMediaType("application/json; charset=UTF-8"))
                    .body(json);
        } catch (Exception e) {
            byte[] msg = ("导出失败: " + e.getMessage()).getBytes();
            return ResponseEntity.internalServerError()
                    .contentType(MediaType.TEXT_PLAIN)
                    .body(msg);
        }
    }

    @GetMapping("/tasks/{id}/export")
    public ResponseEntity<byte[]> exportTask(@PathVariable Long id) {
        try {
            byte[] json = syncStatsExportService.exportTask(id).getBytes(StandardCharsets.UTF_8);
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=sync-task-" + id + ".json")
                    .contentType(MediaType.parseMediaType("application/json; charset=UTF-8"))
                    .body(json);
        } catch (Exception e) {
            byte[] msg = ("导出失败: " + e.getMessage()).getBytes();
            return ResponseEntity.internalServerError()
                    .contentType(MediaType.TEXT_PLAIN)
                    .body(msg);
        }
    }

    @PostMapping("/tasks/import")
    public ApiResponse<Integer> importTasks(@RequestBody String jsonConfig) {
        int count = syncStatsExportService.importTasks(jsonConfig);
        return ApiResponse.success("已导入 " + count + " 个任务", count);
    }
}
