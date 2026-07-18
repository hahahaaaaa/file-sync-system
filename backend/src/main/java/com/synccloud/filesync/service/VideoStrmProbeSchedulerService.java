package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.VideoStrmTask;
import com.synccloud.filesync.repository.VideoStrmTaskRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import jakarta.annotation.PostConstruct;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class VideoStrmProbeSchedulerService {
    private final VideoStrmTaskRepository taskRepository;
    private final VideoStrmProgressService progressService;
    private final VideoStrmProbeRunnerService probeRunnerService;
    private final VideoStrmProbeStateService probeStateService;

    @PostConstruct
    public void init() {
        log.info("STRM自动探测已启用: 每60秒扫描一次, 按任务配置间隔触发探测");
    }

    @Scheduled(fixedDelay = 60_000)
    public void tick() {
        List<VideoStrmTask> tasks = taskRepository.findByProbeEnabledTrue();
        if (tasks == null || tasks.isEmpty()) return;

        LocalDateTime now = LocalDateTime.now();
        int due = 0;
        for (VideoStrmTask task : tasks) {
            if (task == null || task.getId() == null) continue;
            if (isTaskRunning(task.getId())) continue;

            int intervalMinutes = task.getProbeIntervalMinutes() != null ? task.getProbeIntervalMinutes() : 30;
            if (intervalMinutes <= 0) intervalMinutes = 30;

            LocalDateTime last = task.getProbeLastRunAt();
            if (last != null) {
                long minutes = Duration.between(last, now).toMinutes();
                if (minutes < intervalMinutes) continue;
            }

            if (!probeStateService.tryStart(task.getId())) continue;

            task.setProbeLastRunAt(now);
            taskRepository.save(task);
            due++;
            log.info("STRM探测触发: taskId={}, taskName={}, intervalMinutes={}", task.getId(), task.getTaskName(), intervalMinutes);
            probeRunnerService.runProbe(task.getId());
        }
        if (due == 0) {
            log.debug("STRM探测扫描: enabledTasks={}, due=0", tasks.size());
        }
    }

    private boolean isTaskRunning(Long taskId) {
        var st = progressService.get(taskId);
        return st != null && "RUNNING".equals(st.getStatus());
    }
}
