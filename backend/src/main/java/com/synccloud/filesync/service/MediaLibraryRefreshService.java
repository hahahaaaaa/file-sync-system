package com.synccloud.filesync.service;

import com.synccloud.filesync.config.VideoStrmProperties;
import com.synccloud.filesync.entity.VideoStrmHistory;
import com.synccloud.filesync.entity.VideoStrmTask;
import com.synccloud.filesync.entity.EmbyAccount;
import com.synccloud.filesync.repository.VideoStrmHistoryRepository;
import com.synccloud.filesync.repository.VideoStrmTaskRepository;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
@RequiredArgsConstructor
public class MediaLibraryRefreshService {
    private final VideoStrmProperties properties;
    private final EmbyClient embyClient;
    private final VideoStrmHistoryRepository historyRepository;
    private final VideoStrmTaskRepository taskRepository;
    private final EmbyAccountService embyAccountService;

    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(1);
    private final Map<Long, ScheduledFuture<?>> pending = new ConcurrentHashMap<>();

    public void requestRefresh(VideoStrmTask task, String operator) {
        if (task == null || !Boolean.TRUE.equals(task.getEmbyRefreshEnabled())) return;
        if (task.getEmbyAccountId() == null) {
            if (task.getEmbyServerUrl() == null || task.getEmbyServerUrl().isBlank()) return;
            if (task.getEmbyApiKey() == null || task.getEmbyApiKey().isBlank()) return;
        } else {
            EmbyAccount account = embyAccountService.getById(task.getEmbyAccountId());
            String key = embyAccountService.resolveApiKey(account);
            if (account.getServerUrl() == null || account.getServerUrl().isBlank()) return;
            if (key == null || key.isBlank()) return;
        }

        int debounceSeconds = properties.getEmby() != null ? properties.getEmby().getDebounceSeconds() : 10;
        long delay = Math.max(1, debounceSeconds);

        ScheduledFuture<?> old = pending.get(task.getId());
        if (old != null) {
            old.cancel(false);
        }
        pending.put(task.getId(), scheduler.schedule(() -> doRefresh(task.getId(), operator), delay, TimeUnit.SECONDS));
    }

    public boolean testConnection(String serverUrl, String apiKey) {
        return embyClient.testConnection(serverUrl, apiKey);
    }

    private void doRefresh(Long taskId, String operator) {
        pending.remove(taskId);

        VideoStrmTask task = taskRepository.findById(taskId).orElse(null);
        if (task == null) return;

        long startMs = System.currentTimeMillis();
        try {
            String serverUrl = task.getEmbyServerUrl();
            String apiKey = task.getEmbyApiKey();
            if (task.getEmbyAccountId() != null) {
                EmbyAccount account = embyAccountService.getById(task.getEmbyAccountId());
                if (account == null) return;
                
                if ("OFFLINE".equals(account.getStatus())) {
                    throw new RuntimeException("Emby账号离线: " + account.getErrorMessage());
                }
                
                serverUrl = account.getServerUrl();
                apiKey = embyAccountService.resolveApiKey(account);
            }

            if (serverUrl == null || serverUrl.isBlank()) return;
            if (apiKey == null || apiKey.isBlank()) return;

            String mode = task.getEmbyRefreshMode();
            String effectiveMode = (mode == null || mode.isBlank())
                    ? (properties.getEmby() != null ? properties.getEmby().getRefreshMode() : "LIBRARY")
                    : mode;

            effectiveMode = effectiveMode.trim().toUpperCase();
            if (Objects.equals(effectiveMode, "LIBRARIES")) {
                String ids = task.getEmbyLibraryIds();
                for (String id : parseIds(ids)) {
                    if (id == null || id.isBlank()) continue;
                    embyClient.refreshItem(serverUrl, apiKey, id, true);
                }
            } else {
                embyClient.refreshLibrary(serverUrl, apiKey);
            }
            historyRepository.save(VideoStrmHistory.builder()
                    .taskId(taskId)
                    .operationType(VideoStrmHistory.OperationType.EMBY_REFRESH)
                    .status(VideoStrmHistory.OperationStatus.SUCCESS)
                    .fileName("EMBY_REFRESH")
                    .durationMs(System.currentTimeMillis() - startMs)
                    .provider("EMBY")
                    .cloudAccountId(task.getCloudAccountId())
                    .operator(operator)
                    .build());
        } catch (Exception e) {
            historyRepository.save(VideoStrmHistory.builder()
                    .taskId(taskId)
                    .operationType(VideoStrmHistory.OperationType.EMBY_REFRESH)
                    .status(VideoStrmHistory.OperationStatus.FAILED)
                    .fileName("EMBY_REFRESH")
                    .durationMs(System.currentTimeMillis() - startMs)
                    .errorMessage(e.getMessage())
                    .provider("EMBY")
                    .cloudAccountId(task.getCloudAccountId())
                    .operator(operator)
                    .build());
        }
    }

    private Iterable<String> parseIds(String v) {
        if (v == null) return java.util.List.of();
        String s = v.trim();
        if (s.isEmpty()) return java.util.List.of();
        if (s.startsWith("[") && s.endsWith("]")) {
            s = s.substring(1, s.length() - 1).trim();
        }
        s = s.replace("\"", "").replace("'", "");
        String[] parts = s.split("[,;\\n\\r\\t ]+");
        java.util.List<String> out = new java.util.ArrayList<>();
        for (String p : parts) {
            String t = p.trim();
            if (!t.isEmpty()) out.add(t);
        }
        return out;
    }

    @PreDestroy
    public void shutdown() {
        scheduler.shutdownNow();
    }
}
