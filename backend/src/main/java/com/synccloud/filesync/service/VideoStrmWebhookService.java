package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.synccloud.filesync.client.Cloud115ApiClient;
import com.synccloud.filesync.config.VideoStrmProperties;
import com.synccloud.filesync.entity.VideoStrmHistory;
import com.synccloud.filesync.entity.VideoStrmMapping;
import com.synccloud.filesync.entity.VideoStrmTask;
import com.synccloud.filesync.repository.VideoStrmHistoryRepository;
import com.synccloud.filesync.repository.VideoStrmMappingRepository;
import com.synccloud.filesync.repository.VideoStrmTaskRepository;
import com.synccloud.filesync.util.RedirectUrlUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Service
@RequiredArgsConstructor
public class VideoStrmWebhookService {

    private final VideoStrmTaskRepository taskRepository;
    private final VideoStrmMappingRepository mappingRepository;
    private final VideoStrmHistoryRepository historyRepository;
    private final ObjectProvider<MediaLibraryRefreshService> mediaLibraryRefreshServiceProvider;
    private final Cloud115ApiClient apiClient;
    private final EmbyClient embyClient;
    private final EmbyAccountService embyAccountService;
    private final VideoStrmProperties properties;

    private final Map<String, PlaybackSession> activeSessions = new ConcurrentHashMap<>();
    private final Map<String, PlaybackSession> activeSessionsByItemUser = new ConcurrentHashMap<>();

    @Transactional
    public void handleEmbyWebhook(JsonNode payload, Long taskId) {
        String event = payload.has("Event") ? payload.get("Event").asText() : null;
        JsonNode item = payload.path("Item");
        JsonNode playbackInfo = payload.path("PlaybackInfo");
        JsonNode session = payload.path("Session");
        JsonNode user = payload.path("User");

        if (event == null) {
            log.warn("Emby webhook 缺少 Event 字段");
            return;
        }

        String itemId = item.has("Id") ? item.get("Id").asText() : null;
        String itemName = item.has("Name") ? item.get("Name").asText() : "unknown";
        String userId = user.has("Id") ? user.get("Id").asText() : null;
        String userName = user.has("Name") ? user.get("Name").asText() : "unknown";
        String playSessionId = playbackInfo.has("PlaySessionId") ? playbackInfo.get("PlaySessionId").asText() : null;
        String sessionId = session.has("Id") ? session.get("Id").asText() : null;
        String sessionKey = sessionId != null && !sessionId.isBlank()
                ? sessionId
                : (playSessionId != null && !playSessionId.isBlank() ? playSessionId : UUID.randomUUID().toString());
        long positionTicks = playbackInfo.has("PositionTicks") ? playbackInfo.get("PositionTicks").asLong() : 0;
        long positionSeconds = positionTicks / 10_000_000;

        recordWebhookHistory(taskId, "EMBY", event, itemId, itemName, userName, null, null);

        switch (event) {
            case "playback.start" -> handlePlaybackStart(taskId, itemId, itemName, sessionKey, userName);
            case "playback.stop" -> handlePlaybackStop(taskId, itemId, itemName, sessionKey, userName, userId, positionSeconds, payload);
            case "playback.pause" -> handlePlaybackPause(taskId, itemId, sessionKey, userName);
            case "playback.unpause" -> handlePlaybackUnpause(taskId, itemId, sessionKey, userName);
            default -> log.debug("未处理的 Emby 事件: {}", event);
        }
    }

    @Transactional
    public void handleJellyfinWebhook(JsonNode payload, Long taskId) {
        String notificationType = payload.has("NotificationType") ? payload.get("NotificationType").asText() : null;
        String itemId = payload.has("ItemId") ? payload.get("ItemId").asText() : null;
        String itemName = payload.has("Name") ? payload.get("Name").asText() : "unknown";
        String userName = payload.has("NotificationUsername") ? payload.get("NotificationUsername").asText() : "unknown";
        String userId = null;
        String playSessionId = payload.has("PlaySessionId") ? payload.get("PlaySessionId").asText() : UUID.randomUUID().toString();
        long positionTicks = payload.has("PlaybackPositionTicks") ? payload.get("PlaybackPositionTicks").asLong() : 0;
        long positionSeconds = positionTicks / 10_000_000;

        if (notificationType == null) {
            log.warn("Jellyfin webhook 缺少 NotificationType 字段");
            return;
        }

        recordWebhookHistory(taskId, "JELLYFIN", notificationType, itemId, itemName, userName, null, null);

        switch (notificationType) {
            case "PlaybackStart" -> handlePlaybackStart(taskId, itemId, itemName, playSessionId, userName);
            case "PlaybackStop" -> handlePlaybackStop(taskId, itemId, itemName, playSessionId, userName, userId, positionSeconds, payload);
            case "PlaybackPause" -> handlePlaybackPause(taskId, itemId, playSessionId, userName);
            case "PlaybackUnpause" -> handlePlaybackUnpause(taskId, itemId, playSessionId, userName);
            default -> log.debug("未处理的 Jellyfin 事件: {}", notificationType);
        }
    }

