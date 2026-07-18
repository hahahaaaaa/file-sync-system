package com.synccloud.filesync.service;

import com.synccloud.filesync.model.videostrm.ProbeTwoPhaseSummary;
import com.synccloud.filesync.repository.VideoStrmTaskRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class VideoStrmProbeRunnerService {
    private final VideoStrmService videoStrmService;
    private final VideoStrmProbeStateService stateService;
    private final VideoStrmTaskRepository taskRepository;
    private final VideoStrmProbeProgressService probeProgressService;

    @Async("videoStrmProbeExecutor")
    public void runProbe(Long taskId, String operator, Integer refreshConcurrency) {
        try {
            log.info("STRM探测开始: taskId={}", taskId);
            var task = taskRepository.findById(taskId).orElse(null);
            int conc = refreshConcurrency != null ? refreshConcurrency : (task != null && task.getConcurrency() != null ? task.getConcurrency() : 5);
            String op = operator == null || operator.isBlank() ? "probe" : operator;
            ProbeTwoPhaseSummary summary = videoStrmService.probeThenRefreshTwoPhase(taskId, op, conc, probeProgressService);
            log.info("STRM探测完成: taskId={}, probeDone={}, playable={}, unplayable={}, refreshDone={}, refreshOk={}, refreshFailed={}",
                    taskId, summary.probeDone, summary.probePlayable, summary.probeUnplayable, summary.refreshDone, summary.refreshOk, summary.refreshFailed);
        } catch (Exception e) {
            log.warn("STRM探测失败: taskId={}, error={}", taskId, e.getMessage());
        } finally {
            stateService.finish(taskId);
        }
    }

    @Async("videoStrmProbeExecutor")
    public void runProbe(Long taskId) {
        runProbe(taskId, "probe", null);
    }
}
