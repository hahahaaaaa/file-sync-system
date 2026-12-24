package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.entity.CrawlerTask;
import com.synccloud.filesync.entity.FollowCheckLog;
import com.synccloud.filesync.entity.FollowGlobalConfig;
import com.synccloud.filesync.entity.FollowSubscription;
import com.synccloud.filesync.service.FollowBarrier;
import com.synccloud.filesync.service.FollowConfigService;
import com.synccloud.filesync.service.FollowSubscriptionService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 追更监听接口（B1～B6）。
 *
 * <p>独立模块：不并入备份、不与备份周期共用调度任务、追更数据不进入备份包（S5 / D16）。
 */
@RestController
@RequestMapping("/follow")
@RequiredArgsConstructor
public class FollowController {

    private final FollowSubscriptionService subscriptionService;
    private final FollowConfigService configService;
    private final FollowBarrier barrier;

    /** 对已入库作品单本打追更标记。 */
    @PostMapping("/subscriptions")
    public ApiResponse<FollowSubscription> mark(@RequestBody Map<String, Object> body) {
        Long articleId = longValue(body.get("articleId"));
        if (articleId == null) {
            throw new com.synccloud.filesync.exception.BusinessException("请选择要追更的作品");
        }
        return ApiResponse.success("已加入追更", subscriptionService.mark(articleId));
    }

    /** 追更列表：被动查看状态，不产生任何站内提示。 */
    @GetMapping("/subscriptions")
    public ApiResponse<List<Map<String, Object>>> list() {
        return ApiResponse.success(subscriptionService.list());
    }

    @PatchMapping("/subscriptions/{id}")
    public ApiResponse<FollowSubscription> update(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        Boolean paused = boolValue(body.get("paused"));
        Boolean enabled = boolValue(body.get("enabled"));
        String cronOverride = body.get("cronOverride") == null ? null : String.valueOf(body.get("cronOverride"));
        return ApiResponse.success("已更新", subscriptionService.update(id, paused, enabled, cronOverride));
    }

    @DeleteMapping("/subscriptions/{id}")
    public ApiResponse<Void> unmark(@PathVariable Long id) {
        subscriptionService.unmark(id);
        return ApiResponse.success("已取消追更", null);
    }

    /** 手动触发整本重抓：走 UAA App API 口径（与需求 2 一致）。 */
    @PostMapping("/subscriptions/{id}/recrawl-full")
    public ApiResponse<Map<String, Object>> recrawlFull(@PathVariable Long id) {
        CrawlerTask task = subscriptionService.recrawlFull(id);
        return ApiResponse.success("已创建整本重抓任务", Map.of("taskId", task.getId(), "status", task.getStatus().name()));
    }

    @GetMapping("/subscriptions/{id}/logs")
    public ApiResponse<List<FollowCheckLog>> logs(@PathVariable Long id) {
        return ApiResponse.success(subscriptionService.logs(id));
    }

    @GetMapping("/config")
    public ApiResponse<FollowGlobalConfig> config() {
        return ApiResponse.success(configService.load());
    }

    @PutMapping("/config")
    public ApiResponse<FollowGlobalConfig> saveConfig(@RequestBody FollowGlobalConfig request) {
        return ApiResponse.success("已保存", configService.save(request));
    }

    /** 屏障状态（排查用）：state / pending / deadline。 */
    @GetMapping("/barrier")
    public ApiResponse<Map<Object, Object>> barrierState() {
        return ApiResponse.success(barrier.state());
    }

    private static Boolean boolValue(Object value) {
        if (value == null) return null;
        if (value instanceof Boolean b) return b;
        return Boolean.parseBoolean(value.toString());
    }

    private static Long longValue(Object value) {
        if (value == null) return null;
        if (value instanceof Number n) return n.longValue();
        try {
            return Long.parseLong(value.toString());
        } catch (Exception e) {
            return null;
        }
    }
}
