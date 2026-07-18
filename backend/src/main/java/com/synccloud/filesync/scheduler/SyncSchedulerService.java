package com.synccloud.filesync.scheduler;

import com.synccloud.filesync.entity.SyncTask;
import com.synccloud.filesync.repository.SyncTaskRepository;
import com.synccloud.filesync.service.FileSyncService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.quartz.*;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

/**
 * 定时任务调度服务
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SyncSchedulerService {
    
    private final SyncTaskRepository taskRepository;
    private final FileSyncService fileSyncService;
    private final Scheduler scheduler;

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        try {
            scheduler.getContext().put("fileSyncService", fileSyncService);
            scheduler.getContext().put("syncTaskRepository", taskRepository);
            initializeSchedules();
            log.info("同步任务Quartz调度初始化完成");
        } catch (Exception e) {
            log.warn("同步任务Quartz调度初始化失败: {}", e.getMessage());
        }
    }
    
    /**
     * 调度同步任务
     */
    public void scheduleTask(SyncTask task) throws SchedulerException {
        if (task.getExecutionMode() == SyncTask.ExecutionMode.CLIENT) {
            unscheduleTask(task.getId());
            log.info("跳过客户端同步任务调度: taskId={}, taskName={}", task.getId(), task.getTaskName());
            return;
        }
        String jobId = "sync-job-" + task.getId();
        String triggerId = "sync-trigger-" + task.getId();
        
        // 创建Job
        JobDetail jobDetail = JobBuilder.newJob(SyncJob.class)
                .withIdentity(jobId, "sync-jobs")
                .usingJobData("taskId", task.getId())
                .build();
        
        // 创建Trigger
        Trigger trigger;
        if (task.getSyncFrequency() == SyncTask.SyncFrequency.CUSTOM && task.getCronExpression() != null) {
            trigger = TriggerBuilder.newTrigger()
                    .withIdentity(triggerId, "sync-triggers")
                    .withSchedule(CronScheduleBuilder.cronSchedule(task.getCronExpression()))
                    .build();
        } else {
            String cronExpression = getCronExpression(task.getSyncFrequency());
            trigger = TriggerBuilder.newTrigger()
                    .withIdentity(triggerId, "sync-triggers")
                    .withSchedule(CronScheduleBuilder.cronSchedule(cronExpression))
                    .build();
        }
        
        // 删除已有的任务
        if (scheduler.checkExists(new JobKey(jobId, "sync-jobs"))) {
            scheduler.deleteJob(new JobKey(jobId, "sync-jobs"));
        }
        
        // 调度新任务
        scheduler.scheduleJob(jobDetail, trigger);
        LocalDateTime next = resolveNextFireTime(triggerId);
        updateNextSyncTime(task.getId(), next);
        fileSyncService.recordHistory(task.getId(), com.synccloud.filesync.entity.SyncHistory.OperationType.SCHEDULE,
                task.getTaskName(), task.getLocalPath(), task.getCloudPath(), null,
                com.synccloud.filesync.entity.SyncHistory.OperationStatus.SUCCESS,
                next != null ? ("nextSyncTime=" + next) : null, 0);
        log.info("已调度同步任务: taskId={}, taskName={}, next={}", task.getId(), task.getTaskName(), next);
    }
    
    /**
     * 取消调度
     */
    public void unscheduleTask(Long taskId) throws SchedulerException {
        String jobId = "sync-job-" + taskId;
        if (scheduler.checkExists(new JobKey(jobId, "sync-jobs"))) {
            scheduler.deleteJob(new JobKey(jobId, "sync-jobs"));
            log.info("已取消同步任务调度: {}", taskId);
        }
        updateNextSyncTime(taskId, null);
        try {
            SyncTask task = taskRepository.findById(taskId).orElse(null);
            fileSyncService.recordHistory(taskId, com.synccloud.filesync.entity.SyncHistory.OperationType.UNSCHEDULE,
                    task != null ? task.getTaskName() : String.valueOf(taskId),
                    task != null ? task.getLocalPath() : null,
                    task != null ? task.getCloudPath() : null,
                    null,
                    com.synccloud.filesync.entity.SyncHistory.OperationStatus.SUCCESS,
                    null, 0);
        } catch (Exception ignored) {
        }
    }
    
    /**
     * 获取cron表达式
     */
    private String getCronExpression(SyncTask.SyncFrequency frequency) {
        switch (frequency) {
            case HOURLY:
                return "0 0 * * * ?";  // 每小时执行
            case DAILY:
                return "0 0 2 * * ?";  // 每天凌晨2点执行
            case WEEKLY:
                return "0 0 2 ? * SUN";  // 每周日凌晨2点执行
            default:
                return "0 0 2 * * ?";
        }
    }
    
    /**
     * 定时检查并执行到期任务
     */
    @Scheduled(fixedRate = 60000) // 每分钟检查一次
    public void checkAndExecuteTasks() {
        List<SyncTask> enabledTasks = taskRepository.findByEnabledTrue();
        int scheduled = 0;
        for (SyncTask task : enabledTasks) {
            if (task == null || task.getId() == null) continue;
            if (task.getExecutionMode() == SyncTask.ExecutionMode.CLIENT) continue;
            try {
                if (scheduler.checkExists(new JobKey("sync-job-" + task.getId(), "sync-jobs"))) {
                    scheduled++;
                }
            } catch (Exception ignored) {
            }
        }
        log.debug("同步任务健康检查: enabledTasks={}, scheduled={}", enabledTasks.size(), scheduled);
    }
    
    /**
     * 判断任务是否应该执行
     */
    private boolean shouldExecute(SyncTask task) {
        if (task.getNextSyncTime() == null) {
            return false;
        }
        return LocalDateTime.now().isAfter(task.getNextSyncTime());
    }
    
    /**
     * 初始化所有启用的任务调度
     */
    public void initializeSchedules() {
        List<SyncTask> enabledTasks = taskRepository.findByEnabledTrue();
        
        for (SyncTask task : enabledTasks) {
            try {
                if (task.getExecutionMode() == SyncTask.ExecutionMode.CLIENT) {
                    unscheduleTask(task.getId());
                    continue;
                }
                scheduleTask(task);
            } catch (SchedulerException e) {
                log.error("初始化任务调度失败: {}", task.getTaskName(), e);
            }
        }
    }

    private LocalDateTime resolveNextFireTime(String triggerId) {
        try {
            Trigger t = scheduler.getTrigger(new TriggerKey(triggerId, "sync-triggers"));
            if (t == null || t.getNextFireTime() == null) return null;
            Instant ins = t.getNextFireTime().toInstant();
            return LocalDateTime.ofInstant(ins, ZoneId.systemDefault());
        } catch (Exception e) {
            return null;
        }
    }

    private void updateNextSyncTime(Long taskId, LocalDateTime next) {
        if (taskId == null) return;
        try {
            SyncTask task = taskRepository.findById(taskId).orElse(null);
            if (task == null) return;
            task.setNextSyncTime(next);
            taskRepository.save(task);
        } catch (Exception ignored) {
        }
    }
    
    /**
     * 同步任务Job
     */
    public static class SyncJob implements Job {
        @Override
        public void execute(JobExecutionContext context) throws JobExecutionException {
            Long taskId = context.getJobDetail().getJobDataMap().getLong("taskId");

            try {
                // 获取 Spring Bean
                FileSyncService syncService =
                        (FileSyncService) context.getScheduler().getContext().get("fileSyncService");
                SyncTaskRepository taskRepository =
                        (SyncTaskRepository) context.getScheduler().getContext().get("syncTaskRepository");

                if (syncService != null) {
                    SyncTask task = taskRepository != null ? taskRepository.findById(taskId).orElse(null) : null;
                    String taskName = task != null ? task.getTaskName() : String.valueOf(taskId);
                    if (task != null && task.getExecutionMode() == SyncTask.ExecutionMode.CLIENT) {
                        syncService.recordHistory(taskId, com.synccloud.filesync.entity.SyncHistory.OperationType.SKIP,
                                taskName,
                                task.getLocalPath(),
                                task.getCloudPath(),
                                null,
                                com.synccloud.filesync.entity.SyncHistory.OperationStatus.SKIPPED,
                                "客户端同步任务由 Windows 客户端执行，跳过后端调度", 0);
                        return;
                    }
                    if (task != null && (task.getStatus() == SyncTask.TaskStatus.PAUSED || task.getStatus() == SyncTask.TaskStatus.CANCELLED)) {
                        syncService.recordHistory(taskId, com.synccloud.filesync.entity.SyncHistory.OperationType.SKIP,
                                taskName,
                                task.getLocalPath(),
                                task.getCloudPath(),
                                null,
                                com.synccloud.filesync.entity.SyncHistory.OperationStatus.SKIPPED,
                                "任务已暂停/停止，跳过本次周期", 0);
                        if (taskRepository != null) {
                            try {
                                LocalDateTime next = context.getNextFireTime() != null
                                        ? LocalDateTime.ofInstant(context.getNextFireTime().toInstant(), ZoneId.systemDefault())
                                        : null;
                                SyncTask t = taskRepository.findById(taskId).orElse(null);
                                if (t != null) {
                                    t.setNextSyncTime(next);
                                    taskRepository.save(t);
                                }
                            } catch (Exception ignored) {
                            }
                        }
                        return;
                    }
                    LocalDateTime next = context.getNextFireTime() != null
                            ? LocalDateTime.ofInstant(context.getNextFireTime().toInstant(), ZoneId.systemDefault())
                            : null;
                    syncService.startSync(taskId, next);
                    if (taskRepository != null) {
                        try {
                            SyncTask t = taskRepository.findById(taskId).orElse(null);
                            if (t != null) {
                                t.setNextSyncTime(next);
                                taskRepository.save(t);
                            }
                        } catch (Exception ignored) {
                        }
                    }
                }

            } catch (SchedulerException e) {
                throw new JobExecutionException("获取 Scheduler Context 失败", e);
            }
        }
    }

}
