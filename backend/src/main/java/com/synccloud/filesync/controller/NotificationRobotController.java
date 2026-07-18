package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.entity.NotificationRobotConfig;
import com.synccloud.filesync.service.RobotNotificationService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/notification-robot")
@RequiredArgsConstructor
public class NotificationRobotController {
    private final RobotNotificationService robotNotificationService;

    @GetMapping
    public ApiResponse<List<NotificationRobotConfig>> findAll() {
        return ApiResponse.success(robotNotificationService.findAll());
    }

    @GetMapping("/{id}")
    public ApiResponse<NotificationRobotConfig> findById(@PathVariable Long id) {
        return robotNotificationService.findById(id)
                .map(ApiResponse::success)
                .orElse(ApiResponse.error("配置不存在"));
    }

    @PostMapping
    public ApiResponse<NotificationRobotConfig> create(@RequestBody NotificationRobotConfig config) {
        return ApiResponse.success(robotNotificationService.save(config));
    }

    @PutMapping("/{id}")
    public ApiResponse<NotificationRobotConfig> update(@PathVariable Long id, @RequestBody NotificationRobotConfig config) {
        config.setId(id);
        return ApiResponse.success(robotNotificationService.save(config));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        robotNotificationService.delete(id);
        return ApiResponse.success(null);
    }

    @PostMapping("/{id}/test")
    public ApiResponse<Boolean> test(@PathVariable Long id) {
        boolean success = robotNotificationService.testConnection(id);
        return ApiResponse.success(success);
    }

    @PostMapping("/send")
    public ApiResponse<Void> sendNotification(@RequestBody Map<String, String> request) {
        String title = request.get("title");
        String message = request.get("message");
        robotNotificationService.notifyAllEnabled(title, message);
        return ApiResponse.success(null);
    }
}
