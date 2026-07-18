package com.synccloud.filesync.service;

import com.synccloud.filesync.dto.Cloud115AccountIssueStatusDTO;
import com.synccloud.filesync.client.QBittorrentApiClient;
import com.synccloud.filesync.entity.SyncTask;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

@Component
public class AlertContentBuilder {
    private static final DateTimeFormatter DT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    public AlertContent buildCloud115BlockedContent(Cloud115AccountIssueStatusDTO status) {
        String title = "【故障】115账号异常/需要验证";
        StringBuilder sb = new StringBuilder();
        sb.append("检测到 115 账号异常（可能需要手机验证/激活），系统已暂停所有 115 相关任务。\n\n");
        if (status != null) {
            if (status.getReason() != null && !status.getReason().isBlank()) {
                sb.append("原因: ").append(status.getReason()).append('\n');
            }
            if (status.getErrorCode() != null && !status.getErrorCode().isBlank()) {
                sb.append("错误码: ").append(status.getErrorCode()).append('\n');
            }
            if (status.getCaptchaUrl() != null && !status.getCaptchaUrl().isBlank()) {
                sb.append("验证链接: ").append(status.getCaptchaUrl()).append('\n');
            }
            if (status.getDetectedAt() != null) {
                sb.append("检测时间: ").append(formatDateTime(status.getDetectedAt())).append('\n');
            }
            if (status.getPausedTasks() != null && !status.getPausedTasks().isEmpty()) {
                sb.append("暂停任务: ").append(String.join(", ", status.getPausedTasks())).append('\n');
            }
        }
        sb.append("\n请在手机 115 App 内完成验证/激活后，在系统设置页面点击\"已完成验证，继续运行\"。");
        return new AlertContent(title, sb.toString());
    }

    public AlertContent buildCloud115ClearedContent(Cloud115AccountIssueStatusDTO previousStatus) {
        String title = "【恢复】115账号异常已解除";
        StringBuilder sb = new StringBuilder();
        sb.append("115 账号异常状态已解除，系统将尝试恢复之前暂停的任务。\n\n");
        if (previousStatus != null) {
            if (previousStatus.getDetectedAt() != null) {
                sb.append("上次检测时间: ").append(formatDateTime(previousStatus.getDetectedAt())).append('\n');
            }
            if (previousStatus.getErrorCode() != null && !previousStatus.getErrorCode().isBlank()) {
                sb.append("上次错误码: ").append(previousStatus.getErrorCode()).append('\n');
            }
            if (previousStatus.getReason() != null && !previousStatus.getReason().isBlank()) {
                sb.append("上次原因: ").append(previousStatus.getReason()).append('\n');
            }
            if (previousStatus.getResumedTasks() != null && !previousStatus.getResumedTasks().isEmpty()) {
                sb.append("恢复任务: ").append(String.join(", ", previousStatus.getResumedTasks())).append('\n');
            }
        }
        return new AlertContent(title, sb.toString());
    }

    public AlertContent buildTokenRefreshContent(boolean success, String message) {
        String title = success ? "【通知】115 Token刷新成功" : "【警告】115 Token刷新失败";
        StringBuilder sb = new StringBuilder();
        sb.append("115 Access Token 刷新").append(success ? "成功" : "失败").append("。\n\n");
        sb.append("详情: ").append(message);
        return new AlertContent(title, sb.toString());
    }

    public AlertContent buildNetworkStatusContent(boolean online, long offlineDurationMs) {
        String title = online ? "【恢复】网络状态已恢复在线" : "【警告】网络状态已离线";
        StringBuilder sb = new StringBuilder();
        if (online) {
            sb.append("网络状态已恢复为在线。\n\n");
            if (offlineDurationMs > 0) {
                sb.append("离线时长: ").append(formatDuration(offlineDurationMs));
            }
        } else {
            sb.append("检测到网络离线。");
        }
        return new AlertContent(title, sb.toString());
    }

