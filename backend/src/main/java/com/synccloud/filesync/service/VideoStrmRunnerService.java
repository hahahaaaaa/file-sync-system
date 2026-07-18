package com.synccloud.filesync.service;

import com.synccloud.filesync.dto.VideoStrmProgressDTO;
import com.synccloud.filesync.dto.VideoStrmRunSummaryDTO;
import com.synccloud.filesync.entity.VideoStrmTask;
import com.synccloud.filesync.model.videostrm.RunSummary;
import com.synccloud.filesync.repository.VideoStrmTaskRepository;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Service
@Slf4j
@RequiredArgsConstructor
public class VideoStrmRunnerService {
    private final VideoStrmTaskRepository taskRepository;
    private final VideoStrmService videoStrmService;
    private final VideoStrmProgressService progressService;

    private final ExecutorService executor = Executors.newFixedThreadPool(2);

    public VideoStrmProgressDTO runAsync(Long taskId, String operator) {
        VideoStrmTask task = taskRepository.findById(taskId)
                .orElseThrow(() -> new IllegalArgumentException("任务不存在: " + taskId));

        VideoStrmProgressDTO existing = progressService.get(taskId);
        if (existing != null && ("RUNNING".equals(existing.getStatus()) || "PAUSED".equals(existing.getStatus()))) {
            log.info("STRM任务已在运行中，跳过重复启动: taskId={}, taskName={}, operator={}", taskId, task.getTaskName(), operator);
            return existing;
        }

        VideoStrmProgressDTO started = progressService.start(taskId, task.getTaskName());
        log.info("STRM任务已提交异步执行: taskId={}, taskName={}, operator={}", taskId, task.getTaskName(), operator);
        executor.submit(() -> {
            try {
                RunSummary summary = videoStrmService.runTask(taskId, operator);
                progressService.complete(taskId, VideoStrmRunSummaryDTO.builder()
                        .durationMs(summary.durationMs)
                        .scannedCount(summary.scannedCount)
                        .generatedCount(summary.generatedCount)
                        .refreshedCount(summary.refreshedCount)
                        .movedCount(summary.movedCount)
                        .deletedStrmCount(summary.deletedStrmCount)
                        .deletedCloudCount(summary.deletedCloudCount)
                        .failedCount(summary.failedCount)
                        .skippedCount(summary.skippedCount)
                        .build());
            } catch (Exception e) {
                progressService.fail(taskId, e.getMessage());
                log.error("STRM异步任务执行失败: taskId={}, taskName={}, error={}", taskId, task.getTaskName(), e.getMessage(), e);
            }
        });
        return started;
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }
}
