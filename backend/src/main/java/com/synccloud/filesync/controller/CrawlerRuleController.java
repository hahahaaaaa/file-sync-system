package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.service.CrawlerRuleService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/crawler")
@RequiredArgsConstructor
public class CrawlerRuleController {
    private final CrawlerRuleService ruleService;

    @GetMapping("/rules/{type}")
    public ApiResponse<List<Map<String, Object>>> list(@PathVariable String type) {
        return ApiResponse.success(ruleService.displayRules(type));
    }

    @PostMapping("/rules/{type}")
    public ApiResponse<Map<String, Object>> create(@PathVariable String type, @RequestBody Map<String, Object> rule) {
        return ApiResponse.success(ruleService.createRule(type, rule));
    }

    @PutMapping("/rules/{type}/{id}")
    public ApiResponse<Map<String, Object>> update(@PathVariable String type,
                                                   @PathVariable String id,
                                                   @RequestBody Map<String, Object> rule) {
        return ApiResponse.success(ruleService.updateRule(type, id, rule));
    }

    /** 批量重排：body 为 [{id, order}]，按 order 落位后重编 0..n-1，返回重排后的完整列表。 */
    @PostMapping("/rules/{type}/reorder")
    public ApiResponse<List<Map<String, Object>>> reorder(@PathVariable String type,
                                                          @RequestBody List<Map<String, Object>> items) {
        return ApiResponse.success(ruleService.reorderRules(type, items));
    }

    @DeleteMapping("/rules/{type}/{id}")
    public ApiResponse<Void> delete(@PathVariable String type, @PathVariable String id) {
        ruleService.deleteRule(type, id);
        return ApiResponse.success(null);
    }

    /**
     * 导入规则。mode=append（默认，新增）| replace（覆盖）。
     * 导入前前端会先展示预览并让用户选导入方式；这里只负责按模式落盘。
     */
    @PostMapping("/rules/{type}/import")
    public ApiResponse<Map<String, Object>> importRules(@PathVariable String type,
                                                        @RequestParam(value = "mode", defaultValue = "append") String mode,
                                                        @RequestBody List<Map<String, Object>> rules) {
        return ApiResponse.success(ruleService.importRules(type, rules, mode));
    }

    @GetMapping("/rules/{type}/export")
    public ResponseEntity<byte[]> export(@PathVariable String type) {
        String filename = ruleService.exportFilename(type);
        byte[] content = ruleService.exportJson(type).getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(filename, StandardCharsets.UTF_8)
                        .build()
                        .toString())
                .body(content);
    }

    @GetMapping("/internal/rules/{type}")
    public ApiResponse<List<Map<String, Object>>> listForWorker(@PathVariable String type,
            @RequestParam(required = false) String siteCode, @RequestParam(required = false) String version) {
        return ApiResponse.success(ruleService.workerRules(type, siteCode, version));
    }
}
