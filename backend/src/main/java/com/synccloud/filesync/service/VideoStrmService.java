package com.synccloud.filesync.service;

import com.synccloud.filesync.dto.VideoStrmTaskDTO;
import com.synccloud.filesync.entity.VideoStrmTask;
import com.synccloud.filesync.model.videostrm.*;
import com.synccloud.filesync.service.videostrm.StrmGenerator;
import com.synccloud.filesync.service.videostrm.StrmHistoryService;
import com.synccloud.filesync.service.videostrm.StrmProbeService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class VideoStrmService {
    private final StrmGenerator strmGenerator;
    private final StrmProbeService strmProbeService;
    private final StrmHistoryService strmHistoryService;

    public RunSummary runTask(Long taskId, String operator) {
        return strmGenerator.runTask(taskId, operator);
    }

    public ProbeSummary probeAndRepair(Long taskId, String operator) {
        return strmProbeService.probeAndRepair(taskId, operator);
    }

    public ProbeTwoPhaseSummary probeThenRefreshTwoPhase(Long taskId, String operator, int refreshConcurrency,
                                                         VideoStrmProbeProgressService probeProgressService) {
        return strmProbeService.probeThenRefreshTwoPhase(taskId, operator, refreshConcurrency, probeProgressService);
    }

    public VideoStrmTaskDTO toTaskDto(VideoStrmTask task) {
        return strmHistoryService.toTaskDto(task);
    }

    public void recordAccountIssuePause(Long taskId, String operator, String errorCode, String captchaUrl) {
        strmHistoryService.recordAccountIssuePause(taskId, operator, errorCode, captchaUrl);
    }
}
