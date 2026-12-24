package com.synccloud.filesync.scheduler;

import com.synccloud.filesync.entity.CrawlerTask;
import com.synccloud.filesync.repository.CrawlerTaskRepository;
import com.synccloud.filesync.service.CrawlerQueueService;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.quartz.*;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class CrawlerSchedulerService {

    private final CrawlerTaskRepository taskRepository;
    private final CrawlerQueueService queueService;
    private final Scheduler scheduler;
    private final SimpMessagingTemplate messagingTemplate;

    @PostConstruct
    void registerSchedulerContext() {
        try {
            scheduler.getContext().put("crawlerTaskRepository", taskRepository);
            scheduler.getContext().put("crawlerQueueService", queueService);
            scheduler.getContext().put("crawlerMessaging", messagingTemplate);
        } catch (SchedulerException e) {
            log.warn("注册爬虫任务Scheduler Context失败: {}", e.getMessage());
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        try {
            registerSchedulerContext();
            initializeSchedules();
            log.info("爬虫任务Quartz调度初始化完成");
        } catch (Exception e) {
            log.warn("爬虫任务Quartz调度初始化失败: {}", e.getMessage());
        }
    }

    public void scheduleTask(CrawlerTask task) throws SchedulerException {
        if (task.getCronExpression() == null || task.getCronExpression().isBlank()) {
            return;
        }
        if (!CronExpression.isValidExpression(task.getCronExpression())) {
            log.warn("无效的cron表达式: taskId={}, cron={}", task.getId(), task.getCronExpression());
            return;
        }
        String jobId = "crawler-job-" + task.getId();
        String triggerId = "crawler-trigger-" + task.getId();

        JobDetail jobDetail = JobBuilder.newJob(CrawlerScheduleJob.class)
                .withIdentity(jobId, "crawler-jobs")
                .usingJobData("taskId", task.getId())
                .build();

        Trigger trigger = TriggerBuilder.newTrigger()
                .withIdentity(triggerId, "crawler-triggers")
                .withSchedule(CronScheduleBuilder.cronSchedule(task.getCronExpression()))
                .build();

        if (scheduler.checkExists(new JobKey(jobId, "crawler-jobs"))) {
            scheduler.deleteJob(new JobKey(jobId, "crawler-jobs"));
        }
        scheduler.scheduleJob(jobDetail, trigger);

        LocalDateTime next = resolveNextFireTime(triggerId);
        task.setNextRunTime(next);
        taskRepository.save(task);
        log.info("已调度爬虫任务: taskId={}, cron={}, next={}", task.getId(), task.getCronExpression(), next);
    }

    public void unscheduleTask(Long taskId) throws SchedulerException {
        String jobId = "crawler-job-" + taskId;
        if (scheduler.checkExists(new JobKey(jobId, "crawler-jobs"))) {
            scheduler.deleteJob(new JobKey(jobId, "crawler-jobs"));
            log.info("已取消爬虫任务调度: {}", taskId);
        }
        taskRepository.findById(taskId).ifPresent(task -> {
            task.setNextRunTime(null);
            taskRepository.save(task);
        });
    }

    private void initializeSchedules() {
        List<CrawlerTask> tasks = taskRepository.findByScheduleEnabledTrue();
        for (CrawlerTask task : tasks) {
            try {
                scheduleTask(task);
            } catch (Exception e) {
                log.warn("初始化调度失败: taskId={}, {}", task.getId(), e.getMessage());
            }
        }
    }

    private LocalDateTime resolveNextFireTime(String triggerId) {
        try {
            TriggerKey key = new TriggerKey(triggerId, "crawler-triggers");
            Trigger trigger = scheduler.getTrigger(key);
            if (trigger != null && trigger.getNextFireTime() != null) {
                return Instant.ofEpochMilli(trigger.getNextFireTime().getTime())
                        .atZone(ZoneId.systemDefault())
                        .toLocalDateTime();
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    public static class CrawlerScheduleJob implements Job {
        @Override
        public void execute(JobExecutionContext context) throws JobExecutionException {
            Long taskId = context.getJobDetail().getJobDataMap().getLong("taskId");
            try {
                CrawlerTaskRepository repo = (CrawlerTaskRepository) context.getScheduler().getContext().get("crawlerTaskRepository");
                CrawlerQueueService queue = (CrawlerQueueService) context.getScheduler().getContext().get("crawlerQueueService");
                if (repo == null || queue == null) {
                    throw new IllegalStateException("爬虫任务Scheduler Context未初始化");
                }

                CrawlerTask task = repo.findById(taskId).orElse(null);
                if (task == null || !Boolean.TRUE.equals(task.getScheduleEnabled())) {
                    log.info("爬虫定时任务已禁用或不存在，跳过: taskId={}", taskId);
                    return;
                }
                if (task.getStatus() == CrawlerTask.Status.RUNNING
                        || task.getStatus() == CrawlerTask.Status.PAUSED
                        || (task.getStatus() == CrawlerTask.Status.PENDING
                        && task.getQueueToken() != null
                        && !task.getQueueToken().isBlank())) {
                    log.info("爬虫定时任务仍在运行/暂停/排队，跳过重复投递: taskId={}, status={}, phase={}",
                            taskId, task.getStatus(), task.getPhase());
                    return;
                }
                CrawlerTask.Status previousStatus = task.getStatus();
                task.setStatus(CrawlerTask.Status.PENDING);
                task.setPhase("queued");
                task.setProgressPercent(0);
                task.setTotalCount(0);
                task.setSuccessCount(0);
                task.setFailedCount(0);
                if (previousStatus == CrawlerTask.Status.FAILED) {
                    task.setRetryCount(task.getRetryCount() == null ? 1 : task.getRetryCount() + 1);
                }
                task.setErrorMessage(null);
                task.setMessage(null);
                task.setPauseReason(null);
                task.setPausedAt(null);
                task.setCurrentUrl(null);
                task.setWorkerId(null);
                task.setStartedAt(null);
                task.setFinishedAt(null);
                task.setQueueToken(UUID.randomUUID().toString());
                CrawlerTask saved = repo.save(task);
                queue.enqueue(saved);
                SimpMessagingTemplate messaging = (SimpMessagingTemplate) context.getScheduler().getContext().get("crawlerMessaging");
                if (messaging != null) {
                    messaging.convertAndSend("/topic/crawler-overview", saved);
                    messaging.convertAndSend("/topic/crawler-progress/" + taskId, saved);
                }
                log.info("爬虫定时任务已投递: taskId={}", taskId);
            } catch (Exception e) {
                log.error("爬虫定时任务执行失败: taskId={}", taskId, e);
                throw new JobExecutionException(e);
            }
        }
    }
}
