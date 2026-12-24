package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.synccloud.filesync.dto.CrawlerPauseRequest;
import com.synccloud.filesync.dto.CrawlerTaskCreateRequest;
import com.synccloud.filesync.dto.CrawlerTaskLogEntry;
import com.synccloud.filesync.dto.CrawlerTaskProgressRequest;
import com.synccloud.filesync.entity.CrawlerBrowserInstance;
import com.synccloud.filesync.entity.CrawlerSite;
import com.synccloud.filesync.entity.CrawlerSiteAccount;
import com.synccloud.filesync.entity.CrawlerSiteDomain;
import com.synccloud.filesync.entity.CrawlerTask;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.CrawlerBrowserInstanceRepository;
import com.synccloud.filesync.repository.CrawlerSiteAccountRepository;
import com.synccloud.filesync.repository.CrawlerSiteDomainRepository;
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
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
@Service
@RequiredArgsConstructor
public class CrawlerTaskService {
    private static final List<String> ALLOWED_SIS_FORUM_IDS = List.of("322", "383", "334");
    private static final String VERIFICATION_SKIP_REQUESTED_PHASE = "verification_skip_requested";
    /** 每日章节额度用尽导致的暂停（次日 00:05 自动恢复）。 */
    public static final String PAUSE_REASON_DAILY_QUOTA = "DAILY_QUOTA_EXHAUSTED";

    /** 外网连通性检测失败导致的暂停（网络恢复后由 CrawlerNetworkResumeScheduler 自动恢复）。 */
    public static final String PAUSE_REASON_NETWORK_OFFLINE = "NETWORK_OFFLINE";
    /** CloakBrowser profile 名缓存：任务列表/详情展示用，避免每次翻页都打 Manager。 */
    private static final long BROWSER_PROFILE_CACHE_MS = 30_000L;
    /** 漫画 ID 解析：/comic/{id} 与 /comic/intro.htm?id={id} 两种站点写法。 */
    private static final Pattern COMIC_PATH_ID = Pattern.compile("/comic/(\\d+)");
    private static final Pattern COMIC_QUERY_ID = Pattern.compile("[?&]id=(\\d+)", Pattern.CASE_INSENSITIVE);