    public AlertContent buildRateLimitTriggeredContent(String provider, String accountName, long waitSeconds, String reason, List<String> impactedItems, Integer pendingCount) {
        String p = providerDisplay(provider);
        String title = "【警告】API风控触发 - " + (accountName == null || accountName.isBlank() ? p : (p + "/" + accountName));
        StringBuilder sb = new StringBuilder();
        sb.append("检测到 API 风控触发，系统将暂停/排队相关请求。\n\n");
        if (p != null && !p.isBlank()) {
            sb.append("账户类型: ").append(p).append('\n');
        }
        if (accountName != null && !accountName.isBlank()) {
            sb.append("账户名称: ").append(accountName).append('\n');
        }
        if (reason != null && !reason.isBlank()) {
            sb.append("原因: ").append(reason).append('\n');
        }
        if (waitSeconds > 0) {
            sb.append("预计等待: ").append(waitSeconds).append(" 秒");
        }
        if (pendingCount != null && pendingCount > 0) {
            sb.append('\n').append("受影响请求数: ").append(pendingCount);
        }
        if (impactedItems != null && !impactedItems.isEmpty()) {
            sb.append("\n\n受影响请求示例:\n");
            int i = 0;
            for (String it : impactedItems) {
                if (it == null || it.isBlank()) continue;
                sb.append("- ").append(it.trim()).append('\n');
                i++;
                if (i >= 10) break;
            }
        }
        return new AlertContent(title, sb.toString());
    }

    public AlertContent buildRateLimitClearedContent(String provider, String accountName, List<String> impactedItems, Integer pendingCount) {
        String p = providerDisplay(provider);
        String title = "【恢复】API风控已解除 - " + (accountName == null || accountName.isBlank() ? p : (p + "/" + accountName));
        StringBuilder sb = new StringBuilder();
        sb.append("API 风控已解除，系统将恢复相关请求/任务。\n\n");
        if (p != null && !p.isBlank()) {
            sb.append("账户类型: ").append(p).append('\n');
        }
        if (accountName != null && !accountName.isBlank()) {
            sb.append("账户名称: ").append(accountName);
        }
        if (pendingCount != null && pendingCount > 0) {
            sb.append('\n').append("待处理请求剩余: ").append(pendingCount);
        }
        if (impactedItems != null && !impactedItems.isEmpty()) {
            sb.append("\n\n近期受影响请求:\n");
            int i = 0;
            for (String it : impactedItems) {
                if (it == null || it.isBlank()) continue;
                sb.append("- ").append(it.trim()).append('\n');
                i++;
                if (i >= 10) break;
            }
        }
        return new AlertContent(title, sb.toString());
    }

    public AlertContent buildSyncTaskFailedContent(SyncTask task, String errorMessage, LocalDateTime nextSyncTime) {
        String title = "【故障】同步任务失败 - " + (task.getTaskName() != null ? task.getTaskName() : String.valueOf(task.getId()));
        StringBuilder sb = new StringBuilder();
        sb.append("检测到同步任务执行失败。\n\n");
        sb.append("任务ID: ").append(task.getId()).append('\n');
        sb.append("任务名称: ").append(task.getTaskName()).append('\n');
        if (task.getSyncDirection() != null) {
            sb.append("同步方向: ").append(task.getSyncDirection()).append('\n');
        }
        if (task.getCloudPath() != null) {
            sb.append("云端路径: ").append(task.getCloudPath()).append('\n');
        }
        if (task.getLocalPath() != null) {
            sb.append("本地路径: ").append(task.getLocalPath()).append('\n');
        }
        if (errorMessage != null && !errorMessage.isBlank()) {
            sb.append("错误信息: ").append(errorMessage).append('\n');
        }
        if (nextSyncTime != null) {
            sb.append("下次同步时间: ").append(formatDateTime(nextSyncTime));
        }
        return new AlertContent(title, sb.toString());
    }

    public AlertContent buildQBittorrentAddTorrentContent(boolean success, Long accountId, String url, String savePath, String category, String errorMessage) {
        String title = success ? "【通知】BT任务添加成功" : "【故障】BT任务添加失败";
        StringBuilder sb = new StringBuilder();
        sb.append(success ? "qBittorrent 已接收新的下载任务。\n\n" : "qBittorrent 添加下载任务失败。\n\n");
        if (accountId != null) sb.append("账户ID: ").append(accountId).append('\n');
        if (category != null && !category.isBlank()) sb.append("分类: ").append(category).append('\n');
        if (savePath != null && !savePath.isBlank()) sb.append("保存路径: ").append(savePath).append('\n');
        if (url != null && !url.isBlank()) sb.append("来源: ").append(url).append('\n');
        if (!success && errorMessage != null && !errorMessage.isBlank()) sb.append("失败原因: ").append(errorMessage).append('\n');
        return new AlertContent(title, sb.toString());
    }

