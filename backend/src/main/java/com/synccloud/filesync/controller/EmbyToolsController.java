package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.dto.EmbyBatchScrapeRequestDTO;
import com.synccloud.filesync.dto.EmbyBatchScrapeResponseDTO;
import com.synccloud.filesync.dto.EmbyDeleteRequestDTO;
import com.synccloud.filesync.dto.EmbyDuplicateGroupDTO;
import com.synccloud.filesync.dto.EmbyLibraryDTO;
import com.synccloud.filesync.dto.EmbyNamePathCheckDTO;
import com.synccloud.filesync.dto.EmbyRefreshRequestDTO;
import com.synccloud.filesync.dto.EmbyScrapeRequestDTO;
import com.synccloud.filesync.dto.EmbyUnscrapedItemVO;
import com.synccloud.filesync.dto.EmbyUserDTO;
import com.synccloud.filesync.entity.EmbyAccount;
import com.synccloud.filesync.entity.EmbyHistory;
import com.synccloud.filesync.service.EmbyAccountService;
import com.synccloud.filesync.service.EmbyHistoryService;
import com.synccloud.filesync.service.EmbyScrapeQueueService;
import com.synccloud.filesync.service.EmbyToolsService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@Slf4j
@RestController
@RequestMapping({"/emby", "/api/emby"})
@RequiredArgsConstructor
public class EmbyToolsController {
    private final EmbyToolsService embyToolsService;
    private final EmbyAccountService embyAccountService;
    private final EmbyHistoryService embyHistoryService;
    private final EmbyScrapeQueueService embyScrapeQueueService;

    @PostMapping("/test")
    public ApiResponse<Boolean> testConnection(@RequestBody Map<String, String> req) {
        String serverUrl = req.get("serverUrl");
        String apiKey = req.get("apiKey");
        Long accountId = parseLong(req.get("embyAccountId"));
        try {
            ResolvedAccount resolved = resolve(serverUrl, apiKey, accountId, false);
            List<EmbyUserDTO> users = embyToolsService.listUsers(resolved.serverUrl, resolved.apiKey);
            if (accountId != null) {
                embyAccountService.updateStatus(accountId, "ONLINE", null);
            }
            return ApiResponse.success(users != null);
        } catch (Exception e) {
            if (accountId != null) {
                embyAccountService.updateStatus(accountId, "OFFLINE", e.getMessage());
            }
            return ApiResponse.error("测试连接失败: " + e.getMessage());
        }
    }

    @GetMapping("/users")
    public ApiResponse<List<EmbyUserDTO>> listUsers(@RequestParam(required = false) Long embyAccountId,
                                                    @RequestParam(required = false) String serverUrl,
                                                    @RequestParam(required = false) String apiKey) {
        try {
            ResolvedAccount resolved = resolve(serverUrl, apiKey, embyAccountId);
            return ApiResponse.success(embyToolsService.listUsers(resolved.serverUrl, resolved.apiKey));
        } catch (Exception e) {
            log.error("获取Emby用户失败", e);
            return ApiResponse.error("获取用户失败: " + e.getMessage());
        }
    }

    @GetMapping("/libraries")
    public ApiResponse<List<EmbyLibraryDTO>> listLibraries(@RequestParam(required = false) Long embyAccountId,
                                                           @RequestParam(required = false) String serverUrl,
                                                           @RequestParam(required = false) String apiKey,
                                                           @RequestParam String userId) {
        try {
            ResolvedAccount resolved = resolve(serverUrl, apiKey, embyAccountId);
            return ApiResponse.success(embyToolsService.listLibraries(resolved.serverUrl, resolved.apiKey, userId));
        } catch (Exception e) {
            log.error("获取Emby媒体库失败", e);
            return ApiResponse.error("获取媒体库失败: " + e.getMessage());
        }
    }

