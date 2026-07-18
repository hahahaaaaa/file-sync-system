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
        return ApiResponse.success(ruleService.listRules(type));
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

    @DeleteMapping("/rules/{type}/{id}")
    public ApiResponse<Void> delete(@PathVariable String type, @PathVariable String id) {
        ruleService.deleteRule(type, id);
        return ApiResponse.success(null);
    }

    @PostMapping("/rules/{type}/import")
    public ApiResponse<List<Map<String, Object>>> importRules(@PathVariable String type,
                                                              @RequestBody List<Map<String, Object>> rules) {
        return ApiResponse.success(ruleService.importRules(type, rules));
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
    public ApiResponse<List<Map<String, Object>>> listForWorker(@PathVariable String type) {
        return ApiResponse.success(ruleService.listRules(type));
    }
}