    private void handlePlaybackStart(Long taskId, String itemId, String itemName, String sessionId, String userName) {
        if (itemId == null) return;
        log.info("播放开始: itemId={}, itemName={}, sessionId={}, user={}", itemId, itemName, sessionId, userName);

        PlaybackSession ps = new PlaybackSession(itemId, itemName, System.currentTimeMillis(), userName);
        activeSessions.put(sessionId, ps);
        activeSessionsByItemUser.put(itemUserKey(itemId, userName), ps);
    }

    private void handlePlaybackStop(Long taskId, String itemId, String itemName, String sessionId, String userName, String userId, long positionSeconds, JsonNode payload) {
        if (itemId == null) return;
        log.info("播放停止: itemId={}, itemName={}, sessionId={}, user={}, positionSeconds={}", itemId, itemName, sessionId, userName, positionSeconds);

        PlaybackSession session = activeSessions.remove(sessionId);
        if (session == null) {
            session = activeSessionsByItemUser.remove(itemUserKey(itemId, userName));
        } else {
            activeSessionsByItemUser.remove(itemUserKey(itemId, userName), session);
        }
        if (session == null) {
            log.debug("未找到对应的播放会话: {}", sessionId);
            return;
        }
        removeAllSessionAliases(session);

        long playDurationSeconds = (System.currentTimeMillis() - session.startTime) / 1000;
        if (playDurationSeconds < 5) {
            log.info("播放失败/未完整播放: itemId={}, itemName={}, playDuration={}s, position={}s, completed={}",
                    itemId, itemName, playDurationSeconds, positionSeconds, false);

            refreshStrmForItem(taskId, itemId, itemName, userName, userId, playDurationSeconds);
        } else {
            log.info("正常播放结束，不刷新STRM: itemId={}, itemName={}, playDuration={}s", itemId, itemName, playDurationSeconds);
        }
    }

    private void handlePlaybackPause(Long taskId, String itemId, String sessionId, String userName) {
        PlaybackSession session = activeSessions.get(sessionId);
        if (session == null && itemId != null && userName != null) {
            session = activeSessionsByItemUser.get(itemUserKey(itemId, userName));
        }
        if (session != null) {
            session.paused = true;
            session.pauseTime = System.currentTimeMillis();
        }
    }

    private void handlePlaybackUnpause(Long taskId, String itemId, String sessionId, String userName) {
        PlaybackSession session = activeSessions.get(sessionId);
        if (session == null && itemId != null && userName != null) {
            session = activeSessionsByItemUser.get(itemUserKey(itemId, userName));
        }
        if (session != null && session.paused) {
            long pauseDuration = System.currentTimeMillis() - session.pauseTime;
            session.startTime += pauseDuration;
            session.paused = false;
        }
    }

