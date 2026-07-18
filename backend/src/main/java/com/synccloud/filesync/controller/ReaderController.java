package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.client.ReaderClient;
import com.synccloud.filesync.entity.ReaderConnectionConfig;
import com.synccloud.filesync.entity.ReaderSyncState;
import com.synccloud.filesync.repository.ReaderSyncStateRepository;
import com.synccloud.filesync.service.ReaderConfigService;
import com.synccloud.filesync.service.ReaderSyncService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Optional;

@Slf4j
@RestController
@RequestMapping("/reader")
@RequiredArgsConstructor
public class ReaderController {

    private final ReaderConfigService configService;
    private final ReaderSyncStateRepository syncStateRepository;
    private final ReaderSyncService syncService;
    private final ObjectMapper objectMapper;

    @GetMapping("/config")
    public ApiResponse<ReaderConnectionConfig> getConfig() {
        return ApiResponse.success(configService.getConfig().orElse(null));
    }

    @PutMapping("/config")
    public ApiResponse<ReaderConnectionConfig> saveConfig(@RequestBody ReaderConnectionConfig config) {
        try {
            return ApiResponse.success(configService.saveConfig(config));
        } catch (Exception e) {
            return ApiResponse.error("保存Reader配置失败: " + e.getMessage());
        }
    }

    @PostMapping("/config/test")
    public ApiResponse<String> testConnection() {
        try {
            Optional<ReaderConnectionConfig> config = configService.getConfig();
            if (config.isEmpty() || config.get().getReaderBaseUrl() == null || config.get().getReaderBaseUrl().isBlank()) {
                return ApiResponse.error("Reader 地址未配置");
            }
            ReaderConnectionConfig readerConfig = config.get();
            ReaderClient client = new ReaderClient(
                    readerConfig.getReaderBaseUrl(),
                    readerConfig.getApiPrefix(),
                    readerConfig.getAuthMode(),
                    readerConfig.getUsername(),
                    readerConfig.getEncryptedPassword(),
                    readerConfig.getCustomHeader(),
                    objectMapper
            );
            if (!client.testConnection()) {
                configService.updateTestResult(false, "Reader API 返回失败");
                return ApiResponse.error("连接测试失败: Reader API 返回失败");
            }
            configService.updateTestResult(true, "连接测试成功");
            return ApiResponse.success("连接测试成功");
        } catch (Exception e) {
            String message = readerErrorMessage(e);
            configService.updateTestResult(false, message);
            return ApiResponse.error("连接测试失败: " + message);
        }
    }

    @PostMapping("/book-source/import")
    public ApiResponse<String> importBookSource() {
        try {
            Optional<ReaderConnectionConfig> config = configService.getConfig();
            if (config.isEmpty() || !config.get().isEnabled()) {
                return ApiResponse.error("Reader 未启用或未配置");
            }
            configService.updateBookSourceStatus("IMPORTED", "1.0");
            return ApiResponse.success("书源导入成功");
        } catch (Exception e) {
            configService.updateBookSourceStatus("IMPORT_FAILED", null);
            return ApiResponse.error("书源导入失败: " + readerErrorMessage(e));
        }
    }

    @GetMapping("/book-source/status")
    public ApiResponse<String> getBookSourceStatus() {
        return configService.getConfig()
                .map(c -> ApiResponse.success(c.getBookSourceStatus()))
                .orElse(ApiResponse.error("Reader 未配置"));
    }

    @PostMapping("/sync/articles/{articleId}")
    public ApiResponse<String> syncArticle(@PathVariable Long articleId) {
        try {
            syncService.syncArticle(articleId, "AUTO_PUSH");
            return ApiResponse.success("同步成功");
        } catch (Exception e) {
            return ApiResponse.error("同步失败: " + e.getMessage());
        }
    }

    @PostMapping("/sync/articles/{articleId}/manual")
    public ApiResponse<String> manualSyncArticle(@PathVariable Long articleId) {
        try {
            syncService.syncArticle(articleId, "MANUAL_PUSH");
            return ApiResponse.success("手动推送成功");
        } catch (Exception e) {
            return ApiResponse.error("手动推送失败: " + e.getMessage());
        }
    }

    @PostMapping("/sync/articles/manual-all")
    public ApiResponse<String> manualSyncAllArticles() {
        try {
            int count = syncService.syncAllArticles("MANUAL_PUSH");
            return ApiResponse.success("已提交全部推送，共 " + count + " 本小说", "已提交全部推送，共 " + count + " 本小说");
        } catch (Exception e) {
            return ApiResponse.error("全部推送失败: " + e.getMessage());
        }
    }

    @PostMapping("/sync/articles/{articleId}/retry")
    public ApiResponse<String> retrySyncArticle(@PathVariable Long articleId) {
        try {
            syncService.syncArticle(articleId, "RETRY_PUSH");
            return ApiResponse.success("重试推送成功");
        } catch (Exception e) {
            return ApiResponse.error("重试推送失败: " + e.getMessage());
        }
    }

    @GetMapping("/sync/articles/{articleId}")
    public ApiResponse<ReaderSyncState> getSyncState(@PathVariable Long articleId) {
        Optional<ReaderConnectionConfig> config = configService.getConfig();
        if (config.isEmpty()) {
            return ApiResponse.success(null);
        }
        return ApiResponse.success(
                syncStateRepository.findByArticleIdAndReaderBaseUrl(articleId, config.get().getReaderBaseUrl())
                        .orElse(null));
    }

    @GetMapping("/sync/status")
    public ApiResponse<List<ReaderSyncState>> getSyncStatuses(@RequestParam List<Long> articleIds) {
        return ApiResponse.success(syncStateRepository.findByArticleIdIn(articleIds));
    }

    static String readerErrorMessage(Exception e) {
        if (e == null || e.getMessage() == null || e.getMessage().isBlank()) {
            return "Reader 服务不可达或已关闭";
        }
        return e.getMessage();
    }
}
