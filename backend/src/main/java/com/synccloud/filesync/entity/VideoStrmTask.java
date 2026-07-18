package com.synccloud.filesync.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Entity
@Table(name = "video_strm_task")
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class VideoStrmTask {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String taskName;

    private Long cloudAccountId;

    @Column(name = "root_path")
    private String rootPath;

    @Column(nullable = false)
    private String outputBasePath;

    @Column(name = "include_sub_directories")
    @Builder.Default
    private Boolean recursive = true;

    @Builder.Default
    private Integer concurrency = 5;

    private String cronExpression;

    @Column(name = "schedule_enabled")
    @Builder.Default
    private Boolean enabled = false;

    @Column(name = "delete_cloud_when_strm_missing")
    @Builder.Default
    private Boolean deleteCloudWhenStrmMissing = false;

    @Column(name = "delete_strm_when_cloud_missing")
    @Builder.Default
    private Boolean deleteStrmWhenCloudMissing = true;

    @Transient
    private Boolean deleteLinkEnabled;

    @Column(name = "realtime_watch_enabled")
    @Builder.Default
    private Boolean realTimeWatchEnabled = true;

    @Column(name = "url_expiry_hours")
    @Builder.Default
    private Integer urlExpiryHours = 240;

    @Column(name = "probe_enabled")
    @Builder.Default
    private Boolean probeEnabled = false;

    @Column(name = "probe_interval_minutes")
    @Builder.Default
    private Integer probeIntervalMinutes = 30;

    @Column(name = "probe_last_run_at")
    private LocalDateTime probeLastRunAt;

    @Builder.Default
    private Boolean embyRefreshEnabled = false;

    private Long embyAccountId;

    private String embyServerUrl;

    @Column(columnDefinition = "TEXT")
    private String embyApiKey;

    private String embyRefreshMode;

    @Column(columnDefinition = "TEXT")
    private String embyLibraryIds;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    @Column(name = "generate_mode")
    @Builder.Default
    private String generateMode = "FULL";

    @Column(name = "refresh_mode")
    @Builder.Default
    private String refreshMode = "FAILED_ONLY";

    @Column(name = "refresh_cron_expression")
    private String refreshCronExpression;

    @Column(name = "playback_failed_seconds")
    @Builder.Default
    private Integer playbackFailedSeconds = 5;

    @Column(name = "webhook_enabled")
    @Builder.Default
    private Boolean webhookEnabled = false;

    @Column(name = "redirect_enabled")
    @Builder.Default
    private Boolean redirectEnabled = true;

    @Column(name = "redirect_base_url")
    private String redirectBaseUrl;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
        updatedAt = LocalDateTime.now();
        if (concurrency == null) concurrency = 5;
        if (urlExpiryHours == null) urlExpiryHours = 240;
        if (recursive == null) recursive = true;
        if (enabled == null) enabled = false;
        if (realTimeWatchEnabled == null) realTimeWatchEnabled = true;
        if (probeEnabled == null) probeEnabled = false;
        if (probeIntervalMinutes == null) probeIntervalMinutes = 30;
        if (embyRefreshEnabled == null) embyRefreshEnabled = false;
        if (deleteCloudWhenStrmMissing == null) deleteCloudWhenStrmMissing = false;
        if (deleteStrmWhenCloudMissing == null) deleteStrmWhenCloudMissing = true;
        if (generateMode == null) generateMode = "FULL";
        if (refreshMode == null) refreshMode = "FAILED_ONLY";
        if (playbackFailedSeconds == null) playbackFailedSeconds = 5;
        if (webhookEnabled == null) webhookEnabled = false;
        if (redirectEnabled == null) redirectEnabled = true;
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    public Boolean getDeleteLinkEnabled() {
        return deleteCloudWhenStrmMissing;
    }

    public void setDeleteLinkEnabled(Boolean deleteLinkEnabled) {
        this.deleteLinkEnabled = deleteLinkEnabled;
        this.deleteCloudWhenStrmMissing = deleteLinkEnabled;
        this.deleteStrmWhenCloudMissing = deleteLinkEnabled;
    }

    public void setUrlExpiryDays(Integer urlExpiryDays) {
        if (urlExpiryDays == null || urlExpiryDays <= 0) return;
        if (this.urlExpiryHours == null || this.urlExpiryHours <= 0) {
            this.urlExpiryHours = urlExpiryDays * 24;
        }
    }
}
