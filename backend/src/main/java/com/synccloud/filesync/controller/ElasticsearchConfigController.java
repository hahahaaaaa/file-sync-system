package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.entity.ElasticsearchConfig;
import com.synccloud.filesync.service.ElasticsearchConfigService;
import com.synccloud.filesync.service.ElasticsearchLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/elasticsearch-config")
@RequiredArgsConstructor
public class ElasticsearchConfigController {

    private final ElasticsearchConfigService service;
    private final ElasticsearchLogService logService;

    @GetMapping
    public ApiResponse<List<ElasticsearchConfig>> findAll() {
        return ApiResponse.success(service.findAll());
    }

    @GetMapping("/{id}")
    public ApiResponse<ElasticsearchConfig> findById(@PathVariable Long id) {
        return service.findById(id)
                .map(ApiResponse::success)
                .orElse(ApiResponse.error("配置不存在"));
    }

    @GetMapping("/active")
    public ApiResponse<ElasticsearchConfig> findActive() {
        return service.findActive()
                .map(ApiResponse::success)
                .orElse(ApiResponse.error("未配置Elasticsearch"));
    }

    @PostMapping
    public ApiResponse<ElasticsearchConfig> save(@RequestBody ElasticsearchConfig config) {
        return ApiResponse.success(service.save(config));
    }

    @PutMapping("/{id}")
    public ApiResponse<ElasticsearchConfig> update(@PathVariable Long id, @RequestBody ElasticsearchConfig config) {
        config.setId(id);
        return ApiResponse.success(service.save(config));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        service.deleteById(id);
        return ApiResponse.success(null);
    }

    @PostMapping("/{id}/activate")
    public ApiResponse<Void> activate(@PathVariable Long id) {
        service.setActive(id);
        return ApiResponse.success(null);
    }

    @GetMapping("/status")
    public ApiResponse<Map<String, Object>> getStatus() {
        return ApiResponse.success(Map.of(
                "enabled", logService.isEnabled(),
                "bufferSize", logService.getBufferSize()
        ));
    }

    @PostMapping("/test")
    public ApiResponse<Boolean> testConnection(@RequestBody ElasticsearchConfig config) {
        boolean success = service.testConnection(config);
        return ApiResponse.success(success);
    }

    @PostMapping("/reload")
    public ApiResponse<Void> reload() {
        logService.loadConfig();
        return ApiResponse.success(null);
    }
}