    public AlertContent buildQBittorrentTorrentCompletedContent(Long accountId, String accountName, QBittorrentApiClient.TorrentInfo torrent) {
        String name = torrent != null && torrent.getName() != null ? torrent.getName() : (torrent != null ? torrent.getHash() : "");
        String title = "【完成】BT下载完成 - " + name;
        StringBuilder sb = new StringBuilder();
        sb.append("检测到 BT 任务下载完成。\n\n");
        if (accountName != null && !accountName.isBlank()) {
            sb.append("账户: ").append(accountName).append('\n');
        } else if (accountId != null) {
            sb.append("账户ID: ").append(accountId).append('\n');
        }
        if (torrent != null) {
            if (torrent.getHash() != null) sb.append("任务Hash: ").append(torrent.getHash()).append('\n');
            if (torrent.getCategory() != null && !torrent.getCategory().isBlank()) sb.append("分类: ").append(torrent.getCategory()).append('\n');
            if (torrent.getSavePath() != null && !torrent.getSavePath().isBlank()) sb.append("保存路径: ").append(torrent.getSavePath()).append('\n');
            if (torrent.getContentPath() != null && !torrent.getContentPath().isBlank()) sb.append("内容路径: ").append(torrent.getContentPath()).append('\n');
            if (torrent.getSize() != null) sb.append("大小: ").append(formatBytes(torrent.getSize())).append('\n');
        }
        return new AlertContent(title, sb.toString());
    }

    public AlertContent buildQBittorrentTorrentFailedContent(Long accountId, String accountName, QBittorrentApiClient.TorrentInfo torrent, String reason) {
        String name = torrent != null && torrent.getName() != null ? torrent.getName() : (torrent != null ? torrent.getHash() : "");
        String title = "【故障】BT任务异常 - " + name;
        StringBuilder sb = new StringBuilder();
        sb.append("检测到 BT 任务异常。\n\n");
        if (accountName != null && !accountName.isBlank()) {
            sb.append("账户: ").append(accountName).append('\n');
        } else if (accountId != null) {
            sb.append("账户ID: ").append(accountId).append('\n');
        }
        if (torrent != null) {
            if (torrent.getHash() != null) sb.append("任务Hash: ").append(torrent.getHash()).append('\n');
            if (torrent.getState() != null) sb.append("状态: ").append(torrent.getState()).append('\n');
            if (torrent.getCategory() != null && !torrent.getCategory().isBlank()) sb.append("分类: ").append(torrent.getCategory()).append('\n');
            if (torrent.getSavePath() != null && !torrent.getSavePath().isBlank()) sb.append("保存路径: ").append(torrent.getSavePath()).append('\n');
            if (torrent.getContentPath() != null && !torrent.getContentPath().isBlank()) sb.append("内容路径: ").append(torrent.getContentPath()).append('\n');
        }
        if (reason != null && !reason.isBlank()) sb.append("失败原因: ").append(reason).append('\n');
        sb.append("\n建议：打开BT下载页面的“qB日志”查看具体报错。");
        return new AlertContent(title, sb.toString());
    }

    private String formatBytes(Long bytes) {
        if (bytes == null) return "";
        double b = bytes.doubleValue();
        if (b <= 0) return "0 B";
        String[] units = {"B", "KB", "MB", "GB", "TB"};
        int idx = 0;
        while (b >= 1024 && idx < units.length - 1) {
            b /= 1024.0;
            idx++;
        }
        if (idx == 0) return String.format("%.0f %s", b, units[idx]);
        return String.format("%.2f %s", b, units[idx]);
    }

    private String formatDuration(long durationMs) {
        long seconds = durationMs / 1000;
        if (seconds < 60) {
            return seconds + "秒";
        }
        if (seconds < 3600) {
            return (seconds / 60) + "分" + (seconds % 60) + "秒";
        }
        return (seconds / 3600) + "小时" + ((seconds % 3600) / 60) + "分";
    }

    private String formatDateTime(LocalDateTime t) {
        if (t == null) return null;
        try {
            return DT.format(t);
        } catch (Exception ignored) {
            return String.valueOf(t);
        }
    }

    private String providerDisplay(String provider) {
        if (provider == null) return null;
        String p = provider.trim();
        if (p.isEmpty()) return p;
        switch (p.toUpperCase()) {
            case "CLOUD115":
                return "115网盘";
            case "BAIDU_PAN":
                return "百度网盘";
            case "OBJECT_STORAGE":
                return "对象存储";
            case "ALIYUN_OSS":
                return "阿里云OSS";
            case "TENCENT_COS":
                return "腾讯云COS";
            case "AWS_S3":
                return "AWS S3";
            default:
                return provider;
        }
    }

    public static class AlertContent {
        private final String title;
        private final String message;

        public AlertContent(String title, String message) {
            this.title = title;
            this.message = message;
        }

        public String getTitle() {
            return title;
        }

        public String getMessage() {
            return message;
        }
    }
}
