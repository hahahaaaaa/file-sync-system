package com.synccloud.filesync.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.synccloud.filesync.client.Cloud115ApiClient;
import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.dto.OfflineDownloadCacheRetryResponse;
import com.synccloud.filesync.dto.OfflineUrlSubmitResponse;
import com.synccloud.filesync.entity.OfflineDownloadCache;
import com.synccloud.filesync.entity.SyncHistory;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.service.Cloud115AccountIssueService;
import com.synccloud.filesync.service.DirectoryCacheService;
import com.synccloud.filesync.service.OAuthService;
import com.synccloud.filesync.service.OfflineDownloadCacheService;
import com.synccloud.filesync.repository.SyncHistoryRepository;
import com.synccloud.filesync.storage.StorageProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * 云下载控制器
 */
@Slf4j
@RestController
@RequestMapping("/offline")
@RequiredArgsConstructor
public class OfflineDownloadController {

    private final Cloud115ApiClient client;
    private final SyncHistoryRepository historyRepository;
    private final DirectoryCacheService directoryCacheService;
    private final Cloud115AccountIssueService cloud115AccountIssueService;
    private final OAuthService oAuthService;
    private final OfflineDownloadCacheService offlineDownloadCacheService;

    /**
     * 获取配额信息
     */
    @GetMapping("/quota")
    public ApiResponse<JsonNode> getQuota() {
        try {
            return ApiResponse.success(client.getOfflineQuotaInfo());
        } catch (Exception e) {
            log.error("获取配额信息失败", e);
            throw new BusinessException("获取配额信息失败: " + e.getMessage(), e);
        }
    }

    /**
     * 添加链接任务
     */
    @PostMapping("/tasks/urls")
    public ApiResponse<OfflineUrlSubmitResponse> addTaskUrls(@RequestBody Map<String, String> payload) {
        try {
            String urls = payload.get("urls");
            String wpPathId = payload.get("wp_path_id");
            OfflineUrlSubmitResponse result = offlineDownloadCacheService.submitUrls(urls, wpPathId, true);
            return ApiResponse.success(result.getMessage(), result);
        } catch (Exception e) {
            log.error("添加链接任务失败", e);
            throw new BusinessException("添加链接任务失败: " + e.getMessage(), e);
        }
    }

    /**
     * 获取待重提的云下载链接缓存。
     */
    @GetMapping("/cache")
    public ApiResponse<Page<OfflineDownloadCache>> getCachedUrls(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(offlineDownloadCacheService.listActive(page, size));
    }

    /**
     * 获取待重提缓存数量。
     */
    @GetMapping("/cache/count")
    public ApiResponse<Long> countCachedUrls() {
        return ApiResponse.success(offlineDownloadCacheService.countActive());
    }

    /**
     * 手动重提单条缓存链接。
     */
    @PostMapping("/cache/{id}/retry")
    public ApiResponse<OfflineDownloadCacheRetryResponse> retryCachedUrl(@PathVariable Long id) {
        OfflineDownloadCacheRetryResponse result = offlineDownloadCacheService.retry(id);
        return ApiResponse.success("重提完成", result);
    }

    /**
     * 批量重提当前待处理缓存。
     */
    @PostMapping("/cache/retry-all")
    public ApiResponse<OfflineDownloadCacheRetryResponse> retryAllCachedUrls() {
        OfflineDownloadCacheRetryResponse result = offlineDownloadCacheService.retryAll();
        return ApiResponse.success("批量重提完成", result);
    }

    /**
     * 取消单条缓存链接。
     */
    @PostMapping("/cache/{id}/cancel")
    public ApiResponse<Void> cancelCachedUrl(@PathVariable Long id) {
        offlineDownloadCacheService.cancel(id);
        return ApiResponse.success("已取消缓存链接", null);
    }

    /**
     * 添加BT任务
     */
    @PostMapping("/tasks/bt")
    public ApiResponse<JsonNode> addTaskBt(@RequestBody Map<String, String> payload) {
        try {
            String infoHash = payload.get("info_hash");
            String wanted = payload.get("wanted");
            String savePath = payload.get("save_path");
            String torrentSha1 = payload.get("torrent_sha1");
            String pickCode = payload.get("pick_code");
            String wpPathId = payload.get("wp_path_id");
            
            if (infoHash == null || torrentSha1 == null || pickCode == null) {
                throw new BusinessException("BT任务参数不完整");
            }
            if (cloud115AccountIssueService != null && cloud115AccountIssueService.isBlocked()) {
                try {
                    SyncHistory history = SyncHistory.builder()
                            .operationType(SyncHistory.OperationType.ACCOUNT_ISSUE_PAUSE)
                            .fileName(("BT任务: " + infoHash))
                            .cloudPath(resolveCloudPath(wpPathId, savePath != null ? savePath : "/云下载"))
                            .status(SyncHistory.OperationStatus.SKIPPED)
                            .errorMessage("115账号异常：请在手机App完成验证/激活后继续")
                            .syncTaskId(0L)
                            .provider(StorageProvider.CLOUD115)
                            .cloudAccountId(getActiveCloudAccountId())
                            .fileSize(0L)
                            .build();
                    historyRepository.save(history);
                } catch (Exception ignored) {
                }
                throw new BusinessException("115账号异常：请在手机App完成验证/激活后，在系统设置页点击“已完成验证，继续运行”");
            }
            JsonNode result = client.addOfflineTaskBt(infoHash, wanted, savePath, torrentSha1, pickCode, wpPathId);
            boolean success = result.path("state").asBoolean(false)
                    || "success".equalsIgnoreCase(result.path("status").asText(""));
            String errMsg = result.path("error").asText(null);
            if (errMsg == null || errMsg.isEmpty()) {
                errMsg = result.path("message").asText(null);
            }
            try {
                SyncHistory history = SyncHistory.builder()
                    .operationType(SyncHistory.OperationType.DOWNLOAD)
                    .fileName(("BT任务: " + infoHash))
                    .cloudPath(resolveCloudPath(wpPathId, savePath != null ? savePath : "/云下载"))
                    .status(success ? SyncHistory.OperationStatus.SUCCESS : SyncHistory.OperationStatus.FAILED)
                    .errorMessage(success ? null : (errMsg != null ? errMsg : "添加BT云下载任务失败"))
                    .syncTaskId(0L) // 0表示非同步任务
                    .provider(StorageProvider.CLOUD115)
                    .cloudAccountId(getActiveCloudAccountId())
                    .fileSize(0L)
                    .build();
                historyRepository.save(history);
            } catch (Exception e) {
                log.error("记录BT下载历史失败", e);
            }
            return ApiResponse.success(result);
        } catch (Exception e) {
            log.error("添加BT任务失败", e);
            throw new BusinessException("添加BT任务失败: " + e.getMessage(), e);
        }
    }

