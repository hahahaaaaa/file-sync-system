package com.synccloud.filesync.scheduler;

import com.synccloud.filesync.entity.DuplicateTask;
import com.synccloud.filesync.repository.DuplicateTaskRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.quartz.*;
import org.springframework.stereotype.Service;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

/**
 * 排重任务定时调度服务
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DuplicateSchedulerService {
    
    private final DuplicateTaskRepository taskRepository;
    private final Scheduler scheduler;
    
    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        try {
            scheduler.getContext().put("duplicateTaskRepository", taskRepository);
        } catch (SchedulerException e) {
            log.warn("注册排重任务仓库失败: {}", e.getMessage());
        }
        initializeSchedules();
    }
    
    /**
     * 调度排重任务
     */
    public void scheduleTask(DuplicateTask task) throws SchedulerException {
        if (task.getExecutionMode() == DuplicateTask.ExecutionMode.CLIENT) {
            unscheduleTask(task.getId());
            log.info("跳过客户端排重任务调度: taskId={}, taskName={}", task.getId(), task.getTaskName());
            return;
        }
        String jobId = "dup-job-" + task.getId();
        String triggerId = "dup-trigger-" + task.getId();
        
        JobDetail jobDetail = JobBuilder.newJob(DuplicateJob.class)
                .withIdentity(jobId, "duplicate-jobs")
                .usingJobData("taskId", task.getId())
                .build();
        
        String cron = (task.getCronExpression() != null && !task.getCronExpression().isEmpty())
                ? task.getCronExpression()
                : "0 0 * * * ?"; // 默认每小时执行
        
        Trigger trigger = TriggerBuilder.newTrigger()
                .withIdentity(triggerId, "duplicate-triggers")
                .withSchedule(CronScheduleBuilder.cronSchedule(cron))
                .build();
        
        // 清除已有调度
        if (scheduler.checkExists(new JobKey(jobId, "duplicate-jobs"))) {
            scheduler.deleteJob(new JobKey(jobId, "duplicate-jobs"));
        }
        
        scheduler.scheduleJob(jobDetail, trigger);
        LocalDateTime next = resolveNextFireTime(triggerId);
        updateNextRunTime(task.getId(), next);
        log.info("已调度排重任务: {} (cron={})", task.getTaskName(), cron);
    }
    
    /**
     * 取消调度
     */
    public void unscheduleTask(Long taskId) throws SchedulerException {
        String jobId = "dup-job-" + taskId;
        if (scheduler.checkExists(new JobKey(jobId, "duplicate-jobs"))) {
            scheduler.deleteJob(new JobKey(jobId, "duplicate-jobs"));
            log.info("已取消排重任务调度: {}", taskId);
        }
        updateNextRunTime(taskId, null);
    }
    
    /**
     * 初始化所有启用的任务调度
     */
    public void initializeSchedules() {
        List<DuplicateTask> enabledTasks = taskRepository.findByScheduleEnabledTrue();
        log.info("初始化排重任务Quartz调度: enabledTasks={}", enabledTasks != null ? enabledTasks.size() : 0);
        for (DuplicateTask task : enabledTasks) {
            try {
                if (task.getExecutionMode() == DuplicateTask.ExecutionMode.CLIENT) {
                    unscheduleTask(task.getId());
                    continue;
                }
                scheduleTask(task);
            } catch (SchedulerException e) {
                log.error("初始化排重任务调度失败: {}", task.getTaskName(), e);
            }
        }
    }
    
    /**
     * 排重任务Job
     */
    public static class DuplicateJob implements Job {
        @Override
        public void execute(JobExecutionContext context) throws JobExecutionException {
            Long taskId = context.getJobDetail().getJobDataMap().getLong("taskId");
            try {
                com.synccloud.filesync.service.DuplicateDetectorService service =
                        (com.synccloud.filesync.service.DuplicateDetectorService) context.getScheduler().getContext().get("duplicateService");
                DuplicateTaskRepository taskRepository =
                        (DuplicateTaskRepository) context.getScheduler().getContext().get("duplicateTaskRepository");
                DuplicateTask task = taskRepository != null ? taskRepository.findById(taskId).orElse(null) : null;
                if (task != null && task.getExecutionMode() == DuplicateTask.ExecutionMode.CLIENT) {
                    task.setNextRunTime(context.getNextFireTime() != null
                            ? LocalDateTime.ofInstant(context.getNextFireTime().toInstant(), ZoneId.systemDefault())
                            : null);
                    taskRepository.save(task);
                    if (service != null) {
                        service.recordHistory(taskId,
                                com.synccloud.filesync.entity.DuplicateHistory.OperationType.IGNORE,
                                task.getTaskName(),
                                null,
                                null,
                                null,
                                null,
                                null,
                                com.synccloud.filesync.entity.DuplicateHistory.OperationStatus.SKIPPED,
                                "客户端排重任务由 Windows 客户端执行，跳过后端调度");
                    }
                    return;
                }
                if (task != null && task.getStatus() == DuplicateTask.TaskStatus.PAUSED) {
                    LocalDateTime next = context.getNextFireTime() != null
                            ? LocalDateTime.ofInstant(context.getNextFireTime().toInstant(), ZoneId.systemDefault())
                            : null;
                    task.setNextRunTime(next);
                    taskRepository.save(task);
                    if (service != null) {
                        service.recordHistory(taskId,
                                com.synccloud.filesync.entity.DuplicateHistory.OperationType.IGNORE,
                                task.getTaskName(),
                                null,
                                null,
                                null,
                                null,
                                null,
                                com.synccloud.filesync.entity.DuplicateHistory.OperationStatus.SKIPPED,
                                "任务已暂停，跳过本次周期");
                    }
                    return;
                }
                if (service != null) {
                    service.runTask(taskId);
                }
            } catch (SchedulerException e) {
                throw new JobExecutionException("获取 Scheduler Context 失败", e);
            }
        }
    }

    private LocalDateTime resolveNextFireTime(String triggerId) {
        try {
            Trigger t = scheduler.getTrigger(new TriggerKey(triggerId, "duplicate-triggers"));
            if (t == null || t.getNextFireTime() == null) return null;
            Instant ins = t.getNextFireTime().toInstant();
            return LocalDateTime.ofInstant(ins, ZoneId.systemDefault());
        } catch (Exception e) {
            return null;
        }
    }

    private void updateNextRunTime(Long taskId, LocalDateTime next) {
        if (taskId == null) return;
        try {
            DuplicateTask task = taskRepository.findById(taskId).orElse(null);
            if (task == null) return;
            task.setNextRunTime(next);
            taskRepository.save(task);
        } catch (Exception ignored) {
        }
    }
}
