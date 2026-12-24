package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.service.ComicService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * UAA 漫画接口（C1～C3）：发现（排行 / 搜索 / 目录）、采集。
 *
 * <p>登录态与小说一致，直接使用 UAA 站点账户池（crawler_site_account），不单独维护漫画凭证。
 *
 * <p>任务类型复用 CRAWL_LIST / CRAWL_DETAIL，不新增枚举值；漫画用 content_type=comic 区分。
 */
@RestController
@RequestMapping("/comic")
@RequiredArgsConstructor
public class ComicController {

    private final ComicService comicService;

    /** 发现：传 comicId 取目录，否则按 keyword 搜索；搜索必须同时带 page + size。 */
    @GetMapping("/discovery")
    public ApiResponse<Map<String, Object>> discovery(
            @RequestParam(required = false) String comicId,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) Long accountId) {
        return ApiResponse.success(comicService.discovery(comicId, keyword, page, size, accountId));
    }

    @PostMapping("/catalog")
    public ApiResponse<Map<String, Object>> saveCatalog(@RequestBody Map<String, Object> body) {
        return ApiResponse.success(comicService.saveCatalog(text(body, "comicId"), longValue(body.get("accountId"))));
    }

    /** 采集：拉目录 + 逐话下载图片 + 上传对象存储 + 写 object key（全量，无话数上限）。 */
    @PostMapping("/collect")
    public ApiResponse<Map<String, Object>> collect(@RequestBody Map<String, Object> body) {
        String comicId = text(body, "comicId");
        Long accountId = longValue(body.get("accountId"));
        return ApiResponse.success("采集完成", comicService.collect(comicId, accountId));
    }

    /** 仅创建采集任务（沿用采集链路，任务类型不新增枚举值）。 */
    @PostMapping("/task")
    public ApiResponse<Map<String, Object>> createTask(@RequestBody Map<String, Object> body) {
        String comicId = text(body, "comicId");
        var task = comicService.createCollectTask(comicId, text(body, "startUrl"));
        return ApiResponse.success("任务已创建", Map.of("taskId", task.getId(), "status", task.getStatus().name()));
    }

    private static String text(Map<String, Object> body, String key) {
        Object value = body == null ? null : body.get(key);
        return value == null ? null : value.toString();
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
