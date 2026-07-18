package com.synccloud.filesync.service;

import com.synccloud.filesync.dto.Cloud115AccountIssueStatusDTO;
import com.synccloud.filesync.client.QBittorrentApiClient;
import com.synccloud.filesync.entity.NotificationEmailConfig;
import com.synccloud.filesync.entity.SyncTask;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class EmailAlertNotificationService {
    private final NotificationEmailConfigService configService;
    private final SmtpEmailSender emailSender;
    private final RobotNotificationService robotNotificationService;
    private final AlertContentBuilder contentBuilder;

    public void notifyCloud115IssueBlocked(Cloud115AccountIssueStatusDTO status) {
        AlertContentBuilder.AlertContent content = contentBuilder.buildCloud115BlockedContent(status);
        safeSend(content.getTitle(), content.getMessage());
    }

    public void notifyCloud115IssueCleared(Cloud115AccountIssueStatusDTO previousStatus) {
        AlertContentBuilder.AlertContent content = contentBuilder.buildCloud115ClearedContent(previousStatus);
        safeSend(content.getTitle(), content.getMessage());
    }

    public void notifyTokenRefresh(boolean success, String message) {
        AlertContentBuilder.AlertContent content = contentBuilder.buildTokenRefreshContent(success, message);
        safeSend(content.getTitle(), content.getMessage());
    }

    public void notifyNetworkStatusChanged(boolean online, long offlineDurationMs) {
        AlertContentBuilder.AlertContent content = contentBuilder.buildNetworkStatusContent(online, offlineDurationMs);
        safeSend(content.getTitle(), content.getMessage());
    }

    public void notifyRateLimitTriggered(String provider, String accountName, long waitSeconds, String reason) {
        notifyRateLimitTriggered(provider, accountName, waitSeconds, reason, null, null);
    }

    public void notifyRateLimitTriggered(String provider, String accountName, long waitSeconds, String reason, List<String> impactedItems, Integer pendingCount) {
        AlertContentBuilder.AlertContent content = contentBuilder.buildRateLimitTriggeredContent(provider, accountName, waitSeconds, reason, impactedItems, pendingCount);
        safeSend(content.getTitle(), content.getMessage());
    }

    public void notifyRateLimitCleared(String provider, String accountName) {
        notifyRateLimitCleared(provider, accountName, null, null);
    }

    public void notifyRateLimitCleared(String provider, String accountName, List<String> impactedItems, Integer pendingCount) {
        AlertContentBuilder.AlertContent content = contentBuilder.buildRateLimitClearedContent(provider, accountName, impactedItems, pendingCount);
        safeSend(content.getTitle(), content.getMessage());
    }

    public void notifySyncTaskFailed(SyncTask task, String errorMessage, LocalDateTime nextSyncTime) {
        if (task == null) return;
        NotificationEmailConfig cfg = configService.getOrCreate();
        if (!Boolean.TRUE.equals(cfg.getEnabled())) return;
        if (!Boolean.TRUE.equals(cfg.getTaskFailureNotifyEnabled())) return;

        AlertContentBuilder.AlertContent content = contentBuilder.buildSyncTaskFailedContent(task, errorMessage, nextSyncTime);
        safeSend(content.getTitle(), content.getMessage());
    }

    public void notifyQBittorrentAddTorrent(boolean success, Long accountId, String url, String savePath, String category, String errorMessage) {
        AlertContentBuilder.AlertContent content = contentBuilder.buildQBittorrentAddTorrentContent(success, accountId, url, savePath, category, errorMessage);
        safeSend(content.getTitle(), content.getMessage());
    }

    public void notifyQBittorrentTorrentCompleted(Long accountId, String accountName, QBittorrentApiClient.TorrentInfo torrent) {
        AlertContentBuilder.AlertContent content = contentBuilder.buildQBittorrentTorrentCompletedContent(accountId, accountName, torrent);
        safeSend(content.getTitle(), content.getMessage());
    }

    public void notifyQBittorrentTorrentFailed(Long accountId, String accountName, QBittorrentApiClient.TorrentInfo torrent, String reason) {
        AlertContentBuilder.AlertContent content = contentBuilder.buildQBittorrentTorrentFailedContent(accountId, accountName, torrent, reason);
        safeSend(content.getTitle(), content.getMessage());
    }

    private void safeSend(String title, String message) {
        String nowText = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").format(LocalDateTime.now());
        String fullMessage = message + "\n\n发送时间: " + nowText;
        
        try {
            NotificationEmailConfig cfg = configService.getOrCreate();
            if (Boolean.TRUE.equals(cfg.getEnabled()) && isInNotifyTime(cfg.getNotifyStartTime(), cfg.getNotifyEndTime())) {
                if (checkNotifyInterval(cfg.getLastNotifyTime(), cfg.getNotifyIntervalMinutes())) {
                    SmtpEmailSender.SmtpEmailSenderConfig senderConfig = configService.toSenderConfig(cfg);
                    emailSender.send(senderConfig, title, fullMessage);
                    configService.markNotifiedNow();
                }
            }
        } catch (Exception e) {
            log.warn("告警邮件发送失败: {}", e.getMessage());
        }
        
        try {
            robotNotificationService.notifyAllEnabled(title, fullMessage);
        } catch (Exception e) {
            log.warn("机器人通知发送失败: {}", e.getMessage());
        }
    }

    private boolean isInNotifyTime(LocalTime start, LocalTime end) {
        if (start == null || end == null) return true;
        LocalTime now = LocalTime.now();
        if (start.equals(end)) return true;
        if (start.isBefore(end)) {
            return !now.isBefore(start) && !now.isAfter(end);
        }
        return !now.isBefore(start) || !now.isAfter(end);
    }

    private boolean checkNotifyInterval(LocalDateTime lastNotifyTime, Integer notifyIntervalMinutes) {
        if (notifyIntervalMinutes == null || notifyIntervalMinutes <= 0) return true;
        if (lastNotifyTime == null) return true;
        return lastNotifyTime.plusMinutes(notifyIntervalMinutes).isBefore(LocalDateTime.now());
    }
}
