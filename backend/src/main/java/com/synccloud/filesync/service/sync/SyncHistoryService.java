package com.synccloud.filesync.service.sync;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.synccloud.filesync.entity.CloudAccount;
import com.synccloud.filesync.entity.SyncHistory;
import com.synccloud.filesync.entity.SyncTask;
import com.synccloud.filesync.model.sync.SyncHistoryCloudInfo;
import com.synccloud.filesync.repository.SyncHistoryRepository;
import com.synccloud.filesync.repository.SyncTaskRepository;
import com.synccloud.filesync.service.CloudAccountService;
import com.synccloud.filesync.service.OAuthService;
import com.synccloud.filesync.storage.StorageProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.concurrent.TimeUnit;

/**
 * 同步历史记录服务
 * 负责：同步历史记录写入、云账户信息解析、账户异常检测
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SyncHistoryService {

    private final SyncHistoryRepository historyRepository;
    private final SyncTaskRepository taskRepository;
    private final CloudAccountService cloudAccountService;
    private final OAuthService oAuthService;

    private final Cache<Long, SyncHistoryCloudInfo> taskCloudInfoCache = Caffeine.newBuilder()
            .expireAfterAccess(1, TimeUnit.HOURS)
            .maximumSize(500)
            .build();

    /**
     * 记录同步历史
     */
    @Transactional
    public void recordHistory(Long taskId, SyncHistory.OperationType type, String fileName, String localPath, String cloudPath, Long fileSize, SyncHistory.OperationStatus status, String errorMessage, long durationMs) {
        SyncHistoryCloudInfo cloudInfo = resolveCloudInfo(taskId);
        SyncHistory history = SyncHistory.builder()
                .syncTaskId(taskId)
                .provider(cloudInfo != null ? cloudInfo.provider : null)
                .cloudAccountId(cloudInfo != null ? cloudInfo.cloudAccountId : null)
                .operationType(type)
                .fileName(fileName)
                .localPath(localPath)
                .cloudPath(cloudPath)
                .fileSize(fileSize)
                .status(status)
                .errorMessage(errorMessage)
                .durationMs(durationMs)
                .build();
        historyRepository.save(history);
    }

    public void recordAccountIssuePause(Long taskId, String reason, String errorCode, String captchaUrl) {
        try {
            SyncTask task = taskRepository.findById(taskId).orElse(null);
            String msg = (reason == null || reason.isBlank()) ? "115账号异常，需要手机验证激活" : reason;
            if (errorCode != null && !errorCode.isBlank()) {
                msg = msg + ", code=" + errorCode;
            }
            if (captchaUrl != null && !captchaUrl.isBlank()) {
                msg = msg + ", captchaUrl=" + captchaUrl;
            }
            recordHistory(
                    taskId,
                    SyncHistory.OperationType.ACCOUNT_ISSUE_PAUSE,
                    task != null ? task.getTaskName() : String.valueOf(taskId),
                    task != null ? task.getLocalPath() : null,
                    task != null ? task.getCloudPath() : null,
                    null,
                    SyncHistory.OperationStatus.SKIPPED,
                    msg,
                    0
            );
        } catch (Exception ignored) {
        }
    }

    public SyncHistoryCloudInfo resolveCloudInfo(Long taskId) {
        if (taskId == null) return null;
        if (taskId == 0) {
            return new SyncHistoryCloudInfo(StorageProvider.CLOUD115, null);
        }
        return taskCloudInfoCache.get(taskId, id -> {
            try {
                SyncTask task = taskRepository.findById(id).orElse(null);
                if (task == null) return new SyncHistoryCloudInfo(StorageProvider.CLOUD115, null);
                String type = task.getCloudAccountType();
                if (type == null || type.isBlank()) {
                    Long legacyId = task.getCloudAccountId();
                    if (legacyId == null) type = "CLOUD115";
                    else if (Long.valueOf(-1L).equals(legacyId)) type = "BAIDU_PAN";
                    else type = "OBJECT_STORAGE";
                }
                if ("BAIDU_PAN".equalsIgnoreCase(type)) return new SyncHistoryCloudInfo(StorageProvider.BAIDU_PAN, task.getCloudAccountId());
                if ("OBJECT_STORAGE".equalsIgnoreCase(type)) {
                    Long cloudAccountId = task.getCloudAccountId();
                    if (cloudAccountId == null) return new SyncHistoryCloudInfo(null, null);
                    CloudAccount account = cloudAccountService.getRequired(cloudAccountId);
                    return new SyncHistoryCloudInfo(account.getProvider(), cloudAccountId);
                }
                return new SyncHistoryCloudInfo(StorageProvider.CLOUD115, task.getCloudAccountId());
            } catch (Exception e) {
                return new SyncHistoryCloudInfo(StorageProvider.CLOUD115, null);
            }
        });
    }

    public boolean isCloud115AccountIssue(Throwable e) {
        Throwable cur = e;
        while (cur != null) {
            if (cur instanceof com.synccloud.filesync.exception.Cloud115AccountIssueException) return true;
            cur = cur.getCause();
        }
        return false;
    }

    public String buildTaskRunMessage(String error, LocalDateTime nextSyncTime) {
        String base = null;
        if (error != null && !error.isBlank()) {
            base = "error=" + error;
        }
        if (nextSyncTime == null) return base;
        String nextPart = "nextSyncTime=" + nextSyncTime;
        if (base == null) return nextPart;
        return base + "; " + nextPart;
    }
}
