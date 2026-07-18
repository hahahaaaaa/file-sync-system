package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.dto.CrawlerTaskCreateRequest;
import com.synccloud.filesync.dto.CrawlerTaskLogEntry;
import com.synccloud.filesync.dto.CrawlerTaskProgressRequest;
import com.synccloud.filesync.entity.CrawlerSite;
import com.synccloud.filesync.entity.CrawlerTask;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.CrawlerSiteRepository;
import com.synccloud.filesync.repository.CrawlerTaskRepository;
import com.synccloud.filesync.scheduler.CrawlerSchedulerService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.quartz.CronExpression;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Service
@RequiredArgsConstructor
public class CrawlerTaskService {
    private static final List<String> ALLOWED_SIS_FORUM_IDS = List.of("322", "383", "334");
    private static final String VERIFICATION_SKIP_REQUESTED_PHASE = "verification_skip_requested";

    private final CrawlerTaskRepository taskRepository;
    private final CrawlerSiteRepository siteRepository;
    private final CrawlerQueueService queueService;
    private final CrawlerSchedulerService schedulerService;
    private final ObjectMapper crawlerObjectMapper;
    private final SimpMessagingTemplate messagingTemplate;
    private final CrawlerProxyResolver proxyResolver;
    private final CrawlerRuntimeConfigService runtimeConfigService;
    private final CrawlerBrowserManagerClient browserManagerClient;
    private final ConcurrentHashMap<Long, List<CrawlerTaskLogEntry>> taskLogs = new ConcurrentHashMap<>();

    @Transactional
    public CrawlerTask createTask(CrawlerTaskCreateRequest request) {
        PreparedTaskRequest prepared = prepareRequest(request);

        CrawlerTask task = CrawlerTask.builder()
                .siteCode(prepared.siteCode())
                .taskType(request.getTaskType() == null ? CrawlerTask.TaskType.CRAWL_LIST : request.getTaskType())
                .status(CrawlerTask.Status.PENDING)
                .phase(prepared.scheduleEnabled() ? "scheduled" : "queued")
                .progressPercent(0)
                .cronExpression(prepared.cronExpression())
                .scheduleEnabled(prepared.scheduleEnabled())
                .sessionProfileId(prepared.sessionProfileId())
                .proxyMode(prepared.proxyMode())
                .proxyId(prepared.proxy() == null ? request.getProxyId() : prepared.proxy().getId())
                .proxyName(prepared.proxy() == null ? null : prepared.proxy().getName())
                .proxySummary(prepared.proxy() == null ? null : prepared.proxy().getSummary())
                .queueToken(prepared.scheduleEnabled() ? null : newQueueToken())
                .requestJson(prepared.requestJson())
                .build();
        CrawlerTask saved = taskRepository.save(task);
        saved.setBrowserInstanceName("crawler-" + prepared.siteCode() + "-task-" + saved.getId());
        saved.setBrowserInstanceStatus("CREATED");
        saved = taskRepository.save(saved);
        addLog(saved.getId(), "INFO", "queued", "任务已创建", request.getStartUrl());

        if (prepared.scheduleEnabled()) {
            try {
                schedulerService.scheduleTask(saved);
            } catch (Exception e) {
                log.warn("创建任务后注册定时调度失败: taskId={}, {}", saved.getId(), e.getMessage());
            }
        } else {
            enqueueAfterCommit(saved);
        }
        publish(saved);
        return saved;
    }

    public Page<CrawlerTask> search(String siteCode, String status, int page, int size) {
        CrawlerTask.Status taskStatus = null;
        if (status != null && !status.isBlank()) {
            taskStatus = CrawlerTask.Status.valueOf(status.trim().toUpperCase());
        }
        String normalizedSite = siteCode == null || siteCode.isBlank() ? null : normalizeSiteCode(siteCode);
        return taskRepository.search(normalizedSite, taskStatus, PageRequest.of(Math.max(0, page), Math.max(1, size)));
    }

