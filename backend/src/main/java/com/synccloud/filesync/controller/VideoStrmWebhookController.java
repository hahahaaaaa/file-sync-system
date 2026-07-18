package com.synccloud.filesync.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.service.VideoStrmWebhookService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@Slf4j
@RestController
@RequestMapping({"/webhook", "/api/webhook"})
@RequiredArgsConstructor
public class VideoStrmWebhookController {

    private final VideoStrmWebhookService webhookService;

    @PostMapping("/emby")
    public ResponseEntity<ApiResponse<Void>> handleEmbyWebhook(
            @RequestBody JsonNode payload,
            @RequestParam(value = "taskId", required = false) Long taskId) {
        try {
            webhookService.handleEmbyWebhook(payload, taskId);
            return ResponseEntity.ok(ApiResponse.success(null));
        } catch (Exception e) {
            log.error("处理Emby webhook失败: {}", e.getMessage(), e);
            return ResponseEntity.ok(ApiResponse.error(e.getMessage()));
        }
    }

    @PostMapping("/jellyfin")
    public ResponseEntity<ApiResponse<Void>> handleJellyfinWebhook(
            @RequestBody JsonNode payload,
            @RequestParam(value = "taskId", required = false) Long taskId) {
        try {
            webhookService.handleJellyfinWebhook(payload, taskId);
            return ResponseEntity.ok(ApiResponse.success(null));
        } catch (Exception e) {
            log.error("处理Jellyfin webhook失败: {}", e.getMessage(), e);
            return ResponseEntity.ok(ApiResponse.error(e.getMessage()));
        }
    }

    @GetMapping("/url")
    public ResponseEntity<ApiResponse<Map<String, String>>> getWebhookUrls(
            @RequestParam(value = "taskId", required = false) Long taskId) {
        try {
            Map<String, String> urls = webhookService.getWebhookUrls(taskId);
            return ResponseEntity.ok(ApiResponse.success(urls));
        } catch (Exception e) {
            log.error("获取Webhook URL失败: {}", e.getMessage(), e);
            return ResponseEntity.ok(ApiResponse.error(e.getMessage()));
        }
    }
}