    private final CrawlerTaskRepository taskRepository;
    private final CrawlerSiteRepository siteRepository;
    private final CrawlerSiteDomainRepository siteDomainRepository;
    private final CrawlerSiteAccountRepository siteAccountRepository;
    private final CrawlerBrowserInstanceRepository browserInstanceRepository;
    private final CrawlerQueueService queueService;
    private final CrawlerSchedulerService schedulerService;
    private final ObjectMapper crawlerObjectMapper;
    private final SimpMessagingTemplate messagingTemplate;
    private final CrawlerProxyResolver proxyResolver;
    private final CrawlerRuntimeConfigService runtimeConfigService;
    private final CrawlerBrowserManagerClient browserManagerClient;
    /** 外网连通性：离线时不投递任务，直接以 NETWORK_OFFLINE 暂停。 */
    private final NetworkStatusService networkStatusService;
    private final ConcurrentHashMap<Long, List<CrawlerTaskLogEntry>> taskLogs = new ConcurrentHashMap<>();
    private volatile Map<String, String> browserProfileNameCache = Map.of();
    private volatile long browserProfileNameCacheAt = 0L;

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
                .proxyId(prepared.proxy() == null ? null : prepared.proxy().getId())
                .proxyName(prepared.proxy() == null ? null : prepared.proxy().getName())
                .proxySummary(prepared.proxy() == null ? null : prepared.proxy().getSummary())
                .proxySource(prepared.proxySource().name())
                .queueToken(prepared.scheduleEnabled() ? null : newQueueToken())
                .requestJson(prepared.requestJson())
                .contentType(normalizeContentType(request.getContentType()))
                .taskSource(normalizeTaskSource(request.getTaskSource()))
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
        Page<CrawlerTask> result = taskRepository.search(normalizedSite, taskStatus,
                PageRequest.of(Math.max(0, page), Math.max(1, size)));
        enrichBrowserView(result.getContent());
        return result;
    }

    /**
     * 手动启动任务：定时任务（cron）平时要等到下一个触发点，这里允许立即投递一次。
     * 正在运行的任务不能重复启动；定时任务的 cron 保留，下一次仍按计划触发。
     */
    @Transactional
    public CrawlerTask runNow(Long id) {
        CrawlerTask task = getTask(id);
        if (task.getStatus() == CrawlerTask.Status.RUNNING) {
            throw new BusinessException("任务正在运行，无需手动启动");
        }
        task.setStatus(CrawlerTask.Status.PENDING);
        task.setPhase("queued");
        task.setProgressPercent(0);
        task.setErrorMessage(null);
        task.setFinishedAt(null);
        task.setCurrentArticleTitle(null);
        task.setCurrentArticleChapterNo(0);
        task.setCurrentArticleChapterTitle(null);
        task.setCurrentArticleChapterTotal(0);
        task.setCurrentArticleChapterSaved(0);
        task.setSavedChapterCount(0);
        task.setEstimatedRemainingSeconds(null);
        task.setChapterRatePerMinute(null);
        task.setQueueToken(newQueueToken());
        clearPauseFields(task);
        CrawlerTask saved = taskRepository.save(task);
        addLog(id, "INFO", "queued", "任务已手动启动", task.getCurrentUrl());
        enqueueAfterCommit(saved);
        publish(saved);
        recomputeNextRun(saved);
        return saved;
    }

    private java.time.LocalDateTime cronNextTime(String cron) {
        try {
            org.quartz.CronExpression expression = new org.quartz.CronExpression(cron);
            java.util.Date next = expression.getNextValidTimeAfter(new java.util.Date());
            return next == null ? null : java.time.LocalDateTime.ofInstant(next.toInstant(), java.time.ZoneId.systemDefault());
        } catch (Exception e) {
            return null;
        }
    }
    private void recomputeNextRun(CrawlerTask task) {
        if (task.getCronExpression() == null || task.getCronExpression().isBlank()) {
            return;
        }
        try {
            task.setNextRunTime(cronNextTime(task.getCronExpression()));
            taskRepository.save(task);
        } catch (Exception e) {
            log.debug("重算下次运行时间失败: taskId={}", task.getId(), e);
        }
    }

    @Transactional
    public CrawlerTask pause(Long id, CrawlerPauseRequest request) {
        CrawlerTask task = lockTask(id);
        if (task.getStatus() == CrawlerTask.Status.PAUSED) {
            return task;
        }
        if (task.getStatus() != CrawlerTask.Status.RUNNING
                && task.getStatus() != CrawlerTask.Status.PENDING) {
            throw new BusinessException("只有运行中或排队中的任务可以暂停");
        }
        String reason = request == null || request.getReason() == null || request.getReason().isBlank()
                ? "MANUAL" : request.getReason().trim().toUpperCase();
        String message = request == null ? null : request.getMessage();
        task.setStatus(CrawlerTask.Status.PAUSED);
        task.setPhase("paused");
        task.setPauseReason(reason);
        task.setPausedAt(LocalDateTime.now());
        task.setMessage(message);
        task.setErrorMessage(message);
        CrawlerTask saved = taskRepository.save(task);
        addLog(id, "WARN", "paused", message == null ? "任务已暂停: " + reason : message, task.getCurrentUrl());
        publish(saved);
        return saved;
    }

    @Transactional
    public CrawlerTask resume(Long id) {
        CrawlerTask task = getTask(id);
        if (task.getStatus() != CrawlerTask.Status.PAUSED) {
            throw new BusinessException("只有已暂停任务可以恢复");
        }
        boolean quotaResume = PAUSE_REASON_DAILY_QUOTA.equals(task.getPauseReason())
                && "uaa".equalsIgnoreCase(task.getSiteCode()) && !"comic".equalsIgnoreCase(task.getContentType());
        task.setStatus(CrawlerTask.Status.PENDING);
        task.setPhase("queued");
        task.setQueueToken(newQueueToken());
        task.setErrorMessage(null);
        task.setMessage(null);
        task.setFinishedAt(null);
        clearPauseFields(task);
        CrawlerTask saved = taskRepository.save(task);
        addLog(id, "INFO", "queued", "任务已恢复", task.getCurrentUrl());
        enqueueAfterCommit(saved, quotaResume);
        publish(saved);
        return saved;
    }

    private void clearPauseFields(CrawlerTask task) {
        task.setPauseReason(null);
        task.setPausedAt(null);
    }

    @Transactional
    public CrawlerTask retry(Long id) {
        CrawlerTask task = getTask(id);
        if (task.getStatus() != CrawlerTask.Status.FAILED) {
            throw new BusinessException("只有失败任务可以重试");
        }
        // 重跑按站点当前代理重新解析（SITE_DEFAULT）；SELECTED 的代理被删除时立刻报错，不静默直连（§A4.4）。
        proxyResolver.resolveForRuntime(task);
        task.setStatus(CrawlerTask.Status.PENDING);
        task.setPhase("queued");
        task.setProgressPercent(0);
        task.setErrorMessage(null);
        task.setFinishedAt(null);
        task.setCurrentArticleTitle(null);
        task.setCurrentArticleChapterNo(0);
        task.setCurrentArticleChapterTitle(null);
        task.setCurrentArticleChapterTotal(0);
        task.setCurrentArticleChapterSaved(0);
        task.setSavedChapterCount(0);
        task.setEstimatedRemainingSeconds(null);
        task.setChapterRatePerMinute(null);
        task.setRetryCount(task.getRetryCount() == null ? 1 : task.getRetryCount() + 1);
        task.setQueueToken(newQueueToken());
        clearPauseFields(task);
        CrawlerTask saved = taskRepository.save(task);
        addLog(id, "INFO", "queued", "任务已重新投递", task.getCurrentUrl());
        // 上一次运行可能是在 worker 重启/取消后中断的，锁要等 TTL 才释放；这里主动清掉，
        // 新一次消费才能立刻拿到锁（否则会一直 “task lock held, leave message pending”）。
        queueService.releaseTaskLock(id);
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
        task.setProxyId(prepared.proxy() == null ? null : prepared.proxy().getId());
        task.setProxyName(prepared.proxy() == null ? null : prepared.proxy().getName());
        task.setProxySummary(prepared.proxy() == null ? null : prepared.proxy().getSummary());
        task.setProxySource(prepared.proxySource().name());
        task.setContentType(normalizeContentType(request.getContentType()));
        if (request.getTaskSource() != null) {
            task.setTaskSource(normalizeTaskSource(request.getTaskSource()));
        }
        // 任务配置变更后旧的 worker 回报结果作废，避免详情页把上一轮的代理当成当前生效代理。
        task.setEffectiveProxySource(null);
        task.setEffectiveProxySummary(null);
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
        CrawlerTask task = lockTask(id);
        if (isCancelled(task) || task.getStatus() == CrawlerTask.Status.SUCCESS || task.getStatus() == CrawlerTask.Status.FAILED) {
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
        CrawlerTask task = lockTask(id);
        if (isCancelled(task)) return task;
        if (task.getStatus() == CrawlerTask.Status.SUCCESS || task.getStatus() == CrawlerTask.Status.FAILED) {
            throw new BusinessException("任务已结束，无法取消");
        }
        task.setStatus(CrawlerTask.Status.CANCELLED);
        task.setPhase("cancelled");
        task.setMessage("任务已取消");
        task.setErrorMessage(null);
        task.setEstimatedRemainingSeconds(null);
        task.setChapterRatePerMinute(null);
        clearPauseFields(task);
        task.setFinishedAt(LocalDateTime.now());
        CrawlerTask saved = taskRepository.save(task);
        addLog(id, "INFO", "cancelled", "任务已取消", task.getCurrentUrl());
        // worker 可能已被杀掉/重建：主动释放任务锁，避免重新入队后干等 TTL（默认 5 分钟）
        queueService.releaseTaskLock(id);
        publish(saved);
        return saved;
    }

    @Transactional
    public CrawlerTask heartbeat(Long id, CrawlerTaskProgressRequest request) {
        CrawlerTask task = lockTask(id);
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
        CrawlerTask task = lockTask(id);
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
        if (request.getCurrentArticleTitle() != null) {
            task.setCurrentArticleTitle(request.getCurrentArticleTitle());
        }
        if (request.getCurrentArticleChapterNo() != null) {
            task.setCurrentArticleChapterNo(Math.max(0, request.getCurrentArticleChapterNo()));
        }
        if (request.getCurrentArticleChapterTitle() != null) {
            task.setCurrentArticleChapterTitle(request.getCurrentArticleChapterTitle());
        }
        if (request.getCurrentArticleChapterTotal() != null) {
            task.setCurrentArticleChapterTotal(Math.max(0, request.getCurrentArticleChapterTotal()));
        }
        if (request.getCurrentArticleChapterSaved() != null) {
            task.setCurrentArticleChapterSaved(Math.max(0, request.getCurrentArticleChapterSaved()));
        }
        if (request.getSavedChapterCount() != null) {
            task.setSavedChapterCount(Math.max(0, request.getSavedChapterCount()));
        }
        if (request.getInsertedChapterCount() != null) {
            task.setInsertedChapterCount(Math.max(0, request.getInsertedChapterCount()));
        }
        if (request.getEstimatedRemainingSeconds() != null) {
            task.setEstimatedRemainingSeconds(Math.max(0, request.getEstimatedRemainingSeconds()));
        }
        if (request.getChapterRatePerMinute() != null) {
            task.setChapterRatePerMinute(Math.max(0, request.getChapterRatePerMinute()));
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
        CrawlerTask task = lockTask(id);
        if (isCancelled(task)) {
            return task;
        }
        task.setStatus(CrawlerTask.Status.SUCCESS);
        task.setPhase("completed");
        task.setProgressPercent(100);
        task.setEstimatedRemainingSeconds(0);
        task.setFinishedAt(LocalDateTime.now());
        CrawlerTask saved = taskRepository.save(task);
        addLog(id, "INFO", "completed", "任务已完成", task.getCurrentUrl());
        publish(saved);
        // 只有「追更」创建的任务在成功后自动删除（避免追更任务刷屏）；
        // 手动创建/定时循环任务一律保留，方便回看历史与继续调度。
        // 失败/暂停的任务保留，便于处理错误后重试；重试成功同样会被这里删掉。
        boolean followTask = "FOLLOW".equalsIgnoreCase(task.getTaskSource());
        if (followTask && !Boolean.TRUE.equals(task.getScheduleEnabled())) {
            try {
                deleteTask(id);
                log.info("追更任务已完成，已自动删除: id={}", id);
            } catch (Exception e) {
                log.warn("追更任务完成后自动删除失败: id={}, {}", id, e.getMessage());
            }
        }
        return saved;
    }

    @Transactional
    public CrawlerTask fail(Long id, String message) {
        CrawlerTask task = lockTask(id);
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
        CrawlerTask task = taskRepository.findById(id)
                .orElseThrow(() -> new BusinessException("任务不存在: " + id));
        enrichBrowserView(List.of(task));
        return task;
    }

    /**
     * 补齐任务的「浏览器」展示字段：
     * - browserMode：实际抓取模式（App 接口 / HTTP 直连 / CloakBrowser）；
     * - browserProfileName：只在任务真正开过浏览器时才有值，避免把创建任务时
     *   占位用的 crawler-&lt;site&gt;-task-&lt;id&gt;（browserInstanceStatus=CREATED）当成浏览器。
     */
    private void enrichBrowserView(List<CrawlerTask> tasks) {
        if (tasks == null || tasks.isEmpty()) {
            return;
        }
        Map<String, CrawlerSite> siteCache = new java.util.HashMap<>();
        Map<String, String> profileNames = null;
        for (CrawlerTask task : tasks) {
            String status = task.getBrowserInstanceStatus();
            boolean opened = status != null && !status.isBlank() && !"CREATED".equalsIgnoreCase(status);
            // 真正开过浏览器的任务，模式直接是 CloakBrowser；否则按当前站点参数推断
            task.setBrowserMode(opened ? "CloakBrowser" : resolveIdleBrowserMode(task, siteCache));
            if (!opened) {
                task.setBrowserProfileName(null);
                continue;
            }
            if (profileNames == null) {
                profileNames = browserProfileNames();
            }
            String profileId = browserInstanceRepository.findByTaskId(task.getId())
                    .map(CrawlerBrowserInstance::getManagerProfileId)
                    .orElse(null);
            String name = profileId == null ? null : profileNames.get(profileId);
            task.setBrowserProfileName(name != null && !name.isBlank() ? name : task.getBrowserInstanceName());
        }
    }

    private String resolveIdleBrowserMode(CrawlerTask task, Map<String, CrawlerSite> siteCache) {
        if ("READER_CACHE".equals(task.getTaskSource())) return "Reader 引擎";
        CrawlerSite site = siteCache.computeIfAbsent(task.getSiteCode(),
                code -> siteRepository.findById(code).orElse(null));
        String adapter = site == null ? "" : String.valueOf(site.getAdapter());
        // UAA 恒走 App API：展示为 "UAA App API"，不再出现误导性的 "CloakBrowser"（NFR-8 / D9 A4）
        if ("uaa".equalsIgnoreCase(adapter) || "UAA_API".equalsIgnoreCase(task.getTaskSource())
                || uaaApiOnly(task)) {
            return "UAA App API";
        }
        if ("sis001".equalsIgnoreCase(adapter) && !siteUsesBrowser(site)) {
            return "HTTP 直连（无浏览器）";
        }
        return "CloakBrowser";
    }

    private boolean isUaaApiSite(CrawlerSite site) {
        return site != null && "uaa".equalsIgnoreCase(String.valueOf(site.getAdapter()));
    }

    /** 任务 options 里的 uaaApiOnly 标记（UAA App API 通道）。 */
    private boolean uaaApiOnly(CrawlerTask task) {
        if (task.getRequestJson() == null || task.getRequestJson().isBlank()) {
            return false;
        }
        try {
            JsonNode options = crawlerObjectMapper.readTree(task.getRequestJson()).path("options");
            return options.path("uaaApiOnly").asBoolean(false);
        } catch (Exception e) {
            return false;
        }
    }

    private static String normalizeContentType(String value) {
        if (value == null || value.isBlank()) {
            return "novel";
        }
        String normalized = value.trim().toLowerCase();
        return "comic".equals(normalized) ? "comic" : "novel";
    }

    /** 漫画 ID：支持 /comic/{id}、/comic/intro.htm?id={id} 与纯数字三种写法。 */
    private static String extractComicId(String startUrl) {
        if (startUrl == null || startUrl.isBlank()) {
            return null;
        }
        String value = startUrl.trim();
        Matcher matcher = COMIC_PATH_ID.matcher(value);
        if (matcher.find()) {
            return matcher.group(1);
        }
        matcher = COMIC_QUERY_ID.matcher(value);
        if (matcher.find()) {
            return matcher.group(1);
        }
        return value.matches("\\d+") ? value : null;
    }

    private static String normalizeTaskSource(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.trim().toUpperCase();
        return switch (normalized) {
            case "UAA_API", "MANUAL", "FOLLOW", "SCHEDULE", "READER_CACHE" -> normalized;
            default -> null;
        };
    }

    private boolean siteUsesBrowser(CrawlerSite site) {
        if (site == null || site.getOptions() == null || site.getOptions().isBlank()) {
            return false;
        }
        try {
            Map<?, ?> options = crawlerObjectMapper.readValue(site.getOptions(), Map.class);
            Object useBrowser = options.get("useBrowser");
            return Boolean.TRUE.equals(useBrowser) || "true".equalsIgnoreCase(String.valueOf(useBrowser));
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 把站点参数 detailCommentPageLimit 写进任务 options 作为快照。
     *
     * <p>优先级与 worker 一致：任务已显式给出的值保持不动，缺失时才继承站点参数；
     * 站点没配就什么都不写，由 worker 落到默认值。这里不写死默认值，
     * 避免前端/后端与 worker 两处默认值漂移。
     */
    private void inheritSiteDetailCommentPageLimit(CrawlerSite site, Map<String, Object> options) {
        if (site == null || options.containsKey("detailCommentPageLimit")) {
            return;
        }
        if (site.getOptions() == null || site.getOptions().isBlank()) {
            return;
        }
        try {
            Map<?, ?> siteOptions = crawlerObjectMapper.readValue(site.getOptions(), Map.class);
            Object value = siteOptions.get("detailCommentPageLimit");
            Integer limit = nonNegativeInt(value);
            if (limit != null) {
                options.put("detailCommentPageLimit", limit);
            }
        } catch (Exception e) {
            log.debug("读取站点 detailCommentPageLimit 失败，按 worker 默认值处理: site={} err={}",
                    site.getCode(), e.getMessage());
        }
    }

    /**
     * 章节最少字数：任务显式值优先，缺失时继承站点参数（前端「站点设置 → 站点参数」可改）。
     * 0 表示不过滤，因此不能把 0 当作「没配」；上限 100000 防手滑。
     */
    private void inheritSiteMinChapterWords(CrawlerSite site, Map<String, Object> options) {
        if (site == null || options.containsKey("minChapterWords")) {
            return;
        }
        if (site.getOptions() == null || site.getOptions().isBlank()) {
            return;
        }
        try {
            Map<?, ?> siteOptions = crawlerObjectMapper.readValue(site.getOptions(), Map.class);
            Integer value = nonNegativeInt(siteOptions.get("minChapterWords"));
            if (value != null && value <= 100_000) {
                options.put("minChapterWords", value);
            }
        } catch (Exception e) {
            log.debug("读取站点 minChapterWords 失败，按 worker 默认值处理: site={} err={}",
                    site.getCode(), e.getMessage());
        }
    }

    /** 只接受合法的非负整数（数字或纯数字字符串），其余返回 null 交回调用方。 */
    private Integer nonNegativeInt(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            double raw = number.doubleValue();
            if (raw >= 0 && raw == Math.rint(raw) && raw <= Integer.MAX_VALUE) {
                return (int) raw;
            }
            return null;
        }
        String text = String.valueOf(value).trim();
        if (text.isEmpty()) {
            return null;
        }
        try {
            int parsed = Integer.parseInt(text);
            return parsed >= 0 ? parsed : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private Map<String, String> browserProfileNames() {
        long now = System.currentTimeMillis();
        if (now - browserProfileNameCacheAt < BROWSER_PROFILE_CACHE_MS && !browserProfileNameCache.isEmpty()) {
            return browserProfileNameCache;
        }
        try {
            Map<String, String> names = new java.util.HashMap<>();
            for (Map<String, Object> profile : browserManagerClient.listProfiles()) {
                Object id = profile.get("id");
                Object name = profile.get("name");
                if (id != null && name != null) {
                    names.put(String.valueOf(id), String.valueOf(name));
                }
            }
            browserProfileNameCache = names;
            browserProfileNameCacheAt = now;
        } catch (Exception e) {
            log.debug("读取 CloakBrowser profile 列表失败，浏览器名回退为本地实例名: {}", e.getMessage());
        }
        return browserProfileNameCache;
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
        boolean readerCache = "rule".equals(siteCode) && "READER_CACHE".equals(request.getTaskSource());
        CrawlerSite site = siteRepository.findByCodeAndDeletedAtIsNull(siteCode)
                .orElseGet(() -> {
                    if (!readerCache) throw new BusinessException("站点不存在: " + siteCode);
                    // rule 是阅读引擎的逻辑站点，未配置站点时与在线阅读一致，走直连。
                    return CrawlerSite.builder().code("rule").adapter("rule").enabled(true).build();
                });
        if (!Boolean.TRUE.equals(site.getEnabled())) {
            throw new BusinessException("站点已禁用: " + siteCode);
        }
        validateRequest(siteCode, request);

        boolean scheduleEnabled = Boolean.TRUE.equals(request.getScheduleEnabled());
        String cronExpression = normalizeCronExpression(request.getCronExpression(), scheduleEnabled);
        CrawlerTask.ProxyMode proxyMode = normalizeProxyMode(request.getProxyMode());
        CrawlerProxyResolver.ResolvedProxy proxy = proxyResolver.resolveForCreate(site, proxyMode, request.getProxyId());
        CrawlerProxyResolver.ProxySource proxySource = proxyResolver.resolveSource(proxyMode, proxy);
        if (proxySource == null) {
            proxySource = CrawlerProxyResolver.ProxySource.DIRECT;
        }
        String sessionProfileId = resolveSessionProfileId(site, request);

        // UAA 走 App API 的任务（重爬 / 追更 / 漫画 / 手动整本重抓）不注入任何浏览器 Profile 参数：
        // 注入会让 worker 走 CloakBrowser 渲染，与「UAA 恒走 App API」的既定口径冲突（D9 / NFR-8）。
        boolean uaaApiOnly = isUaaApiSite(site)
                || (request.getOptions() != null && Boolean.TRUE.equals(request.getOptions().get("uaaApiOnly")));
        if (uaaApiOnly) {
            sessionProfileId = null;
        }

        Map<String, Object> options = new LinkedHashMap<>(request.getOptions() == null ? Map.of() : request.getOptions());
        // 采集作品的黑/白名单统一在「设置 → 采集黑白名单」全局维护（crawler_filters / scope=CRAWL），
        // 任务 options 不再携带 skipSourceIds。旧前端/旧调用方仍可能传该字段，这里直接丢弃，
        // 避免出现「页面上一份、全局一份」的双真相（存量任务里已有的旧值仍由 worker 兼容生效）。
        options.remove("skipSourceIds");
        if (uaaApiOnly) {
            options.remove("sessionProfileId");
            options.remove("browserProfileId");
            options.put("uaaApiOnly", true);
        } else {
            options.put("sessionProfileId", sessionProfileId);
            options.put("browserProfileId", sessionProfileId);
        }
        options.put("proxyMode", proxyMode.name());
        options.put("proxySource", proxySource.name());
        // request_json 只放非敏感信息：代理密码只通过内部 runtime-config 下发。
        if (proxy != null) {
            options.put("proxyId", proxy.getId());
            options.put("proxyName", proxy.getName());
            options.put("proxySummary", proxy.getSummary());
        } else {
            options.remove("proxyId");
            options.remove("proxyName");
            options.remove("proxySummary");
        }
        // SIS001 详情页「纯评论页提前收工」阈值：任务级覆盖 > 站点参数 > worker 默认。
        // 把站点值快照进任务 options，任务详情里能直接看到本次实际生效的阈值。
        inheritSiteDetailCommentPageLimit(site, options);
        inheritSiteMinChapterWords(site, options);
        validateSiteTask(site, options);

        String startUrl = request.getStartUrl() == null || request.getStartUrl().isBlank()
                ? defaultStartUrl(site) : request.getStartUrl().trim();
        String contentType = normalizeContentType(request.getContentType());
        String taskType = request.getTaskType() == null ? "crawl_list" : request.getTaskType().name().toLowerCase();
        // 漫画复用小说的任务语义：列表采集 = 翻「页数上限」页漫画列表，详情采集 = 指定作品、话数全量。
        // worker 靠 contentType / comicId 判定漫画，不能只依赖 URL 形态——站点给的是 /comic/intro.htm?id=xxx。
        boolean comic = "comic".equals(contentType);
        if (comic) {
            options.put("contentType", "comic");
            String comicId = extractComicId(startUrl);
            if (comicId == null && options.get("comicId") != null) {
                comicId = String.valueOf(options.get("comicId")).trim();
            }
            if (comicId == null || comicId.isBlank()) {
                // 只有详情采集需要作品定位；列表采集由接口返回作品，不需要起始地址。
                if ("crawl_detail".equals(taskType)) {
                    throw new BusinessException("漫画详情采集需要填写作品链接或 comicId"
                            + "（如 https://www.uaa.com/comic/intro.htm?id=1126286141063041024，也可只填 ID）；"
                            + "想按列表翻页采集请把任务类型改为「列表采集」");
                }
            } else {
                options.put("comicId", comicId);
            }
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("site", siteCode);
        payload.put("adapter", readerCache ? "rule" : site.getAdapter());
        payload.put("contentType", contentType);
        payload.put("taskType", taskType);
        payload.put("scope", Map.of(
                "startUrl", startUrl,
                "maxPages", normalizeMaxPages(request.getMaxPages()),
                "filters", request.getFilters() == null ? Map.of() : request.getFilters()
        ));
        payload.put("options", options);

        return new PreparedTaskRequest(
                siteCode,
                scheduleEnabled,
                cronExpression,
                proxyMode,
                proxy,
                proxySource,
                sessionProfileId,
                toJson(payload));
    }

    private String defaultStartUrl(CrawlerSite site) {
        List<CrawlerSiteDomain> webDomains = siteDomainRepository
                .findBySiteCodeAndPurposeAndEnabledTrueOrderByKindAscPriorityAscIdAsc(
                        site.getCode(), CrawlerSiteDomain.Purpose.WEB);
        return webDomains.stream()
                .sorted((a, b) -> {
                    int kindA = a.getKind() == CrawlerSiteDomain.Kind.PRIMARY ? 0 : 1;
                    int kindB = b.getKind() == CrawlerSiteDomain.Kind.PRIMARY ? 0 : 1;
                    if (kindA != kindB) {
                        return Integer.compare(kindA, kindB);
                    }
                    return Integer.compare(a.getPriority() == null ? 100 : a.getPriority(),
                            b.getPriority() == null ? 100 : b.getPriority());
                })
                .map(CrawlerSiteDomain::getUrl)
                .findFirst()
                .orElse(site.getBaseUrl());
    }

    private void validateSiteTask(CrawlerSite site, Map<String, Object> options) {
        if ("uaa".equals(site.getAdapter())) {
            if (siteDomainRepository.findBySiteCodeAndPurposeAndEnabledTrueOrderByKindAscPriorityAscIdAsc(
                    site.getCode(), CrawlerSiteDomain.Purpose.API).isEmpty()) {
                throw new BusinessException("UAA 站点至少需要一个启用的 API 域名");
            }
            // 需求 3.1（2026-12-01）：任务上不再有「会员采集开关」。单一任务由免费账户池与会员账户池
            // 同时支撑：免费章用免费账户取、会员章用会员账户取。这里只做能力提示，不拦截创建：
            //   - 没有任何可用账户 → 任务一定采不到东西，直接拒绝并说明；
            //   - 没有会员账户 → 只采免费章节（允许创建，创建时把范围说明写进日志）。
            List<CrawlerSiteAccount> accounts = siteAccountRepository
                    .findBySiteCodeOrderByPriorityAscIdAsc(site.getCode()).stream()
                    .filter(account -> account.getStatus() == CrawlerSiteAccount.Status.ACTIVE)
                    .toList();
            if (accounts.isEmpty()) {
                throw new BusinessException("UAA 站点没有可用账户（免费账户与会员账户都没有），请先在站点设置中配置账户");
            }
            long memberCount = accounts.stream()
                    .filter(CrawlerSiteAccountService::isMemberAccount)
                    .count();
            if (memberCount == 0) {
                log.info("UAA 站点没有会员账户，任务只采集免费章节: site={}", site.getCode());
            }
            // 旧任务快照里的 uaaMemberChapters 已无意义，清掉避免误导（任务详情会显示为采集范围）。
            options.remove("uaaMemberChapters");
        }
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
        String normalized = value.trim().toUpperCase();
        // ENV_FALLBACK 已废弃：代理只来自页面配置，老前端传该值时按跟随站点代理处理。
        if ("ENV_FALLBACK".equals(normalized)) {
            log.warn("代理模式 ENV_FALLBACK 已废弃，按 SITE_DEFAULT 处理");
            return CrawlerTask.ProxyMode.SITE_DEFAULT;
        }
        try {
            return CrawlerTask.ProxyMode.valueOf(normalized);
        } catch (IllegalArgumentException e) {
            throw new BusinessException("代理模式不合法: " + value);
        }
    }

    private String resolveSessionProfileId(CrawlerSite site, CrawlerTaskCreateRequest request) {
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
        if (site.getProfileId() != null && !site.getProfileId().isBlank()) {
            return site.getProfileId().trim();
        }
        // 会话统一用 CloakBrowser 在线 profile id，不再拼 <site>-main 这种不存在的名字
        return null;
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
        enqueueAfterCommit(task, false);
    }

    private void enqueueAfterCommit(CrawlerTask task, boolean quotaResume) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    enqueueOrPauseWhenOffline(task, quotaResume);
                }
            });
            return;
        }
        enqueueOrPauseWhenOffline(task, quotaResume);
    }

    /**
     * 外网不可用时不要投递任务：worker 一拿到就会因为连不上站点而整批失败。
     * 这里直接以 NETWORK_OFFLINE 暂停，网络恢复后由 CrawlerNetworkResumeScheduler 自动重新入队。
     */
    private void enqueueOrPauseWhenOffline(CrawlerTask task, boolean quotaResume) {
        if (networkStatusService != null && !networkStatusService.isOnline(false)) {
            try {
                task.setStatus(CrawlerTask.Status.PAUSED);
                task.setPhase("paused");
                task.setPauseReason(PAUSE_REASON_NETWORK_OFFLINE);
                task.setPausedAt(java.time.LocalDateTime.now());
                String message = "外网不可用，任务已暂停；网络恢复后自动继续";
                task.setMessage(message);
                task.setErrorMessage(message);
                CrawlerTask saved = taskRepository.save(task);
                addLog(saved.getId(), "WARN", "paused", message, saved.getCurrentUrl());
                publish(saved);
                log.info("外网离线，任务已暂停等待网络恢复 taskId={}", saved.getId());
                return;
            } catch (Exception e) {
                log.warn("离线暂停任务失败，按原逻辑投递 taskId={}: {}", task.getId(), e.getMessage());
            }
        }
        if (quotaResume) {
            queueService.enqueue(task, true);
        } else {
            queueService.enqueue(task);
        }
    }

    // 取消与 worker 回报串行化，避免先读到 RUNNING 的迟到回报覆盖取消结果。
    private CrawlerTask lockTask(Long id) {
        return taskRepository.findForUpdate(id)
                .orElseThrow(() -> new BusinessException("任务不存在: " + id));
    }

    private boolean isCancelled(CrawlerTask task) {
        return task.getStatus() == CrawlerTask.Status.CANCELLED
                || (task.getStatus() == CrawlerTask.Status.FAILED && "cancelled".equals(task.getPhase()));
    }

    private String toJson(Object payload) {
        try {
            return crawlerObjectMapper.writeValueAsString(payload);
        } catch (Exception e) {
            throw new BusinessException("任务参数序列化失败: " + e.getMessage());
        }
    }

    /**
     * worker 批量写日志：不改任务状态与进度，只追加 crawler_task_log。
     * 非 UAA 适配器一次保存整本，worker 会按章补「抓取第 N 章 / 已保存第 N 章」两行。
     */
    @Transactional
    public void appendLogs(Long taskId, List<Map<String, String>> entries) {
        if (taskId == null || entries == null || entries.isEmpty()) {
            return;
        }
        for (Map<String, String> entry : entries) {
            if (entry == null) {
                continue;
            }
            String level = entry.getOrDefault("level", "INFO");
            String phase = entry.getOrDefault("phase", "saving");
            String message = entry.get("message");
            if (message == null || message.isBlank()) {
                continue;
            }
            addLog(taskId, level, phase, message, entry.get("currentUrl"));
        }
    }

    private void addLog(Long taskId, String level, String phase, String message, String currentUrl) {        List<CrawlerTaskLogEntry> logs = taskLogs.computeIfAbsent(taskId, ignored -> new ArrayList<>());
        if (logs.size() >= 500) {
            logs.remove(0);
        }
        CrawlerTaskLogEntry entry = CrawlerTaskLogEntry.builder()
                .time(LocalDateTime.now())
                .level(level)
                .phase(phase)
                .message(message)
                .currentUrl(currentUrl)
                .build();
        logs.add(entry);
        messagingTemplate.convertAndSend("/topic/crawler-logs/" + taskId, entry);
    }

    private void publish(CrawlerTask task) {
        // 提交后 updatedAt 才是本次变更时间，订阅端随后读库也能读到同一状态。
        if (TransactionSynchronizationManager.isActualTransactionActive()
                && TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    sendTaskUpdate(task);
                }
            });
        } else {
            sendTaskUpdate(task);
        }
    }

    private void sendTaskUpdate(CrawlerTask task) {
        messagingTemplate.convertAndSend("/topic/crawler-progress/" + task.getId(), task);
        messagingTemplate.convertAndSend("/topic/crawler-overview", task);
    }

    private record PreparedTaskRequest(
            String siteCode,
            boolean scheduleEnabled,
            String cronExpression,
            CrawlerTask.ProxyMode proxyMode,
            CrawlerProxyResolver.ResolvedProxy proxy,
            CrawlerProxyResolver.ProxySource proxySource,
            String sessionProfileId,
            String requestJson) {
    }
}