    @Transactional
    public CrawlerTask retry(Long id) {
        CrawlerTask task = getTask(id);
        if (task.getStatus() != CrawlerTask.Status.FAILED) {
            throw new BusinessException("只有失败任务可以重试");
        }
        task.setStatus(CrawlerTask.Status.PENDING);
        task.setPhase("queued");
        task.setProgressPercent(0);
        task.setErrorMessage(null);
        task.setFinishedAt(null);
        task.setRetryCount(task.getRetryCount() == null ? 1 : task.getRetryCount() + 1);
        task.setQueueToken(newQueueToken());
        CrawlerTask saved = taskRepository.save(task);
        addLog(id, "INFO", "queued", "任务已重新投递", task.getCurrentUrl());
        enqueueAfterCommit(saved);
        publish(saved);
        return saved;
    }

    @Transactional
    public CrawlerTask updateTask(Long id, CrawlerTaskCreateRequest request) {
        CrawlerTask task = getTask(id);
        if (task.getStatus() == CrawlerTask.Status.RUNNING
                || (task.getStatus() == CrawlerTask.Status.PENDING
                && task.getQueueToken() != null
                && !task.getQueueToken().isBlank())) {
            throw new BusinessException("任务正在运行或已排队，无法编辑");
        }

        PreparedTaskRequest prepared = prepareRequest(request);
        task.setSiteCode(prepared.siteCode());
        task.setTaskType(request.getTaskType() == null ? CrawlerTask.TaskType.CRAWL_LIST : request.getTaskType());
        task.setCronExpression(prepared.cronExpression());
        task.setScheduleEnabled(prepared.scheduleEnabled());
        task.setSessionProfileId(prepared.sessionProfileId());
        task.setProxyMode(prepared.proxyMode());
        task.setProxyId(prepared.proxy() == null ? request.getProxyId() : prepared.proxy().getId());
        task.setProxyName(prepared.proxy() == null ? null : prepared.proxy().getName());
        task.setProxySummary(prepared.proxy() == null ? null : prepared.proxy().getSummary());
        task.setRequestJson(prepared.requestJson());
        boolean enqueueAfterSave = false;
        if (task.getStatus() == CrawlerTask.Status.PENDING) {
            if (prepared.scheduleEnabled()) {
                task.setPhase("scheduled");
                task.setQueueToken(null);
            } else if (task.getQueueToken() == null || task.getQueueToken().isBlank()) {
                task.setPhase("queued");
                task.setQueueToken(newQueueToken());
                enqueueAfterSave = true;
            }
        }

        CrawlerTask saved = taskRepository.save(task);
        try {
            schedulerService.unscheduleTask(id);
            if (prepared.scheduleEnabled()) {
                schedulerService.scheduleTask(saved);
            }
        } catch (Exception e) {
            log.warn("更新任务后刷新定时调度失败: taskId={}, {}", saved.getId(), e.getMessage());
        }
        if (enqueueAfterSave) {
            enqueueAfterCommit(saved);
        }
        addLog(saved.getId(), "INFO", "updated", "任务配置已更新", request.getStartUrl());
        publish(saved);
        return saved;
    }

    @Transactional
    public CrawlerTask requestVerificationSkip(Long id) {
        CrawlerTask task = getTask(id);
        if (task.getStatus() == CrawlerTask.Status.SUCCESS || task.getStatus() == CrawlerTask.Status.FAILED) {
            throw new BusinessException("任务已结束，无法跳过验证");
        }
        if (task.getStatus() != CrawlerTask.Status.RUNNING
                || (!"verification_required".equals(task.getPhase())
                && !VERIFICATION_SKIP_REQUESTED_PHASE.equals(task.getPhase()))) {
            throw new BusinessException("任务当前不在等待验证状态");
        }
        task.setPhase(VERIFICATION_SKIP_REQUESTED_PHASE);
        task.setMessage("已请求 worker 跳过当前验证等待");
        CrawlerTask saved = taskRepository.save(task);
        addLog(id, "WARN", VERIFICATION_SKIP_REQUESTED_PHASE, "已请求跳过当前验证等待", task.getCurrentUrl());
        publish(saved);
        return saved;
    }

