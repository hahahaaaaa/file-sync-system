package com.synccloud.filesync.service.sync;

import com.synccloud.filesync.dto.SyncProgressDTO;
import com.synccloud.filesync.entity.SyncTask;
import com.synccloud.filesync.repository.SyncTaskRepository;
import com.synccloud.filesync.service.SyncProgressEsPublisher;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 同步进度服务
 * 职责：进度计算、WebSocket广播、进度查询
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SyncProgressService {

    private final SimpMessagingTemplate messagingTemplate;
    private final MeterRegistry meterRegistry;
    private final SyncProgressEsPublisher syncProgressEsPublisher;
    private final SyncConcurrencyService syncConcurrencyService;
    private final SyncTaskRepository taskRepository;
    private final ProgressStore progressStore;

    private final Map<Long, SyncProgressDTO> progressMap = new ConcurrentHashMap<>();
    private final Map<Long, AtomicLong> lastBroadcastTimeMap = new ConcurrentHashMap<>();
    private static final long BROADCAST_MIN_INTERVAL_MS = 300;

    public void updateProgress(SyncProgressDTO progress, int processed, String currentFile) {
        progress.setProcessedFiles(processed);
        progress.setCurrentFile(currentFile);
        if (progress.getTotalFiles() > 0) {
            progress.setProgressPercent((double) processed / progress.getTotalFiles() * 100);
        }
        broadcastProgress(progress.getTaskId());
    }

    public void broadcastProgress(Long taskId) {
        broadcastProgress(taskId, false);
    }

    public void broadcastProgressImmediately(Long taskId) {
        broadcastProgress(taskId, true);
    }

    private void broadcastProgress(Long taskId, boolean force) {
        SyncProgressDTO progress = progressMap.get(taskId);
        if (progress == null) return;
        progressStore.saveSyncProgress(progress);

        AtomicLong lastTime = lastBroadcastTimeMap.computeIfAbsent(taskId, k -> new AtomicLong(0));
        long now = System.currentTimeMillis();
        if (force) {
            lastTime.set(now);
            messagingTemplate.convertAndSend("/topic/sync-progress/" + taskId, progress);
            syncProgressEsPublisher.publish(progress);
            return;
        }

        long last = lastTime.get();

        // 节流：距离上次广播不足 300ms 则跳过
        if (now - last < BROADCAST_MIN_INTERVAL_MS) {
            return;
        }

        if (lastTime.compareAndSet(last, now)) {
            messagingTemplate.convertAndSend("/topic/sync-progress/" + taskId, progress);
            syncProgressEsPublisher.publish(progress);
        }
    }

    public SyncProgressDTO getProgress(Long taskId) {
        SyncProgressDTO progress = progressMap.get(taskId);
        if (progress == null) {
            progress = progressStore.getSyncProgress(taskId).orElse(null);
            if (progress != null) {
                progressMap.putIfAbsent(taskId, progress);
                progress = progressMap.get(taskId);
            }
        }

        // 如果没有进度信息，检查任务是否运行中
        if (progress == null) {
            java.util.Optional<SyncTask> taskOpt = taskRepository.findById(taskId);
            if (taskOpt.isPresent() && taskOpt.get().getStatus() == SyncTask.TaskStatus.RUNNING) {
                // 任务运行中但没有进度，创建初始状态并放入progressMap
                // 这样后续的任务执行线程可以更新这个进度对象
                SyncTask task = taskOpt.get();
                progress = SyncProgressDTO.builder()
                        .taskId(taskId)
                        .taskName(task.getTaskName())
                        .status("RUNNING")
                        .phase("SCANNING")
                        .processedFiles(0)
                        .totalFiles(0)
                        .progressPercent(0)
                        .build();
                // 将初始进度放入map，确保后续更新可以生效
                progressMap.putIfAbsent(taskId, progress);
                // 重新获取，确保使用map中的对象（可能被其他线程先放入）
                progress = progressMap.get(taskId);
                progressStore.saveSyncProgress(progress);
            }
        }

        return progress;
    }

    public List<SyncProgressDTO> getAllRunningProgress() {
        Map<Long, SyncProgressDTO> redisProgress = progressStore.listRunningSyncProgress().stream()
                .filter(progress -> progress.getTaskId() != null)
                .collect(Collectors.toMap(
                        SyncProgressDTO::getTaskId,
                        Function.identity(),
                        (first, second) -> first
                ));
        List<SyncProgressDTO> localProgress = syncConcurrencyService.getRunningTasks().entrySet().stream()
                .filter(entry -> entry.getValue().get())
                .map(entry -> getProgress(entry.getKey()))
                .filter(Objects::nonNull)
                .collect(Collectors.toList());
        localProgress.forEach(progress -> redisProgress.put(progress.getTaskId(), progress));
        return redisProgress.values().stream().toList();
    }

    public SyncProgressDTO createProgress(Long taskId) {
        String taskName = taskRepository.findById(taskId)
                .map(t -> t.getTaskName() != null ? t.getTaskName() : String.valueOf(t.getId()))
                .orElse(String.valueOf(taskId));
        SyncProgressDTO progress = SyncProgressDTO.builder()
                .taskId(taskId)
                .taskName(taskName)
                .processedFiles(0)
                .totalFiles(0)
                .progressPercent(0)
                .status("RUNNING")
                .phase("SCANNING")
                .build();
        progressMap.put(taskId, progress);
        progressStore.saveSyncProgress(progress);
        // 预创建广播时间记录，避免 broadcastProgress 中 computeIfAbsent 的开销
        lastBroadcastTimeMap.computeIfAbsent(taskId, k -> new AtomicLong(0));
        return progress;
    }

    public void clearTaskState(Long taskId) {
        progressMap.remove(taskId);
        progressStore.removeSyncProgress(taskId);
        lastBroadcastTimeMap.remove(taskId);
    }

    /**
     * 提供底层 Map 访问（用于过渡期间 FileSyncService 直接操作）
     */
    public Map<Long, SyncProgressDTO> getProgressMap() {
        return progressMap;
    }
}
