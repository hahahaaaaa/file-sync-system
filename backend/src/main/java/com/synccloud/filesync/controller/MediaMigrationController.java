package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.media.MediaMigrationService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 存量图片迁移（PG → silo）运维接口。
 *
 * <p>三步走：{@code GET /media/migration/preview} 盘点 → {@code POST .../run?dryRun=true} 预演 →
 * {@code POST .../run} 正式迁移。清空原始 HTML 需要额外 {@code clearHtml=true&confirm=DELETE_HTML}。
 *
 * <p>为什么不做成页面按钮：这是低频、不可逆的运维操作，接口 + 文档更可控；页面入口若需要再加。
 */
@RestController
@RequestMapping("/media/migration")
@RequiredArgsConstructor
public class MediaMigrationController {

    private static final String CONFIRM_TOKEN = "DELETE_HTML";

    private final MediaMigrationService migrationService;

    @GetMapping("/preview")
    public ApiResponse<Map<String, Object>> preview() {
        return ApiResponse.success(migrationService.preview());
    }

    @PostMapping("/run")
    public ApiResponse<MediaMigrationService.Report> run(
            @RequestParam(defaultValue = "false") boolean dryRun,
            @RequestParam(required = false) Integer batchSize,
            @RequestParam(required = false) Integer maxRows,
            @RequestParam(defaultValue = "false") boolean clearHtml,
            @RequestParam(required = false) String confirm) {
        if (clearHtml && !dryRun && !CONFIRM_TOKEN.equalsIgnoreCase(confirm == null ? "" : confirm.trim())) {
            throw new BusinessException("清空原始 HTML 不可逆：请带 confirm=DELETE_HTML，或先 dryRun=true 预演");
        }
        return ApiResponse.success(migrationService.run(
                MediaMigrationService.Options.of(dryRun, batchSize, maxRows, clearHtml)));
    }
}
