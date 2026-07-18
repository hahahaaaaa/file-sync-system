package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.client.Cloud115ApiClient;
import com.synccloud.filesync.dto.OfflineDownloadCacheRetryResponse;
import com.synccloud.filesync.dto.OfflineUrlSubmitResponse;
import com.synccloud.filesync.entity.OfflineDownloadCache;
import com.synccloud.filesync.entity.SyncHistory;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.OfflineDownloadCacheRepository;
import com.synccloud.filesync.repository.SyncHistoryRepository;
import com.synccloud.filesync.storage.StorageProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class OfflineDownloadCacheService {

    private static final int MAX_RESPONSE_LENGTH = 4000;
    private static final List<OfflineDownloadCache.CacheStatus> ACTIVE_STATUSES = List.of(
            OfflineDownloadCache.CacheStatus.PENDING,
            OfflineDownloadCache.CacheStatus.FAILED
    );

    private final OfflineDownloadCacheRepository cacheRepository;
    private final SyncHistoryRepository historyRepository;
    private final Cloud115ApiClient client;
    private final DirectoryCacheService directoryCacheService;
    private final OAuthService oAuthService;
    private final ObjectMapper objectMapper;

    @Transactional
    public OfflineUrlSubmitResponse submitUrls(String urls, String wpPathId, boolean cacheOnFailure) {
        List<String> urlList = splitUrls(urls);
        if (urlList.isEmpty()) {
            throw new BusinessException("链接不能为空");
        }

        String normalizedUrls = String.join("\n", urlList);
        String cloudPath = resolveCloudPath(wpPathId, "/云下载");
        Long cloudAccountId = getActiveCloudAccountId();
        JsonNode result;
        try {
            result = client.addOfflineTaskUrls(normalizedUrls, wpPathId);
        } catch (Exception e) {
            String error = "添加链接任务失败: " + e.getMessage();
            recordHistories(urlList, cloudPath, false, error, cloudAccountId);
            List<Long> cachedIds = cacheOnFailure
                    ? cacheUrls(urlList, wpPathId, cloudPath, error, null, cloudAccountId)
                    : List.of();
            if (cacheOnFailure) {
                return OfflineUrlSubmitResponse.builder()
                        .state(false)
                        .message(error + "，已缓存 " + cachedIds.size() + " 条链接")
                        .submittedCount(0)
                        .cachedCount(cachedIds.size())
                        .cachedIds(cachedIds)
                        .build();
            }
            throw new BusinessException(error, e);
        }

        SubmitAnalysis analysis = analyzeResult(result, urlList);
        recordHistories(analysis.successUrls, cloudPath, true, null, cloudAccountId);
        recordHistories(analysis.failedUrls, cloudPath, false, analysis.message, cloudAccountId);

        List<Long> cachedIds = cacheOnFailure && !analysis.failedUrls.isEmpty()
                ? cacheUrls(analysis.failedUrls, wpPathId, cloudPath, analysis.message, result, cloudAccountId)
                : List.of();

        return OfflineUrlSubmitResponse.builder()
                .state(analysis.failedUrls.isEmpty())
                .message(buildSubmitMessage(analysis, cachedIds.size()))
                .rawResponse(result)
                .submittedCount(analysis.successUrls.size())
                .cachedCount(cachedIds.size())
                .cachedIds(cachedIds)
                .build();
    }

    @Transactional(readOnly = true)
    public Page<OfflineDownloadCache> listActive(int page, int size) {
        int p = Math.max(0, page);
        int s = Math.max(1, Math.min(size, 100));
        return cacheRepository.findByStatusIn(
                ACTIVE_STATUSES,
                PageRequest.of(p, s, Sort.by(Sort.Direction.DESC, "updatedTime"))
        );
    }

    @Transactional(readOnly = true)
    public long countActive() {
        return cacheRepository.countByStatusIn(ACTIVE_STATUSES);
    }

    @Transactional
    public OfflineDownloadCacheRetryResponse retry(Long id) {
        OfflineDownloadCache item = cacheRepository.findById(id)
                .orElseThrow(() -> new BusinessException("缓存记录不存在"));
        return retryItems(List.of(item));
    }

    @Transactional
    public OfflineDownloadCacheRetryResponse retryAll() {
        List<OfflineDownloadCache> items = cacheRepository.findByStatusInOrderByCreatedTimeAsc(ACTIVE_STATUSES);
        return retryItems(items);
    }

    @Transactional
    public void cancel(Long id) {
        OfflineDownloadCache item = cacheRepository.findById(id)
                .orElseThrow(() -> new BusinessException("缓存记录不存在"));
        item.setStatus(OfflineDownloadCache.CacheStatus.CANCELLED);
        cacheRepository.save(item);
    }

    private OfflineDownloadCacheRetryResponse retryItems(List<OfflineDownloadCache> items) {
        if (items.isEmpty()) {
            return OfflineDownloadCacheRetryResponse.builder()
                    .submittedCount(0)
                    .failedCount(0)
                    .submittedIds(List.of())
                    .failedIds(List.of())
                    .build();
        }

        List<Long> submittedIds = new ArrayList<>();
        List<Long> failedIds = new ArrayList<>();
        JsonNode lastResponse = null;
        for (OfflineDownloadCache item : items) {
            try {
                OfflineUrlSubmitResponse response = submitUrls(item.getUrl(), item.getWpPathId(), false);
                lastResponse = response.getRawResponse();
                if (response.isState()) {
                    item.setStatus(OfflineDownloadCache.CacheStatus.SUBMITTED);
                    item.setSubmittedTime(LocalDateTime.now());
                    item.setLastError(null);
                    item.setLastResponse(toJson(lastResponse));
                    submittedIds.add(item.getId());
                } else {
                    markRetryFailed(item, response.getMessage(), lastResponse);
                    failedIds.add(item.getId());
                }
            } catch (Exception e) {
                markRetryFailed(item, e.getMessage(), null);
                failedIds.add(item.getId());
            }
            item.setLastAttemptTime(LocalDateTime.now());
            cacheRepository.save(item);
        }

        return OfflineDownloadCacheRetryResponse.builder()
                .submittedCount(submittedIds.size())
                .failedCount(failedIds.size())
                .submittedIds(submittedIds)
                .failedIds(failedIds)
                .lastResponse(lastResponse)
                .build();
    }

    private void markRetryFailed(OfflineDownloadCache item, String message, JsonNode response) {
        item.setStatus(OfflineDownloadCache.CacheStatus.FAILED);
        item.setRetryCount((item.getRetryCount() == null ? 0 : item.getRetryCount()) + 1);
        item.setLastError(trim(message, 2048));
        item.setLastResponse(toJson(response));
    }

    private SubmitAnalysis analyzeResult(JsonNode result, List<String> urlList) {
        String message = extractMessage(result);
        List<String> successUrls = new ArrayList<>();
        List<String> failedUrls = new ArrayList<>();

        JsonNode data = result == null ? null : result.path("data");
        if (data != null && data.isArray() && data.size() > 0) {
            for (int i = 0; i < data.size(); i++) {
                JsonNode item = data.get(i);
                String url = item.path("url").asText(null);
                if (url == null || url.isBlank()) {
                    url = i < urlList.size() ? urlList.get(i) : null;
                }
                if (url == null || url.isBlank()) {
                    continue;
                }
                if (isSuccess(item)) {
                    successUrls.add(url);
                } else {
                    failedUrls.add(url);
                }
            }
        } else if (isSuccess(result)) {
            successUrls.addAll(urlList);
        } else {
            failedUrls.addAll(urlList);
        }

        for (String url : urlList) {
            if (!successUrls.contains(url) && !failedUrls.contains(url)) {
                failedUrls.add(url);
            }
        }

        return new SubmitAnalysis(successUrls, failedUrls, message != null ? message : "添加云下载任务失败");
    }

    private boolean isSuccess(JsonNode node) {
        if (node == null) {
            return false;
        }
        if (node.has("state")) {
            return node.path("state").asBoolean(false);
        }
        return "success".equalsIgnoreCase(node.path("status").asText(""))
                || node.path("code").asInt(-1) == 0;
    }

    private String extractMessage(JsonNode result) {
        if (result == null) {
            return "115 API未返回结果";
        }
        String msg = result.path("error").asText(null);
        if (msg == null || msg.isBlank()) {
            msg = result.path("message").asText(null);
        }
        if ((msg == null || msg.isBlank()) && result.path("data").isArray()) {
            for (JsonNode item : result.path("data")) {
                if (!isSuccess(item)) {
                    String itemMsg = item.path("message").asText(null);
                    if (itemMsg != null && !itemMsg.isBlank()) {
                        return itemMsg;
                    }
                }
            }
        }
        return msg;
    }

    private String buildSubmitMessage(SubmitAnalysis analysis, int cachedCount) {
        if (analysis.failedUrls.isEmpty()) {
            return "链接任务添加成功";
        }
        if (analysis.successUrls.isEmpty()) {
            return "链接任务添加失败，已缓存 " + cachedCount + " 条链接";
        }
        return "部分链接添加成功，失败 " + analysis.failedUrls.size() + " 条，已缓存 " + cachedCount + " 条链接";
    }

    private List<Long> cacheUrls(List<String> urls, String wpPathId, String cloudPath, String error, JsonNode response, Long cloudAccountId) {
        List<Long> ids = new ArrayList<>();
        for (String url : urls) {
            OfflineDownloadCache item = OfflineDownloadCache.builder()
                    .url(url)
                    .wpPathId(wpPathId)
                    .savePath(cloudPath)
                    .cloudAccountId(cloudAccountId)
                    .status(OfflineDownloadCache.CacheStatus.PENDING)
                    .retryCount(0)
                    .lastError(trim(error, 2048))
                    .lastResponse(toJson(response))
                    .lastAttemptTime(LocalDateTime.now())
                    .build();
            ids.add(cacheRepository.save(item).getId());
        }
        return ids;
    }

    private void recordHistories(List<String> urls, String cloudPath, boolean success, String error, Long cloudAccountId) {
        for (String url : urls) {
            try {
                historyRepository.save(SyncHistory.builder()
                        .operationType(SyncHistory.OperationType.CLOUD_DOWNLOAD)
                        .fileName(toFileName(url))
                        .cloudPath(cloudPath != null ? cloudPath : "默认目录")
                        .status(success ? SyncHistory.OperationStatus.SUCCESS : SyncHistory.OperationStatus.FAILED)
                        .errorMessage(success ? null : trim(error != null ? error : "添加云下载任务失败", 2048))
                        .syncTaskId(0L)
                        .provider(StorageProvider.CLOUD115)
                        .cloudAccountId(cloudAccountId)
                        .fileSize(0L)
                        .build());
            } catch (Exception e) {
                log.error("记录云下载历史失败: {}", url, e);
            }
        }
    }

    private String resolveCloudPath(String wpPathId, String fallbackPath) {
        try {
            if (wpPathId != null && !wpPathId.isBlank()) {
                Map<String, Object> info = directoryCacheService.getDirectoryInfo(wpPathId);
                if (info != null && info.get("path") != null) {
                    return String.valueOf(info.get("path"));
                }
            }
        } catch (Exception ignored) {
        }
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

    private List<String> splitUrls(String urls) {
        if (urls == null) {
            return List.of();
        }
        return Arrays.stream(urls.split("\\R"))
                .map(String::trim)
                .filter(url -> !url.isEmpty())
                .toList();
    }

    private String toFileName(String url) {
        return trim(url, 255);
    }

    private String toJson(JsonNode response) {
        if (response == null) {
            return null;
        }
        try {
            return trim(objectMapper.writeValueAsString(response), MAX_RESPONSE_LENGTH);
        } catch (Exception e) {
            return null;
        }
    }

    private String trim(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength - 3) + "...";
    }

    private record SubmitAnalysis(List<String> successUrls, List<String> failedUrls, String message) {
    }
}
