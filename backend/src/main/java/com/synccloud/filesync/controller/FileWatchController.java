package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.dto.FileWatchMetricsDTO;
import com.synccloud.filesync.service.FileWatchService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

/**
 * 文件监控控制器
 * 提供监控指标查询和测试功能
 *
 * <p>应用已配置 {@code server.servlet.context-path=/api}，这里不能再写 /api 前缀，
 * 否则实际路径变成 {@code /api/api/file-watch/...}（2026-12-02 修复）。</p>
 */
@Slf4j
@RestController
@RequestMapping("/file-watch")
@RequiredArgsConstructor
public class FileWatchController {
    
    private final FileWatchService fileWatchService;
    
    /**
     * 获取文件监控指标
     */
    @GetMapping("/metrics")
    public ApiResponse<FileWatchMetricsDTO> getMetrics() {
        try {
            FileWatchMetricsDTO metrics = fileWatchService.getMetrics();
            return ApiResponse.success(metrics);
        } catch (Exception e) {
            log.error("获取文件监控指标失败", e);
            return ApiResponse.error("获取失败: " + e.getMessage());
        }
    }
    
    /**
     * 重置统计计数器
     */
    @PostMapping("/metrics/reset")
    public ApiResponse<Void> resetMetrics() {
        try {
            fileWatchService.resetMetrics();
            return ApiResponse.success(null);
        } catch (Exception e) {
            log.error("重置统计计数器失败", e);
            return ApiResponse.error("重置失败: " + e.getMessage());
        }
    }
}
