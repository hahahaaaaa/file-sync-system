package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.service.LogStreamService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/logs")
@RequiredArgsConstructor
public class LogStreamController {
    private final LogStreamService logStreamService;

    @GetMapping("/recent")
    public ApiResponse<List<LogStreamService.LogEvent>> recent(@RequestParam(defaultValue = "200") int limit) {
        return ApiResponse.success(logStreamService.recent(limit));
    }

    @GetMapping("/export")
    public ResponseEntity<String> export(
            @RequestParam(required = false) String level,
            @RequestParam(required = false) String keyword) {
        List<LogStreamService.LogEvent> logs = logStreamService.recent(1000);
        
        StringBuilder content = new StringBuilder();
        DateTimeFormatter formatter = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss");
        
        for (LogStreamService.LogEvent log : logs) {
            if (level != null && !level.isEmpty() && !level.equals(log.getLevel())) {
                continue;
            }
            
            if (keyword != null && !keyword.isEmpty() && 
                !log.getMessage().toLowerCase().contains(keyword.toLowerCase())) {
                continue;
            }
            
            String timestamp = LocalDateTime.now().format(formatter);
            content.append(String.format("[%s] [%s] [%s] [%s] %s%n",
                    timestamp,
                    log.getLevel(),
                    log.getThread(),
                    log.getLogger(),
                    log.getMessage()));
        }
        
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.TEXT_PLAIN);
        headers.setContentDispositionFormData("attachment", 
                "system-logs-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".txt");
        
        return ResponseEntity.ok()
                .headers(headers)
                .body(content.toString());
    }

    @GetMapping("/test")
    public ApiResponse<String> test(@RequestParam(defaultValue = "INFO") String level) {
        Map<String, Object> extra = new HashMap<>();
        extra.put("test", "true");
        extra.put("timestamp", System.currentTimeMillis());
        
        switch (level.toUpperCase()) {
            case "WARN":
                logStreamService.warn("LogStreamController", "这是一条测试 WARN 日志", extra);
                break;
            case "ERROR":
                logStreamService.error("LogStreamController", "这是一条测试 ERROR 日志", extra);
                break;
            default:
                logStreamService.info("LogStreamController", "这是一条测试 INFO 日志", extra);
        }
        
        return ApiResponse.success("日志已推送，请检查前端是否收到");
    }

    @GetMapping("/ws-log")
    public ApiResponse<List<LogStreamService.LogEvent>> getLogs(
            @RequestParam(defaultValue = "200") int limit,
            @RequestParam(required = false) String level,
            @RequestParam(required = false) String keyword) {
        
        List<LogStreamService.LogEvent> logs = logStreamService.recent(limit);
        
        // 按级别过滤
        if (level != null && !level.isEmpty()) {
            logs = logs.stream()
                    .filter(log -> level.equalsIgnoreCase(log.getLevel()))
                    .collect(Collectors.toList());
        }
        
        // 按关键词搜索
        if (keyword != null && !keyword.isEmpty()) {
            String lowerKeyword = keyword.toLowerCase();
            logs = logs.stream()
                    .filter(log -> 
                        log.getMessage().toLowerCase().contains(lowerKeyword) ||
                        log.getLogger().toLowerCase().contains(lowerKeyword) ||
                        log.getThread().toLowerCase().contains(lowerKeyword))
                    .collect(Collectors.toList());
        }
        
        return ApiResponse.success(logs);
    }
}