    @PostMapping("/refresh")
    public ApiResponse<Void> refresh(@RequestBody EmbyRefreshRequestDTO req) {
        long startMs = System.currentTimeMillis();
        String operator = req.getOperator() == null || req.getOperator().isBlank() ? "manual" : req.getOperator();
        try {
            ResolvedAccount resolved = resolve(req.getServerUrl(), req.getApiKey(), req.getEmbyAccountId());
            embyToolsService.refresh(resolved.serverUrl, resolved.apiKey, req.getMode(), req.getLibraryIds());
            String mode = req.getMode() == null ? "" : req.getMode().trim().toUpperCase();
            if ("LIBRARIES".equals(mode)) {
                for (String id : req.getLibraryIds() == null ? java.util.List.<String>of() : req.getLibraryIds()) {
                    embyHistoryService.success(req.getEmbyAccountId(), EmbyHistory.OperationType.EMBY_REFRESH_ITEM, id, null, System.currentTimeMillis() - startMs, operator, null);
                }
            } else {
                embyHistoryService.success(req.getEmbyAccountId(), EmbyHistory.OperationType.EMBY_REFRESH_LIBRARY, "EMBY_REFRESH", null, System.currentTimeMillis() - startMs, operator, null);
            }
            return ApiResponse.success("已触发刷新", null);
        } catch (Exception e) {
            embyHistoryService.failed(req.getEmbyAccountId(), EmbyHistory.OperationType.EMBY_REFRESH_LIBRARY, "EMBY_REFRESH", null, System.currentTimeMillis() - startMs, operator, e.getMessage());
            log.error("触发Emby刷新失败", e);
            return ApiResponse.error("触发刷新失败: " + e.getMessage());
        }
    }

    @GetMapping("/duplicates")
    public ApiResponse<Page<EmbyDuplicateGroupDTO>> duplicates(@RequestParam(required = false) Long embyAccountId,
                                                               @RequestParam(required = false) String serverUrl,
                                                               @RequestParam(required = false) String apiKey,
                                                               @RequestParam String userId,
                                                               @RequestParam(required = false) String libraryId,
                                                               @RequestParam(required = false) String includeItemTypes,
                                                               @RequestParam(required = false) String excludePathContains,
                                                               @RequestParam(defaultValue = "0") int page,
                                                               @RequestParam(defaultValue = "20") int size) {
        try {
            log.info("[Emby重复检测] 开始 - accountId={}, userId={}, libraryId={}, types={}, excludePath={}, page={}, size={}",
                    embyAccountId, userId, libraryId, includeItemTypes, excludePathContains, page, size);
            ResolvedAccount resolved = resolve(serverUrl, apiKey, embyAccountId);
            Page<EmbyDuplicateGroupDTO> result = embyToolsService.findDuplicates(resolved.serverUrl, resolved.apiKey, userId, libraryId, includeItemTypes, excludePathContains, page, size);
            log.info("[Emby重复检测] 完成 - 共发现 {} 组重复，当前页 {} 组", result.getTotalElements(), result.getNumberOfElements());
            return ApiResponse.success(result);
        } catch (Exception e) {
            log.error("[Emby重复检测] 失败 - accountId={}, userId={}: {}", embyAccountId, userId, e.getMessage(), e);
            return ApiResponse.error("获取重复项失败: " + e.getMessage());
        }
    }

    @PostMapping("/duplicates/delete")
    public ApiResponse<Integer> deleteDuplicates(@RequestBody EmbyDeleteRequestDTO req) {
        long startMs = System.currentTimeMillis();
        String operator = req.getOperator() == null || req.getOperator().isBlank() ? "manual" : req.getOperator();
        try {
            ResolvedAccount resolved = resolve(req.getServerUrl(), req.getApiKey(), req.getEmbyAccountId());
            int deleted = embyToolsService.deleteItems(resolved.serverUrl, resolved.apiKey, req.getDeleteIds());
            embyHistoryService.success(req.getEmbyAccountId(), EmbyHistory.OperationType.EMBY_DELETE_ITEM,
                    "DELETE_DUPLICATES", "deleted=" + deleted, System.currentTimeMillis() - startMs, operator, null);
            return ApiResponse.success("已删除 " + deleted + " 个项目", deleted);
        } catch (Exception e) {
            embyHistoryService.failed(req.getEmbyAccountId(), EmbyHistory.OperationType.EMBY_DELETE_ITEM,
                    "DELETE_DUPLICATES", null, System.currentTimeMillis() - startMs, operator, e.getMessage());
            log.error("删除Emby项目失败", e);
            return ApiResponse.error("删除失败: " + e.getMessage());
        }
    }

    @PostMapping("/scrape")
    public ApiResponse<Map<String, Object>> scrape(@RequestBody EmbyScrapeRequestDTO req) {
        String operator = req.getOperator() == null || req.getOperator().isBlank() ? "manual" : req.getOperator();
        try {
            ResolvedAccount resolved = resolve(null, null, req.getEmbyAccountId());
            EmbyHistory h = embyScrapeQueueService.enqueue(req.getEmbyAccountId(), resolved.serverUrl, resolved.apiKey, req.getUserId(), req.getItemId(), req.getSearchTerm(), req.getResultIndex(), operator);
            log.info("[Emby刮削] 用户:{}, 账户:{}, 项目:{}, 搜索词:{}", operator, req.getEmbyAccountId(), req.getItemId(), req.getSearchTerm());
            return ApiResponse.success("已加入队列", Map.of("historyId", h.getId()));
        } catch (Exception e) {
            log.error("指定名称刮削失败", e);
            return ApiResponse.error("刮削失败: " + e.getMessage());
        }
    }