    @Transactional
    public CrawlerTask cancel(Long id) {
        CrawlerTask task = getTask(id);
        if (task.getStatus() == CrawlerTask.Status.SUCCESS || task.getStatus() == CrawlerTask.Status.FAILED) {
            throw new BusinessException("任务已结束，无法取消");
        }
        task.setStatus(CrawlerTask.Status.FAILED);
        task.setPhase("cancelled");
        task.setErrorMessage("任务已取消");
        task.setFinishedAt(LocalDateTime.now());
        CrawlerTask saved = taskRepository.save(task);
        addLog(id, "WARN", "cancelled", "任务已取消", task.getCurrentUrl());
        publish(saved);
        return saved;
    }

    @Transactional
    public CrawlerTask heartbeat(Long id, CrawlerTaskProgressRequest request) {
        CrawlerTask task = getTask(id);
        if (isCancelled(task)) {
            return task;
        }
        if (task.getStatus() == CrawlerTask.Status.PENDING) {
            task.setStatus(CrawlerTask.Status.RUNNING);
            task.setStartedAt(LocalDateTime.now());
        }
        if (request != null && request.getWorkerId() != null) {
            task.setWorkerId(request.getWorkerId());
        }
        CrawlerTask saved = taskRepository.save(task);
        publish(saved);
        return saved;
    }

    @Transactional
    public CrawlerTask progress(Long id, CrawlerTaskProgressRequest request) {
        CrawlerTask task = getTask(id);
        if (isCancelled(task)) {
            return task;
        }
        if (task.getStatus() == CrawlerTask.Status.PENDING) {
            task.setStatus(CrawlerTask.Status.RUNNING);
            task.setStartedAt(LocalDateTime.now());
        }
        if (request.getPhase() != null && !request.getPhase().isBlank()) {
            task.setPhase(request.getPhase());
        }
        if (request.getProgressPercent() != null) {
            task.setProgressPercent(Math.max(0, Math.min(100, request.getProgressPercent())));
        }
        if (request.getTotalCount() != null) {
            task.setTotalCount(Math.max(0, request.getTotalCount()));
        }
        if (request.getSuccessCount() != null) {
            task.setSuccessCount(Math.max(0, request.getSuccessCount()));
        }
        if (request.getFailedCount() != null) {
            task.setFailedCount(Math.max(0, request.getFailedCount()));
        }
        if (request.getRetryCount() != null) {
            task.setRetryCount(Math.max(0, request.getRetryCount()));
        }
        if (request.getCurrentUrl() != null) {
            task.setCurrentUrl(request.getCurrentUrl());
        }
        if (request.getWorkerId() != null) {
            task.setWorkerId(request.getWorkerId());
        }
        if (request.getMessage() != null) {
            task.setMessage(request.getMessage());
        }
        CrawlerTask saved = taskRepository.save(task);
        addLog(id, "INFO", task.getPhase(), request.getMessage() == null ? "任务进度更新" : request.getMessage(), task.getCurrentUrl());
        publish(saved);
        return saved;
    }

    @Transactional
    public CrawlerTask complete(Long id) {
        CrawlerTask task = getTask(id);
        if (isCancelled(task)) {
            return task;
        }
        task.setStatus(CrawlerTask.Status.SUCCESS);
        task.setPhase("completed");
        task.setProgressPercent(100);
        task.setFinishedAt(LocalDateTime.now());
        CrawlerTask saved = taskRepository.save(task);
        addLog(id, "INFO", "completed", "任务已完成", task.getCurrentUrl());
        publish(saved);
        return saved;
    }