    private void removeAllSessionAliases(PlaybackSession session) {
        Iterator<Map.Entry<String, PlaybackSession>> it = activeSessions.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, PlaybackSession> e = it.next();
            if (e.getValue() == session) {
                it.remove();
            }
        }
        activeSessionsByItemUser.values().removeIf(v -> v == session);
    }

    private String itemUserKey(String itemId, String userName) {
        return (itemId == null ? "" : itemId) + "|" + (userName == null ? "" : userName);
    }

    private void refreshStrmForItem(Long taskId, String itemId, String itemName, String userName, String userId, long playDurationSeconds) {
        List<VideoStrmTask> tasks = getRelevantTasks(taskId, itemId);
        if (tasks.isEmpty()) {
            log.debug("未找到关联的任务: taskId={}, itemId={}", taskId, itemId);
            return;
        }

        for (VideoStrmTask task : tasks) {
            if (!Boolean.TRUE.equals(task.getWebhookEnabled())) {
                continue;
            }

            Integer failedSeconds = task.getPlaybackFailedSeconds();
            if (failedSeconds == null) failedSeconds = 5;

            if (playDurationSeconds >= failedSeconds) {
                log.debug("播放时间{}秒 >= 失败阈值{}秒，不刷新", playDurationSeconds, failedSeconds);
                continue;
            }

            try {
                refreshStrmByItemId(task, itemId, itemName, userId, "WEBHOOK");
            } catch (Exception e) {
                log.error("刷新STRM失败: taskId={}, itemId={}, error={}", task.getId(), itemId, e.getMessage());
                recordHistory(task, VideoStrmHistory.OperationType.REFRESH_URL, VideoStrmHistory.OperationStatus.FAILED,
                        itemName, null, null, null, 0L, e.getMessage(), null, "WEBHOOK");
            }
        }
    }

    private List<VideoStrmTask> getRelevantTasks(Long taskId, String itemId) {
        if (taskId != null) {
            return taskRepository.findById(taskId).map(List::of).orElse(List.of());
        }
        return taskRepository.findByWebhookEnabledTrue();
    }

    public void refreshStrmByItemId(VideoStrmTask task, String itemId, String itemName, String userId, String operator) throws Exception {
        if (itemName == null || itemName.isBlank()) {
            log.warn("itemName为空，无法刷新: itemId={}", itemId);
            recordHistory(task, VideoStrmHistory.OperationType.REFRESH_URL, VideoStrmHistory.OperationStatus.FAILED,
                    itemName, null, null, null, 0L, "itemName为空", null, operator);
            return;
        }

        boolean refreshed = false;
        String errorMsg = null;

        String serverUrl = null;
        String apiKey = null;

        if (task.getEmbyAccountId() != null) {
            var account = embyAccountService.getById(task.getEmbyAccountId());
            if (account != null) {
                serverUrl = account.getServerUrl();
                apiKey = embyAccountService.resolveApiKey(account);
            }
        }

        if (serverUrl != null && apiKey != null) {
            try {
                JsonNode itemDetails = embyClient.getItem(serverUrl, apiKey, userId, itemId, "MediaSources,Path,Name");
                JsonNode mediaSources = itemDetails.path("MediaSources");
                if (mediaSources.isArray() && mediaSources.size() > 0) {
                    JsonNode firstMediaSource = mediaSources.get(0);
                    String videoPath = firstMediaSource.has("Path") ? firstMediaSource.get("Path").asText() : null;

                    if (videoPath != null && videoPath.endsWith(".strm")) {
                        Path strmPath = Paths.get(videoPath);
                        if (Files.exists(strmPath)) {
                            refreshed = refreshStrmFromPath(task, strmPath, operator, itemName);
                        }
                    }
                }
            } catch (RuntimeException e) {
                if (e.getMessage() != null && e.getMessage().contains("HTTP 404")) {
                    log.warn("Item在Emby中不存在，尝试通过itemName匹配: itemId={}, itemName={}", itemId, itemName);
                } else {
                    log.warn("查询Emby API失败: {}", e.getMessage());
                }
                errorMsg = e.getMessage();
            }
        }

        if (!refreshed) {
            refreshed = refreshStrmByItemName(task, itemName, operator);
        }

        if (refreshed && serverUrl != null && apiKey != null && userId != null && itemId != null) {
            try {
                embyClient.markItemAsUnwatched(serverUrl, apiKey, userId, itemId);
            } catch (Exception e) {
                log.warn("标记Item为未观看失败: userId={}, itemId={}, error={}", userId, itemId, e.getMessage());
            }
        }

        if (!refreshed) {
            String msg = errorMsg != null ? errorMsg : "未找到对应的STRM文件";
            log.warn("STRM刷新失败: taskId={}, itemId={}, itemName={}, error={}", task.getId(), itemId, itemName, msg);
            recordHistory(task, VideoStrmHistory.OperationType.REFRESH_URL, VideoStrmHistory.OperationStatus.FAILED,
                    itemName, null, null, null, 0L, msg, null, operator);
        }
    }

    private boolean refreshStrmFromPath(VideoStrmTask task, Path strmPath, String operator, String itemName) throws Exception {
        String videoFileName = strmPath.getFileName().toString();
        String pickCode = findPickCodeByTaskAndFileName(task, videoFileName);

        Optional<VideoStrmMapping> mappingOpt = mappingRepository.findByTaskIdAndVideoName(task.getId(), videoFileName.replace(".strm", ""));
        VideoStrmMapping mapping = mappingOpt.orElse(null);

        String generateMode = task.getGenerateMode();
        boolean isSeparateMode = "SEPARATE".equalsIgnoreCase(generateMode);
        boolean useRedirect = (task.getRedirectEnabled() != null ? task.getRedirectEnabled() : properties.getRedirect().isEnabled());

        String newUrl;
        if (isSeparateMode) {
            String baseUrl = getRedirectBaseUrl(task);
            newUrl = baseUrl + "/api/strm/redirect/" + mapping.getId();
            log.debug("SEPARATE mode: Using redirect URL for refresh, mappingId={}, baseUrl={}", mapping.getId(), baseUrl);
        } else if (useRedirect && mapping != null) {
            String baseUrl = getRedirectBaseUrl(task);
            newUrl = baseUrl + "/api/strm/redirect/" + mapping.getId();
            log.debug("FULL mode + redirect: Using redirect URL for refresh, mappingId={}, baseUrl={}", mapping.getId(), baseUrl);
        } else if (pickCode != null && !pickCode.isBlank()) {
            newUrl = fetchPlayUrl(pickCode);
        } else {
            return false;
        }

        Files.writeString(strmPath, newUrl + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);

        if (mapping != null) {
            mapping.setLastPlayUrlHash(sha1Hex(newUrl));
            mapping.setLastGeneratedAt(LocalDateTime.now());
            mapping.setLastError(null);
            mappingRepository.save(mapping);
        }

        recordHistory(task, VideoStrmHistory.OperationType.REFRESH_URL, VideoStrmHistory.OperationStatus.SUCCESS,
                itemName, strmPath.toString(), null, null, 0L, "refreshed by webhook", null, operator);

        log.info("STRM刷新成功(路径匹配): taskId={}, itemName={}, path={}, useRedirect={}", task.getId(), itemName, strmPath, useRedirect);
        return true;
    }

    private boolean refreshStrmByItemName(VideoStrmTask task, String itemName, String operator) {
        String baseName = itemName;
        if (baseName.endsWith(".strm")) {
            baseName = baseName.replace(".strm", "");
        }

        List<VideoStrmMapping> mappings = mappingRepository.findByTaskId(task.getId());
        String generateMode = task.getGenerateMode();
        boolean isSeparateMode = "SEPARATE".equalsIgnoreCase(generateMode);
        boolean useRedirect = (task.getRedirectEnabled() != null ? task.getRedirectEnabled() : properties.getRedirect().isEnabled());
        
        for (VideoStrmMapping mapping : mappings) {
            String videoName = mapping.getVideoName();
            if (videoName != null && (videoName.equals(itemName) || videoName.equals(baseName) || itemName.contains(videoName) || videoName.contains(itemName))) {
                String strmPathStr = mapping.getStrmPath();
                if (strmPathStr != null) {
                    Path strmPath = Paths.get(strmPathStr);
                    if (Files.exists(strmPath)) {
                        try {
                            String newUrl;
                            if (isSeparateMode) {
                                String baseUrl = getRedirectBaseUrl(task);
                                newUrl = baseUrl + "/api/strm/redirect/" + mapping.getId();
                                log.debug("SEPARATE mode: Using redirect URL for refresh by itemName, mappingId={}, baseUrl={}", mapping.getId(), baseUrl);
                            } else if (useRedirect) {
                                String baseUrl = getRedirectBaseUrl(task);
                                newUrl = baseUrl + "/api/strm/redirect/" + mapping.getId();
                                log.debug("FULL mode + redirect: Using redirect URL for refresh by itemName, mappingId={}, baseUrl={}", mapping.getId(), baseUrl);
                            } else {
                                String pickCode = mapping.getPickCode();
                                if (pickCode == null || pickCode.isBlank()) {
                                    continue;
                                }
                                newUrl = fetchPlayUrl(pickCode);
                            }
                            Files.writeString(strmPath, newUrl + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);

                            mapping.setLastPlayUrlHash(sha1Hex(newUrl));
                            mapping.setLastGeneratedAt(LocalDateTime.now());
                            mapping.setLastError(null);
                            mappingRepository.save(mapping);

                            recordHistory(task, VideoStrmHistory.OperationType.REFRESH_URL, VideoStrmHistory.OperationStatus.SUCCESS,
                                    itemName, strmPath.toString(), null, null, 0L, "refreshed by webhook (itemName匹配)", null, operator);

                            log.info("STRM刷新成功(itemName匹配): taskId={}, itemName={}, mappingVideoName={}, path={}, useRedirect={}", 
                                    task.getId(), itemName, videoName, strmPath, useRedirect);
                            return true;
                        } catch (Exception e) {
                            log.warn("刷新STRM失败: path={}, error={}", strmPath, e.getMessage());
                        }
                    }
                }
            }
        }
        return false;
    }

    private String findPickCodeByTaskAndFileName(VideoStrmTask task, String videoFileName) {
        String baseName = videoFileName.replace(".strm", "");
        Optional<VideoStrmMapping> mappingOpt = mappingRepository.findByTaskIdAndVideoName(task.getId(), baseName);
        return mappingOpt.map(VideoStrmMapping::getPickCode).orElse(null);
    }

    private String fetchPlayUrl(String pickCode) throws Exception {
        JsonNode res = apiClient.getVideoPlay(pickCode);
        JsonNode data = res.path("data");
        JsonNode videoUrlNode = data.path("video_url");
        if (videoUrlNode.isArray() && videoUrlNode.size() > 0) {
            JsonNode first = videoUrlNode.get(0);
            if (first.isTextual()) return first.asText();
            if (first.has("url") && first.get("url").isTextual()) return first.get("url").asText();
            if (first.has("play_url") && first.get("play_url").isTextual()) return first.get("play_url").asText();
            if (first.has("m3u8") && first.get("m3u8").isTextual()) return first.get("m3u8").asText();
        }
        if (data.has("url") && data.get("url").isTextual()) return data.get("url").asText();
        if (data.has("play_url") && data.get("play_url").isTextual()) return data.get("play_url").asText();
        throw new RuntimeException("未获取到播放地址");
    }

    private String sha1Hex(String value) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-1");
            byte[] bytes = md.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : bytes) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
    }

    private void recordHistory(VideoStrmTask task, VideoStrmHistory.OperationType type, VideoStrmHistory.OperationStatus status,
                               String fileName, String localPath, String cloudPath, Long fileSize,
                               Long durationMs, String errorMessage, String sha1, String operator) {
        try {
            historyRepository.save(VideoStrmHistory.builder()
                    .taskId(task.getId())
                    .operationType(type)
                    .status(status)
                    .fileName(fileName)
                    .localPath(localPath)
                    .cloudPath(cloudPath)
                    .fileSize(fileSize)
                    .durationMs(durationMs)
                    .errorMessage(errorMessage)
                    .provider("WEBHOOK")
                    .cloudAccountId(task.getCloudAccountId())
                    .sha1(sha1)
                    .operator(operator)
                    .build());
        } catch (Exception e) {
            log.warn("写入video_strm_history失败: {}", e.getMessage());
        }
    }

    private void recordWebhookHistory(Long taskId, String source, String event, String itemId, String itemName, String userName, String detail, String error) {
        try {
            if (taskId != null) {
                VideoStrmTask task = taskRepository.findById(taskId).orElse(null);
                if (task != null) {
                    historyRepository.save(VideoStrmHistory.builder()
                            .taskId(taskId)
                            .operationType(VideoStrmHistory.OperationType.SCAN)
                            .status(error == null ? VideoStrmHistory.OperationStatus.SUCCESS : VideoStrmHistory.OperationStatus.FAILED)
                            .fileName(String.format("[%s] %s - %s", source, event, itemName))
                            .localPath(itemId)
                            .cloudPath(userName)
                            .durationMs(0L)
                            .errorMessage(error)
                            .provider(source)
                            .cloudAccountId(task.getCloudAccountId())
                            .operator("WEBHOOK")
                            .build());
                }
            }
        } catch (Exception e) {
            log.warn("记录webhook历史失败: {}", e.getMessage());
        }
    }

    public Map<String, String> getWebhookUrls(Long taskId) {
        Map<String, String> urls = new HashMap<>();
        String baseUrl = getBaseUrl();

        if (taskId != null) {
            urls.put("emby", baseUrl + "/api/webhook/emby?taskId=" + taskId);
            urls.put("jellyfin", baseUrl + "/api/webhook/jellyfin?taskId=" + taskId);
        } else {
            urls.put("emby", baseUrl + "/api/webhook/emby");
            urls.put("jellyfin", baseUrl + "/api/webhook/jellyfin");
        }

        return urls;
    }

    private String getBaseUrl() {
        String port = System.getenv("SERVER_PORT");
        if (port == null) port = "8080";
        return "http://localhost:" + port;
    }

    private String getRedirectBaseUrl(VideoStrmTask task) {
        String taskBaseUrl = RedirectUrlUtils.normalizeBaseUrl(task.getRedirectBaseUrl());
        if (taskBaseUrl != null) {
            return taskBaseUrl;
        }
        String defaultBaseUrl = properties.getRedirect() != null
                ? RedirectUrlUtils.normalizeBaseUrl(properties.getRedirect().getBaseUrl())
                : null;
        return defaultBaseUrl != null ? defaultBaseUrl : "http://localhost:8080";
    }

    private static class PlaybackSession {
        String itemId;
        String itemName;
        long startTime;
        String userName;
        boolean paused;
        long pauseTime;

        PlaybackSession(String itemId, String itemName, long startTime, String userName) {
            this.itemId = itemId;
            this.itemName = itemName;
            this.startTime = startTime;
            this.userName = userName;
            this.paused = false;
        }
    }
}
