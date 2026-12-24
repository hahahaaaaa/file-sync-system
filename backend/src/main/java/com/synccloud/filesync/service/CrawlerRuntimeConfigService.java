package com.synccloud.filesync.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.dto.CrawlerBrowserInstanceUpdateRequest;
import com.synccloud.filesync.dto.CrawlerTaskRuntimeConfigDTO;
import com.synccloud.filesync.entity.CrawlerBrowserInstance;
import com.synccloud.filesync.entity.CrawlerSite;
import com.synccloud.filesync.entity.CrawlerTask;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.CrawlerBrowserInstanceRepository;
import com.synccloud.filesync.repository.CrawlerSiteAccountRepository;
import com.synccloud.filesync.repository.CrawlerSiteRepository;
import com.synccloud.filesync.repository.CrawlerSiteTypeConfigRepository;
import com.synccloud.filesync.repository.CrawlerTaskRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 任务运行时配置：worker 代理、浏览器 profile、站点参数的唯一来源。
 *
 * <p>本接口对历史任务必须返回 200：代理失效不抛错，改为返回 {@code proxyError}
 * 让 worker 把任务明确失败，避免 worker 收到 500 后反复重试（§A6.4）。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CrawlerRuntimeConfigService {
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final CrawlerTaskRepository taskRepository;
    private final CrawlerBrowserInstanceRepository browserInstanceRepository;
    private final CrawlerSiteRepository siteRepository;
    private final CrawlerProxyResolver proxyResolver;
    private final ObjectMapper crawlerObjectMapper;
    private final CrawlerSiteAccountRepository siteAccountRepository;
    private final CrawlerSiteTypeConfigRepository siteTypeConfigRepository;

    @Transactional
    public CrawlerTaskRuntimeConfigDTO getRuntimeConfig(Long taskId) {
        CrawlerTask task = taskRepository.findById(taskId)
                .orElseThrow(() -> new BusinessException("任务不存在: " + taskId));
        CrawlerProxyResolver.ResolvedProxy proxy = null;
        String proxyError = null;
        try {
            proxy = proxyResolver.resolveForRuntime(task);
        } catch (BusinessException e) {
            // 历史 SELECTED 任务的代理已删除：返回 200 + 明确错误码，由 worker 标记任务失败。
            proxyError = "TASK_PROXY_DELETED";
            log.warn("runtime-config 代理不可用 taskId={} site={}: {}", taskId, task.getSiteCode(), e.getMessage());
        }
        CrawlerProxyResolver.ProxySource source = proxyError == null
                ? proxyResolver.resolveSource(modeOf(task), proxy)
                : CrawlerProxyResolver.ProxySource.DIRECT;
        CrawlerBrowserInstance instance = ensureBrowserInstance(task, proxy);
        // 额度配置每次现读 DB（不做任务级快照）：改上限 / 冷却分钟对运行中任务立即生效
        Integer dailyChapterLimit = null;
        Long quotaConfigVersion = null;
        if (task.getUsedAccountId() != null) {
            var account = siteAccountRepository.findById(task.getUsedAccountId()).orElse(null);
            if (account != null) {
                dailyChapterLimit = account.getDailyChapterLimit();
                quotaConfigVersion = account.getQuotaConfigVersion();
            }
        }
        Integer quotaCooldownMinutes = siteTypeConfigRepository.findById(task.getSiteCode())
                .map(cfg -> cfg.getQuotaCooldownMinutes())
                .orElse(null);
        return CrawlerTaskRuntimeConfigDTO.builder()
                .taskId(task.getId())
                .siteCode(task.getSiteCode())
                .sessionProfileId(resolveSessionProfileId(task))
                .dailyChapterLimit(dailyChapterLimit)
                .quotaCooldownMinutes(quotaCooldownMinutes)
                .quotaConfigVersion(quotaConfigVersion)
                .proxyMode(modeOf(task).name())
                .proxySource(source.name())
                .proxyError(proxyError)
                .options(readOptions(task))
                .browserInstance(CrawlerTaskRuntimeConfigDTO.BrowserInstance.builder()
                        .name(instance.getManagerProfileName())
                        .managerProfileId(instance.getManagerProfileId())
                        .status(instance.getStatus() == null ? null : instance.getStatus().name())
                        .build())
                .proxy(proxy == null ? null : CrawlerTaskRuntimeConfigDTO.ProxyConfig.builder()
                        .id(proxy.getId())
                        .name(proxy.getName())
                        .type(proxy.getType() == null ? "HTTP" : proxy.getType().name())
                        .server(proxy.getServer())
                        .summary(proxy.getSummary())
                        .build())
                .build();
    }

    /**
     * worker 上报的实际生效代理，用于任务详情核对「页面显示 = 实际执行」。
     */
    @Transactional
    public void reportEffectiveProxy(Long taskId, String source, String summary) {
        CrawlerTask task = taskRepository.findById(taskId)
                .orElseThrow(() -> new BusinessException("任务不存在: " + taskId));
        task.setEffectiveProxySource(source == null || source.isBlank() ? null : source.trim().toUpperCase());
        task.setEffectiveProxySummary(summary == null || summary.isBlank() ? null : trimToLength(summary, 255));
        taskRepository.save(task);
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
        task.setBrowserInstanceStatus(saved.getStatus() == null ? null : saved.getStatus().name());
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

    private CrawlerTask.ProxyMode modeOf(CrawlerTask task) {
        return task.getProxyMode() == null ? CrawlerTask.ProxyMode.SITE_DEFAULT : task.getProxyMode();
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

    /**
     * 会话 Profile 解析顺序：任务显式指定 → 站点默认 profile（crawler_site.profile_id，CloakBrowser 在线 profile id）。
     * <b>不再</b>回退 {@code <site>-main} 这种本地命名——会话已统一由 CloakBrowser Manager 管理，
     * 拼一个不存在的名字只会让任务报「没有找到浏览器 profile」。没配就是 null，由 worker 按无会话处理。
     */
    private String resolveSessionProfileId(CrawlerTask task) {
        if (task.getSessionProfileId() != null && !task.getSessionProfileId().isBlank()) {
            return task.getSessionProfileId().trim();
        }
        CrawlerSite site = siteRepository.findByCodeAndDeletedAtIsNull(task.getSiteCode()).orElse(null);
        if (site != null && site.getProfileId() != null && !site.getProfileId().isBlank()) {
            return site.getProfileId().trim();
        }
        return null;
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

    private String trimToLength(String value, int max) {
        String text = value.trim();
        return text.length() <= max ? text : text.substring(0, max);
    }

    private String safe(String value) {
        return (value == null ? "default" : value).replaceAll("[^A-Za-z0-9_.-]+", "_");
    }
}
