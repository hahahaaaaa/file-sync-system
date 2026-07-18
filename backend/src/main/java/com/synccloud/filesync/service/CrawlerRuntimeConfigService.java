package com.synccloud.filesync.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.dto.CrawlerBrowserInstanceUpdateRequest;
import com.synccloud.filesync.dto.CrawlerTaskRuntimeConfigDTO;
import com.synccloud.filesync.entity.CrawlerBrowserInstance;
import com.synccloud.filesync.entity.CrawlerTask;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.CrawlerBrowserInstanceRepository;
import com.synccloud.filesync.repository.CrawlerTaskRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class CrawlerRuntimeConfigService {
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final CrawlerTaskRepository taskRepository;
    private final CrawlerBrowserInstanceRepository browserInstanceRepository;
    private final CrawlerProxyResolver proxyResolver;
    private final ObjectMapper crawlerObjectMapper;

    @Transactional
    public CrawlerTaskRuntimeConfigDTO getRuntimeConfig(Long taskId) {
        CrawlerTask task = taskRepository.findById(taskId)
                .orElseThrow(() -> new BusinessException("任务不存在: " + taskId));
        CrawlerProxyResolver.ResolvedProxy proxy = proxyResolver.resolveForRuntime(task);
        CrawlerBrowserInstance instance = ensureBrowserInstance(task, proxy);
        return CrawlerTaskRuntimeConfigDTO.builder()
                .taskId(task.getId())
                .siteCode(task.getSiteCode())
                .sessionProfileId(resolveSessionProfileId(task))
                .proxyMode((task.getProxyMode() == null ? CrawlerTask.ProxyMode.SITE_DEFAULT : task.getProxyMode()).name())
                .options(readOptions(task))
                .browserInstance(CrawlerTaskRuntimeConfigDTO.BrowserInstance.builder()
                        .name(instance.getManagerProfileName())
                        .managerProfileId(instance.getManagerProfileId())
                        .status(instance.getStatus().name())
                        .build())
                .proxy(proxy == null ? null : CrawlerTaskRuntimeConfigDTO.ProxyConfig.builder()
                        .id(proxy.getId())
                        .name(proxy.getName())
                        .type(proxy.getType().name())
                        .server(proxy.getServer())
                        .summary(proxy.getSummary())
                        .build())
                .build();
    }

    @Transactional
    public CrawlerBrowserInstance updateBrowserInstance(Long taskId, CrawlerBrowserInstanceUpdateRequest request) {
        CrawlerTask task = taskRepository.findById(taskId)
                .orElseThrow(() -> new BusinessException("任务不存在: " + taskId));
        CrawlerBrowserInstance instance = browserInstanceRepository.findByTaskId(taskId)
                .orElseGet(() -> ensureBrowserInstance(task, null));
        if (request.getManagerProfileId() != null) {
            instance.setManagerProfileId(request.getManagerProfileId());
        }
        if (request.getStatus() != null && !request.getStatus().isBlank()) {
            CrawlerBrowserInstance.Status status = CrawlerBrowserInstance.Status.valueOf(request.getStatus().trim().toUpperCase());
            instance.setStatus(status);
            if (status == CrawlerBrowserInstance.Status.RECOVERING && request.getRecoveryCount() == null) {
                instance.setRecoveryCount(instance.getRecoveryCount() == null ? 1 : instance.getRecoveryCount() + 1);
                instance.setLastRecoveredAt(LocalDateTime.now());
            }
        }
        if (request.getLastCdpUrl() != null) {
            instance.setLastCdpUrl(request.getLastCdpUrl());
        }
        if (request.getLastError() != null) {
            instance.setLastError(request.getLastError());
        }
        if (request.getRecoveryCount() != null) {
            instance.setRecoveryCount(Math.max(0, request.getRecoveryCount()));
        }
        if (request.getLastRecoveredAt() != null) {
            instance.setLastRecoveredAt(request.getLastRecoveredAt());
        }
        CrawlerBrowserInstance saved = browserInstanceRepository.save(instance);
        task.setBrowserInstanceName(saved.getManagerProfileName());
        task.setBrowserInstanceStatus(saved.getStatus().name());
        taskRepository.save(task);
        return saved;
    }

    @Transactional
    public CrawlerBrowserInstance markDeleting(Long taskId) {
        return browserInstanceRepository.findByTaskId(taskId)
                .map(instance -> {
                    instance.setStatus(CrawlerBrowserInstance.Status.DELETING);
                    return browserInstanceRepository.save(instance);
                })
                .orElse(null);
    }

    @Transactional
    public void markDeleted(Long taskId) {
        browserInstanceRepository.findByTaskId(taskId).ifPresent(instance -> {
            instance.setStatus(CrawlerBrowserInstance.Status.DELETED);
            browserInstanceRepository.save(instance);
        });
    }

    @Transactional
    public void markCleanupFailed(Long taskId, String error) {
        browserInstanceRepository.findByTaskId(taskId).ifPresent(instance -> {
            instance.setStatus(CrawlerBrowserInstance.Status.FAILED);
            instance.setLastError(error);
            browserInstanceRepository.save(instance);
        });
    }

    private CrawlerBrowserInstance ensureBrowserInstance(CrawlerTask task, CrawlerProxyResolver.ResolvedProxy proxy) {
        return browserInstanceRepository.findByTaskId(task.getId())
                .orElseGet(() -> browserInstanceRepository.save(CrawlerBrowserInstance.builder()
                        .taskId(task.getId())
                        .siteCode(task.getSiteCode())
                        .sessionProfileId(resolveSessionProfileId(task))
                        .managerProfileName(browserProfileName(task))
                        .proxyId(proxy == null ? task.getProxyId() : proxy.getId())
                        .status(CrawlerBrowserInstance.Status.CREATED)
                        .build()));
    }

    private String browserProfileName(CrawlerTask task) {
        return "crawler-" + safe(task.getSiteCode()) + "-task-" + task.getId();
    }

    private String resolveSessionProfileId(CrawlerTask task) {
        if (task.getSessionProfileId() != null && !task.getSessionProfileId().isBlank()) {
            return task.getSessionProfileId();
        }
        return task.getSiteCode() + "-main";
    }

    private Map<String, Object> readOptions(CrawlerTask task) {
        if (task.getRequestJson() == null || task.getRequestJson().isBlank()) {
            return Map.of();
        }
        try {
            Map<String, Object> request = crawlerObjectMapper.readValue(task.getRequestJson(), MAP_TYPE);
            Object options = request.get("options");
            if (options instanceof Map<?, ?> rawOptions) {
                return rawOptions.entrySet().stream()
                        .collect(java.util.stream.Collectors.toMap(
                                entry -> String.valueOf(entry.getKey()),
                                Map.Entry::getValue
                        ));
            }
        } catch (Exception ignored) {
            return Map.of();
        }
        return Map.of();
    }

    private String safe(String value) {
        return (value == null ? "default" : value).replaceAll("[^A-Za-z0-9_.-]+", "_");
    }
}