    @GetMapping("/scrape/tasks")
    public ApiResponse<Page<EmbyHistory>> listScrapeTasks(@RequestParam Long embyAccountId,
                                                          @RequestParam(required = false) Integer page,
                                                          @RequestParam(required = false) Integer size,
                                                          @RequestParam(required = false) Integer limit) {
        try {
            int p = page == null ? 0 : page;
            int s = size == null ? (limit == null ? 20 : limit) : size;
            return ApiResponse.success(embyScrapeQueueService.listRecentPage(embyAccountId, p, s));
        } catch (Exception e) {
            return ApiResponse.error("获取刮削任务失败: " + e.getMessage());
        }
    }

    @GetMapping("/unscraped")
    public ApiResponse<Page<EmbyUnscrapedItemVO>> getUnscrapedItems(
            @RequestParam(required = false) Long embyAccountId,
            @RequestParam(required = false) String serverUrl,
            @RequestParam(required = false) String apiKey,
            @RequestParam String userId,
            @RequestParam(required = false) String libraryId,
            @RequestParam(required = false) String conditions,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        try {
            ResolvedAccount resolved = resolve(serverUrl, apiKey, embyAccountId);
            List<String> conditionList = conditions != null && !conditions.isBlank()
                    ? java.util.Arrays.asList(conditions.split(","))
                    : java.util.List.of();
            return ApiResponse.success(embyToolsService.getUnscrapedItems(
                    resolved.serverUrl, resolved.apiKey, userId, libraryId, conditionList, page, size));
        } catch (Exception e) {
            log.error("获取未刮削媒体失败", e);
            return ApiResponse.error("获取未刮削媒体失败: " + e.getMessage());
        }
    }

    @PostMapping("/unscraped/start")
    public ApiResponse<Map<String, Object>> startUnscrapedScan(
            @RequestParam Long embyAccountId,
            @RequestParam String userId,
            @RequestParam(required = false) String libraryId,
            @RequestParam(required = false, defaultValue = "overview") List<String> conditions) {
        try {
            ResolvedAccount resolved = resolve(null, null, embyAccountId);
            String taskId = embyToolsService.startUnscrapedScan(
                    resolved.serverUrl,
                    resolved.apiKey,
                    userId,
                    libraryId,
                    conditions
            );
            log.info("[Emby未刮削扫描] 账户:{}, 媒体库:{}, 条件:{}", embyAccountId, libraryId, conditions);
            return ApiResponse.success(Map.of("taskId", taskId));
        } catch (Exception e) {
            log.error("启动异步扫描失败", e);
            return ApiResponse.error("启动扫描失败: " + e.getMessage());
        }
    }

    @PostMapping("/scrape/batch")
    public ApiResponse<EmbyBatchScrapeResponseDTO> batchScrape(
            @RequestParam Long embyAccountId,
            @RequestParam String userId,
            @RequestBody EmbyBatchScrapeRequestDTO req) {
        String operator = "manual";
        try {
            if (req.getItems() == null || req.getItems().isEmpty()) {
                return ApiResponse.error("未选择要刮削的媒体");
            }
            ResolvedAccount resolved = resolve(null, null, embyAccountId);
            int skippedCount = embyToolsService.getBatchScrapeSkippedCount(req.getItems());
            List<Long> ids = embyToolsService.batchScrape(
                    embyAccountId, resolved.serverUrl, resolved.apiKey,
                    userId, req.getItems(), operator);
            String msg = "已提交 " + ids.size() + " 个刮削任务";
            if (skippedCount > 0) {
                msg += "（" + skippedCount + " 个因搜索词为空已跳过）";
            }
            log.info("[Emby批量刮削] 用户:{}, 账户:{}, 数量:{}, 跳过:{}", operator, embyAccountId, ids.size(), skippedCount);
            return ApiResponse.success(EmbyBatchScrapeResponseDTO.builder()
                    .taskIds(ids)
                    .message(msg)
                    .skippedCount(skippedCount)
                    .build());
        } catch (Exception e) {
            log.error("批量刮削失败", e);
            return ApiResponse.error("批量刮削失败: " + e.getMessage());
        }
    }