    @Transactional
    public CrawlerTask fail(Long id, String message) {
        CrawlerTask task = getTask(id);
        if (isCancelled(task)) {
            return task;
        }
        task.setStatus(CrawlerTask.Status.FAILED);
        task.setPhase("failed");
        task.setErrorMessage(message);
        task.setFinishedAt(LocalDateTime.now());
        CrawlerTask saved = taskRepository.save(task);
        addLog(id, "ERROR", "failed", message == null ? "任务失败" : message, task.getCurrentUrl());
        publish(saved);
        return saved;
    }

    public List<CrawlerTaskLogEntry> getLogs(Long id) {
        return taskLogs.getOrDefault(id, List.of());
    }

    @Transactional
    public void deleteTask(Long id) {
        CrawlerTask task = getTask(id);
        try {
            schedulerService.unscheduleTask(id);
        } catch (Exception e) {
            log.warn("取消定时调度失败: taskId={}, {}", id, e.getMessage());
        }
        taskRepository.delete(task);
        taskLogs.remove(id);
        queueService.deleteCheckpoint(id);
        cleanupBrowserInstance(task);
        log.info("已删除爬虫任务: id={}", id);
    }

    public CrawlerTask getTask(Long id) {
        return taskRepository.findById(id).orElseThrow(() -> new BusinessException("任务不存在: " + id));
    }

    private void validateRequest(String siteCode, CrawlerTaskCreateRequest request) {
        if ("sis001".equals(siteCode) && request.getFilters() != null) {
            Object forums = request.getFilters().get("forumIds");
            if (forums instanceof List<?> forumList) {
                for (Object forum : forumList) {
                    String fid = String.valueOf(forum);
                    if (!ALLOWED_SIS_FORUM_IDS.contains(fid)) {
                        throw new BusinessException("SIS001仅允许版块: 322, 383, 334");
                    }
                }
            }
        }
    }

    private PreparedTaskRequest prepareRequest(CrawlerTaskCreateRequest request) {
        String siteCode = normalizeSiteCode(request.getSiteCode());
        CrawlerSite site = siteRepository.findById(siteCode)
                .orElseThrow(() -> new BusinessException("站点不存在: " + siteCode));
        if (!Boolean.TRUE.equals(site.getEnabled())) {
            throw new BusinessException("站点已禁用: " + siteCode);
        }
        validateRequest(siteCode, request);

        boolean scheduleEnabled = Boolean.TRUE.equals(request.getScheduleEnabled());
        String cronExpression = normalizeCronExpression(request.getCronExpression(), scheduleEnabled);
        CrawlerTask.ProxyMode proxyMode = normalizeProxyMode(request.getProxyMode());
        CrawlerProxyResolver.ResolvedProxy proxy = proxyResolver.resolveForCreate(siteCode, proxyMode, request.getProxyId());
        String sessionProfileId = resolveSessionProfileId(siteCode, request);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("site", siteCode);
        payload.put("taskType", request.getTaskType() == null ? "crawl_list" : request.getTaskType().name().toLowerCase());
        payload.put("scope", Map.of(
                "startUrl", request.getStartUrl() == null ? site.getBaseUrl() : request.getStartUrl(),
                "maxPages", normalizeMaxPages(request.getMaxPages()),
                "filters", request.getFilters() == null ? Map.of() : request.getFilters()
        ));
        Map<String, Object> options = new LinkedHashMap<>(request.getOptions() == null ? Map.of() : request.getOptions());
        options.put("sessionProfileId", sessionProfileId);
        options.put("browserProfileId", sessionProfileId);
        options.put("proxyMode", proxyMode.name());
        if (request.getProxyId() != null) {
            options.put("proxyId", request.getProxyId());
        }
        payload.put("options", options);

        return new PreparedTaskRequest(
                siteCode,
                scheduleEnabled,
                cronExpression,
                proxyMode,
                proxy,
                sessionProfileId,
                toJson(payload));
    }

    private String normalizeCronExpression(String cronExpression, boolean scheduleEnabled) {
        if (!scheduleEnabled) {
            return null;
        }
        String normalized = cronExpression == null ? "" : cronExpression.trim();
        if (normalized.isBlank()) {
            throw new BusinessException("启用定时任务时必须填写Cron表达式");
        }
        if (!CronExpression.isValidExpression(normalized)) {
            throw new BusinessException("Cron表达式不合法: " + normalized);
        }
        return normalized;
    }

