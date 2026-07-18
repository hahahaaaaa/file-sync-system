package com.synccloud.filesync.scheduler;

import com.synccloud.filesync.entity.VideoStrmTask;
import com.synccloud.filesync.repository.VideoStrmTaskRepository;
import com.synccloud.filesync.service.VideoStrmProbeProgressService;
import com.synccloud.filesync.service.VideoStrmProgressService;
import com.synccloud.filesync.service.VideoStrmService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.quartz.*;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class VideoStrmSchedulerService {
    private final VideoStrmTaskRepository taskRepository;
    private final VideoStrmService videoStrmService;
    private final VideoStrmProgressService progressService;
    private final VideoStrmProbeProgressService probeProgressService;
    private final Scheduler scheduler;

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        try {
            scheduler.getContext().put("videoStrmService", videoStrmService);
            scheduler.getContext().put("videoStrmProgressService", progressService);
            scheduler.getContext().put("videoStrmProbeProgressService", probeProgressService);
        } catch (Exception e) {
            log.error("注册videoStrmService到Scheduler Context失败", e);
        }
        try {
            List<VideoStrmTask> enabled = taskRepository.findByEnabledTrue();
            log.info("初始化STRM任务Quartz调度: enabledTasks={}", enabled != null ? enabled.size() : 0);
            initializeSchedules();
        } catch (Exception e) {
            log.error("初始化STRM任务调度失败（忽略以保证应用启动）", e);
        }
    }

    public void scheduleTask(VideoStrmTask task) throws SchedulerException {
        if (task.getCronExpression() == null || task.getCronExpression().isBlank()) {
            return;
        }
        if (!CronExpression.isValidExpression(task.getCronExpression())) {
            log.warn("STRM任务Cron无效，已跳过调度: taskId={}, cron={}", task.getId(), task.getCronExpression());
            return;
        }
        String jobId = "video-strm-job-" + task.getId();
        String triggerId = "video-strm-trigger-" + task.getId();

        JobDetail jobDetail = JobBuilder.newJob(VideoStrmJob.class)
                .withIdentity(jobId, "video-strm-jobs")
                .usingJobData("taskId", task.getId())
                .build();

        Trigger trigger = TriggerBuilder.newTrigger()
                .withIdentity(triggerId, "video-strm-triggers")
                .withSchedule(CronScheduleBuilder.cronSchedule(task.getCronExpression()))
                .build();

        JobKey jobKey = new JobKey(jobId, "video-strm-jobs");
        if (scheduler.checkExists(jobKey)) {
            scheduler.deleteJob(jobKey);
        }
        scheduler.scheduleJob(jobDetail, trigger);
        log.info("已调度STRM任务: {} (cron={})", task.getTaskName(), task.getCronExpression());
    }

    public void unscheduleTask(Long taskId) throws SchedulerException {
        JobKey jobKey = new JobKey("video-strm-job-" + taskId, "video-strm-jobs");
        if (scheduler.checkExists(jobKey)) {
            scheduler.deleteJob(jobKey);
            log.info("已取消STRM任务调度: {}", taskId);
        }
    }

    public void initializeSchedules() {
        List<VideoStrmTask> enabledTasks = taskRepository.findByEnabledTrue();
        for (VideoStrmTask task : enabledTasks) {
            try {
                scheduleTask(task);
            } catch (Exception e) {
                log.error("初始化STRM任务调度失败: {}", task.getTaskName(), e);
            }
        }
    }

    public static class VideoStrmJob implements Job {
        @Override
        public void execute(JobExecutionContext context) throws JobExecutionException {
            Long taskId = context.getJobDetail().getJobDataMap().getLong("taskId");
            try {
                VideoStrmService service = (VideoStrmService) context.getScheduler().getContext().get("videoStrmService");
                VideoStrmProgressService progressService = (VideoStrmProgressService) context.getScheduler().getContext().get("videoStrmProgressService");
                VideoStrmProbeProgressService probeProgressService = (VideoStrmProbeProgressService) context.getScheduler().getContext().get("videoStrmProbeProgressService");
                if (progressService != null) {
                    var st = progressService.get(taskId);
                    if (st != null && ("PAUSED".equals(st.getStatus()) || "RUNNING".equals(st.getStatus()))) {
                        log.info("STRM任务跳过调度: taskId={}, status={}", taskId, st.getStatus());
                        return;
                    }
                }
                if (probeProgressService != null) {
                    var st = probeProgressService.get(taskId);
                    if (st != null && ("PAUSED".equals(st.getStatus()) || "RUNNING".equals(st.getStatus()))) {
                        log.info("STRM探测任务跳过调度: taskId={}, status={}", taskId, st.getStatus());
                        return;
                    }
                }
                if (service != null) {
                    service.runTask(taskId, "scheduler");
                }
            } catch (SchedulerException e) {
                throw new JobExecutionException("获取 Scheduler Context 失败", e);
            }
        }
    }
}
