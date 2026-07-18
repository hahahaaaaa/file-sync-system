package com.synccloud.filesync.service.videostrm;

import com.synccloud.filesync.dto.VideoStrmTaskDTO;
import com.synccloud.filesync.entity.OAuthToken;
import com.synccloud.filesync.entity.VideoStrmHistory;
import com.synccloud.filesync.entity.VideoStrmTask;
import com.synccloud.filesync.repository.VideoStrmHistoryRepository;
import com.synccloud.filesync.repository.VideoStrmTaskRepository;
import com.synccloud.filesync.service.CloudAccountService;
import com.synccloud.filesync.service.OAuthService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
public class StrmHistoryService {
    private final VideoStrmHistoryRepository historyRepository;
    private final VideoStrmTaskRepository taskRepository;
    private final CloudAccountService cloudAccountService;
    private final OAuthService oAuthService;

    public void recordHistory(VideoStrmTask task,
                              String operator,
                              VideoStrmHistory.OperationType type,
                              VideoStrmHistory.OperationStatus status,
                              String fileName,
                              String localPath,
                              String cloudPath,
                              Long fileSize,
                              Long durationMs,
                              String errorMessage,
                              String sha1) {
        try {
            historyRepository.save(VideoStrmHistory.builder()
                    .taskId(task.getId())
                    .operationType(type)
                    .status(status)
                    .fileName(fileName)
                    .localPath(localPath)
                    .cloudPath(cloudPath)
                    .fileSize(fileSize)
                    .durationMs(durationMs)
                    .errorMessage(errorMessage)
                    .provider("CLOUD115")
                    .cloudAccountId(task.getCloudAccountId())
                    .sha1(sha1)
                    .operator(operator)
                    .build());
        } catch (Exception e) {
            log.warn("写入video_strm_history失败: {}", e.getMessage());
        }
    }

    public void recordAccountIssuePause(Long taskId, String operator, String errorCode, String captchaUrl) {
        try {
            VideoStrmTask task = taskRepository.findById(taskId).orElse(null);
            if (task == null) return;
            recordHistory(task, operator, VideoStrmHistory.OperationType.ACCOUNT_ISSUE_PAUSE, VideoStrmHistory.OperationStatus.SKIPPED,
                    task.getTaskName(), null, null, null, 0L,
                    buildAccountIssueMessage(errorCode, captchaUrl),
                    null);
        } catch (Exception ignored) {
        }
    }

    public String buildAccountIssueMessage(String errorCode, String captchaUrl) {
        String msg = "115账号异常：请在手机App完成验证/激活后继续";
        if (errorCode != null && !errorCode.isBlank()) msg = msg + ", code=" + errorCode;
        if (captchaUrl != null && !captchaUrl.isBlank()) msg = msg + ", captchaUrl=" + captchaUrl;
        return msg;
    }

    public VideoStrmTaskDTO toTaskDto(VideoStrmTask task) {
        AccountInfo info = resolveCloudAccountInfo(task.getCloudAccountId());
        return VideoStrmTaskDTO.builder()
                .id(task.getId())
                .taskName(task.getTaskName())
                .cloudAccountId(task.getCloudAccountId())
                .cloudAccountDisplayName(info.displayName)
                .cloudAccountProvider(info.provider)
                .rootPath(task.getRootPath())
                .outputBasePath(task.getOutputBasePath())
                .recursive(task.getRecursive())
                .concurrency(task.getConcurrency())
                .cronExpression(task.getCronExpression())
                .enabled(task.getEnabled())
                .deleteCloudWhenStrmMissing(task.getDeleteCloudWhenStrmMissing())
                .deleteStrmWhenCloudMissing(task.getDeleteStrmWhenCloudMissing())
                .deleteLinkEnabled(task.getDeleteLinkEnabled())
                .realTimeWatchEnabled(task.getRealTimeWatchEnabled())
                .urlExpiryHours(task.getUrlExpiryHours())
                .probeEnabled(task.getProbeEnabled())
                .probeIntervalMinutes(task.getProbeIntervalMinutes())
                .probeLastRunAt(task.getProbeLastRunAt())
                .embyRefreshEnabled(task.getEmbyRefreshEnabled())
                .embyAccountId(task.getEmbyAccountId())
                .embyServerUrl(task.getEmbyServerUrl())
                .embyApiKey(task.getEmbyApiKey())
                .embyRefreshMode(task.getEmbyRefreshMode())
                .embyLibraryIds(task.getEmbyLibraryIds())
                .generateMode(task.getGenerateMode())
                .refreshMode(task.getRefreshMode())
                .refreshCronExpression(task.getRefreshCronExpression())
                .playbackFailedSeconds(task.getPlaybackFailedSeconds())
                .webhookEnabled(task.getWebhookEnabled())
                .redirectEnabled(task.getRedirectEnabled())
                .redirectBaseUrl(task.getRedirectBaseUrl())
                .createdAt(task.getCreatedAt())
                .updatedAt(task.getUpdatedAt())
                .build();
    }

    public String resolveCloudAccountDisplayName(Long cloudAccountId) {
        return resolveCloudAccountInfo(cloudAccountId).displayName;
    }

    private AccountInfo resolveCloudAccountInfo(Long cloudAccountId) {
        if (cloudAccountId == null || cloudAccountId == 0L) {
            return new AccountInfo("115-默认账号", "CLOUD115");
        }
        try {
            var accountOpt = cloudAccountService.get(cloudAccountId);
            if (accountOpt.isPresent()) {
                var account = accountOpt.get();
                String provider = account.getProvider() != null ? account.getProvider().name() : "";
                String displayName;
                if (account.getName() != null && !account.getName().isBlank()) {
                    displayName = account.getName();
                } else {
                    displayName = formatAccountName(provider, cloudAccountId);
                }
                return new AccountInfo(displayName, "OBJECT_STORAGE");
            }
            Optional<OAuthToken> tokenOpt = oAuthService.getTokenByDbId(cloudAccountId);
            OAuthToken token = tokenOpt.orElse(null);
            if (token != null) {
                String name = token.getAccountName();
                if (name != null && !name.isBlank()) {
                    return new AccountInfo(name, token.getProvider() != null ? token.getProvider().name() : "CLOUD115");
                }
                String accountId = token.getAccountId();
                return new AccountInfo(accountId != null ? accountId : "115-账号" + cloudAccountId, token.getProvider() != null ? token.getProvider().name() : "CLOUD115");
            }
            return new AccountInfo("115-账号" + cloudAccountId, "CLOUD115");
        } catch (Exception e) {
            return new AccountInfo("115-账号" + cloudAccountId, "CLOUD115");
        }
    }

    private record AccountInfo(String displayName, String provider) {}

    private String formatAccountName(String provider, Long cloudAccountId) {
        if (provider.contains("115") || provider.isEmpty()) {
            return "115-账号" + cloudAccountId;
        } else if (provider.contains("ALIYUN")) {
            return "阿里云OSS-账号" + cloudAccountId;
        } else if (provider.contains("TENCENT")) {
            return "腾讯云COS-账号" + cloudAccountId;
        } else if (provider.contains("AWS")) {
            return "AWS-S3-账号" + cloudAccountId;
        } else if (provider.contains("BAIDU")) {
            return "百度网盘-账号" + cloudAccountId;
        }
        return provider + "-账号" + cloudAccountId;
    }
}