    private String normalizeSiteCode(String siteCode) {
        return siteCode == null ? "" : siteCode.trim().toLowerCase();
    }

    private int normalizeMaxPages(Integer maxPages) {
        return maxPages == null ? 1 : Math.max(0, maxPages);
    }

    private String newQueueToken() {
        return UUID.randomUUID().toString();
    }

    private CrawlerTask.ProxyMode normalizeProxyMode(String value) {
        if (value == null || value.isBlank()) {
            return CrawlerTask.ProxyMode.SITE_DEFAULT;
        }
        try {
            return CrawlerTask.ProxyMode.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BusinessException("代理模式不合法: " + value);
        }
    }

    private String resolveSessionProfileId(String siteCode, CrawlerTaskCreateRequest request) {
        if (request.getSessionProfileId() != null && !request.getSessionProfileId().isBlank()) {
            return request.getSessionProfileId().trim();
        }
        Map<String, Object> options = request.getOptions();
        if (options != null) {
            Object sessionProfileId = options.get("sessionProfileId");
            if (sessionProfileId != null && !String.valueOf(sessionProfileId).isBlank()) {
                return String.valueOf(sessionProfileId).trim();
            }
            Object browserProfileId = options.get("browserProfileId");
            if (browserProfileId != null && !String.valueOf(browserProfileId).isBlank()) {
                return String.valueOf(browserProfileId).trim();
            }
        }
        return siteCode + "-main";
    }

    private void cleanupBrowserInstance(CrawlerTask task) {
        runtimeConfigService.markDeleting(task.getId());
        String profileName = task.getBrowserInstanceName();
        if (profileName == null || profileName.isBlank()) {
            profileName = "crawler-" + task.getSiteCode() + "-task-" + task.getId();
        }
        try {
            browserManagerClient.deleteProfileByName(profileName);
            runtimeConfigService.markDeleted(task.getId());
        } catch (Exception e) {
            runtimeConfigService.markCleanupFailed(task.getId(), e.getMessage());
            log.warn("删除任务对应CloakBrowser profile失败: taskId={}, profile={}, {}", task.getId(), profileName, e.getMessage());
        }
    }

    private void enqueueAfterCommit(CrawlerTask task) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    queueService.enqueue(task);
                }
            });
            return;
        }
        queueService.enqueue(task);
    }

    private boolean isCancelled(CrawlerTask task) {
        return task.getStatus() == CrawlerTask.Status.FAILED && "cancelled".equals(task.getPhase());
    }

    private String toJson(Object payload) {
        try {
            return crawlerObjectMapper.writeValueAsString(payload);
        } catch (Exception e) {
            throw new BusinessException("任务参数序列化失败: " + e.getMessage());
        }
    }

    private void addLog(Long taskId, String level, String phase, String message, String currentUrl) {
        List<CrawlerTaskLogEntry> logs = taskLogs.computeIfAbsent(taskId, ignored -> new ArrayList<>());
        if (logs.size() >= 200) {
            logs.remove(0);
        }
        logs.add(CrawlerTaskLogEntry.builder()
                .time(LocalDateTime.now())
                .level(level)
                .phase(phase)
                .message(message)
                .currentUrl(currentUrl)
                .build());
    }

    private void publish(CrawlerTask task) {
        messagingTemplate.convertAndSend("/topic/crawler-progress/" + task.getId(), task);
        messagingTemplate.convertAndSend("/topic/crawler-overview", task);
    }

    private record PreparedTaskRequest(
            String siteCode,
            boolean scheduleEnabled,
            String cronExpression,
            CrawlerTask.ProxyMode proxyMode,
            CrawlerProxyResolver.ResolvedProxy proxy,
            String sessionProfileId,
            String requestJson) {
    }
}