    /**
     * 获取云下载任务列表
     */
    @GetMapping("/tasks")
    public ApiResponse<JsonNode> getTaskList(@RequestParam(defaultValue = "1") int page) {
        try {
            return ApiResponse.success(client.getOfflineTaskList(page));
        } catch (Exception e) {
            log.error("获取云下载任务列表失败", e);
            throw new BusinessException("获取云下载任务列表失败: " + e.getMessage(), e);
        }
    }

    /**
     * 删除云下载任务
     */
    @PostMapping("/tasks/delete")
    public ApiResponse<JsonNode> deleteTask(@RequestBody Map<String, Object> payload) {
        try {
            String infoHash = (String) payload.get("info_hash");
            Integer delSourceFile = payload.get("del_source_file") != null ? Integer.valueOf(payload.get("del_source_file").toString()) : 0;
            if (infoHash == null || infoHash.isEmpty()) {
                throw new BusinessException("任务hash不能为空");
            }
            JsonNode result = client.deleteOfflineTask(infoHash, delSourceFile);
            return ApiResponse.success(result);
        } catch (Exception e) {
            log.error("删除云下载任务失败", e);
            throw new BusinessException("删除云下载任务失败: " + e.getMessage(), e);
        }
    }

    /**
     * 清空云下载任务
     */
    @PostMapping("/tasks/clear")
    public ApiResponse<JsonNode> clearTasks(@RequestBody Map<String, Object> payload) {
        try {
            Integer flag = payload.get("flag") != null ? Integer.valueOf(payload.get("flag").toString()) : 1;
            JsonNode result = client.clearOfflineTasks(flag);
            return ApiResponse.success(result);
        } catch (Exception e) {
            log.error("清空云下载任务失败", e);
            throw new BusinessException("清空云下载任务失败: " + e.getMessage(), e);
        }
    }

    /**
     * 上传并解析BT种子
     */
    @PostMapping(value = "/torrent/upload-and-parse", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<Map<String, Object>> uploadAndParseTorrent(
            @RequestPart("file") org.springframework.web.multipart.MultipartFile file) {
        if (file == null || file.isEmpty()) {
            return ApiResponse.error("文件为空");
        }
        String originalName = file.getOriginalFilename() != null ? file.getOriginalFilename() : "torrent.torrent";
        if (!originalName.toLowerCase().endsWith(".torrent")) {
            return ApiResponse.error("请上传 .torrent 文件");
        }

        java.nio.file.Path tempFile = null;
        try {
            tempFile = java.nio.file.Files.createTempFile("torrent-upload-", ".torrent");
            file.transferTo(tempFile.toFile());

            com.synccloud.filesync.dto.UploadResultDTO uploadResult = client.uploadFileWithDetails(
                    tempFile, "0", null, null, null);

            if (uploadResult == null) {
                return ApiResponse.error("上传种子文件到115失败");
            }

            String torrentSha1 = uploadResult.getSha1();
            String pickCode = uploadResult.getPickCode();

            if (torrentSha1 == null || pickCode == null) {
                return ApiResponse.error("上传种子文件后未获取到必要信息");
            }

            JsonNode parseResult = client.parseTorrent(torrentSha1, pickCode);

            Map<String, Object> result = new java.util.HashMap<>();
            result.put("torrent_sha1", torrentSha1);
            result.put("pick_code", pickCode);
            result.put("file_id", uploadResult.getFileId());
            result.put("parse_result", parseResult);

            return ApiResponse.success(result);
        } catch (Exception e) {
            log.error("上传并解析BT种子失败", e);
            return ApiResponse.error("上传并解析BT种子失败: " + e.getMessage());
        } finally {
            if (tempFile != null) {
                try {
                    java.nio.file.Files.deleteIfExists(tempFile);
                } catch (Exception ignored) {
                }
            }
        }
    }

    private String resolveCloudPath(String wpPathId, String fallbackPath) {
        try {
            if (wpPathId != null && !wpPathId.isEmpty()) {
                Map<String, Object> info = directoryCacheService.getDirectoryInfo(wpPathId);
                if (info != null) {
                    Object p = info.get("path");
                    if (p != null) return String.valueOf(p);
                }
            }
        } catch (Exception ignored) {}
        return fallbackPath;
    }

    private Long getActiveCloudAccountId() {
        try {
            return oAuthService.getActiveToken(StorageProvider.CLOUD115)
                    .map(t -> t.getId())
                    .orElse(null);
        } catch (Exception e) {
            return null;
        }
    }
}