    @GetMapping("/name-path-check")
    public ApiResponse<Page<EmbyNamePathCheckDTO>> namePathCheck(@RequestParam(required = false) Long embyAccountId,
                                                                 @RequestParam(required = false) String serverUrl,
                                                                 @RequestParam(required = false) String apiKey,
                                                                 @RequestParam String userId,
                                                                 @RequestParam(required = false) String libraryId,
                                                                 @RequestParam(required = false) String includeItemTypes,
                                                                 @RequestParam(required = false) String excludePathContains,
                                                                 @RequestParam(required = false) Boolean onlyMismatch,
                                                                 @RequestParam(defaultValue = "0") int page,
                                                                 @RequestParam(defaultValue = "20") int size) {
        try {
            log.info("[Emby名称路径校验] 开始 - accountId={}, userId={}, libraryId={}, types={}, excludePath={}, onlyMismatch={}, page={}, size={}",
                    embyAccountId, userId, libraryId, includeItemTypes, excludePathContains, onlyMismatch, page, size);
            ResolvedAccount resolved = resolve(serverUrl, apiKey, embyAccountId);
            Page<EmbyNamePathCheckDTO> result = embyToolsService.checkNameInPath(resolved.serverUrl, resolved.apiKey, userId, libraryId, includeItemTypes, excludePathContains, onlyMismatch, page, size);
            log.info("[Emby名称路径校验] 完成 - 共 {} 条记录，当前页 {} 条", result.getTotalElements(), result.getNumberOfElements());
            return ApiResponse.success(result);
        } catch (Exception e) {
            log.error("[Emby名称路径校验] 失败 - accountId={}, userId={}: {}", embyAccountId, userId, e.getMessage(), e);
            return ApiResponse.error("校验失败: " + e.getMessage());
        }
    }

    @GetMapping("/name-path-check/export")
    public ResponseEntity<byte[]> exportNamePathCheck(@RequestParam(required = false) Long embyAccountId,
                                                      @RequestParam(required = false) String serverUrl,
                                                      @RequestParam(required = false) String apiKey,
                                                      @RequestParam String userId,
                                                      @RequestParam(required = false) String libraryId,
                                                      @RequestParam(required = false) String includeItemTypes,
                                                      @RequestParam(required = false) String excludePathContains,
                                                      @RequestParam(required = false) Boolean onlyMismatch) {
        try {
            ResolvedAccount resolved = resolve(serverUrl, apiKey, embyAccountId);
            byte[] csv = embyToolsService.exportNamePathCheckCsv(resolved.serverUrl, resolved.apiKey, userId, libraryId, includeItemTypes, excludePathContains, onlyMismatch);
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=emby_name_path_check.csv")
                    .contentType(MediaType.parseMediaType("text/csv; charset=UTF-8"))
                    .body(csv);
        } catch (Exception e) {
            byte[] msg = ("导出失败: " + e.getMessage()).getBytes();
            return ResponseEntity.internalServerError()
                    .contentType(MediaType.TEXT_PLAIN)
                    .body(msg);
        }
    }

    private ResolvedAccount resolve(String serverUrl, String apiKey, Long accountId) {
        return resolve(serverUrl, apiKey, accountId, true);
    }

    private ResolvedAccount resolve(String serverUrl, String apiKey, Long accountId, boolean checkStatus) {
        if (accountId != null) {
            EmbyAccount a = embyAccountService.getById(accountId);
            if (a == null) throw new IllegalArgumentException("Emby账号不存在");

            if (checkStatus && "OFFLINE".equals(a.getStatus())) {
                String msg = a.getErrorMessage();
                throw new RuntimeException("Emby账号离线/不可用" + (msg != null ? ": " + msg : ""));
            }

            String key = embyAccountService.resolveApiKey(a);
            if (key == null || key.isBlank()) {
                throw new IllegalArgumentException("Emby账号未配置ApiKey");
            }
            return new ResolvedAccount(a.getServerUrl(), key);
        }
        if (serverUrl == null || serverUrl.isBlank()) {
            throw new IllegalArgumentException("serverUrl不能为空");
        }
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalArgumentException("apiKey不能为空");
        }
        return new ResolvedAccount(serverUrl, apiKey);
    }

    private Long parseLong(String v) {
        try {
            if (v == null || v.isBlank()) return null;
            return Long.parseLong(v.trim());
        } catch (Exception ignored) {
            return null;
        }
    }

    private record ResolvedAccount(String serverUrl, String apiKey) {}
}
