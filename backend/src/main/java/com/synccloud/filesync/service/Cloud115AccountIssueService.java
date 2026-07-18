package com.synccloud.filesync.service;

import com.synccloud.filesync.dto.Cloud115AccountIssueStatusDTO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

@Slf4j
@Service
public class Cloud115AccountIssueService {
    private final EmailAlertNotificationService emailAlertNotificationService;
    private final ObjectProvider<TaskPauseCoordinatorService> taskPauseCoordinatorProvider;
    private final AtomicReference<Cloud115AccountIssueStatusDTO> state = new AtomicReference<>(
            Cloud115AccountIssueStatusDTO.builder().blocked(false).build()
    );

    public Cloud115AccountIssueService(
            EmailAlertNotificationService emailAlertNotificationService,
            ObjectProvider<TaskPauseCoordinatorService> taskPauseCoordinatorProvider
    ) {
        this.emailAlertNotificationService = emailAlertNotificationService;
        this.taskPauseCoordinatorProvider = taskPauseCoordinatorProvider;
    }

    public Cloud115AccountIssueStatusDTO getStatus() {
        return state.get();
    }

    public boolean isBlocked() {
        return state.get() != null && state.get().isBlocked();
    }

    public boolean markBlocked(String reason, String errorCode, String captchaUrl) {
        Cloud115AccountIssueStatusDTO prev = state.get();
        if (prev != null && prev.isBlocked()) {
            return false;
        }
        log.warn("115账号被封锁: reason={}, errorCode={}, captchaUrl={}", reason, errorCode, captchaUrl);
        List<String> pausedTasks = null;
        TaskPauseCoordinatorService coord = taskPauseCoordinatorProvider != null ? taskPauseCoordinatorProvider.getIfAvailable() : null;
        if (coord != null) {
            pausedTasks = coord.pauseAllRunningCloud115TasksCollect(reason, errorCode, captchaUrl);
            log.warn("115账号封锁，已暂停任务: {}", pausedTasks);
        }
        Cloud115AccountIssueStatusDTO next = Cloud115AccountIssueStatusDTO.builder()
                .blocked(true)
                .reason(reason)
                .errorCode(errorCode)
                .captchaUrl(captchaUrl)
                .detectedAt(LocalDateTime.now())
                .pausedTasks(pausedTasks)
                .build();
        state.set(next);
        if (emailAlertNotificationService != null) {
            emailAlertNotificationService.notifyCloud115IssueBlocked(next);
        }
        return true;
    }

    public void clear() {
        Cloud115AccountIssueStatusDTO prev = state.get();
        boolean wasBlocked = prev != null && prev.isBlocked();
        List<String> resumedTasks = null;
        TaskPauseCoordinatorService coord = taskPauseCoordinatorProvider != null ? taskPauseCoordinatorProvider.getIfAvailable() : null;
        if (coord != null) {
            resumedTasks = coord.resumeAllPausedSyncTasksCollect();
        }
        if (prev != null) {
            prev.setResumedTasks(resumedTasks);
        }
        state.set(Cloud115AccountIssueStatusDTO.builder().blocked(false).build());
        if (wasBlocked) {
            log.info("115账号封锁已解除，已恢复任务: {}", resumedTasks);
        }
        if (wasBlocked && emailAlertNotificationService != null) {
            emailAlertNotificationService.notifyCloud115IssueCleared(prev);
        }
    }
}
