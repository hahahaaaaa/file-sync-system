package com.synccloud.filesync.scheduler;

import com.synccloud.filesync.backup.BackupScheduleService;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 备份周期调度任务（独立 Job，不与追更 / 普通采集共用）。
 *
 * <p>每 30 秒检查一次配置是否到点，到点则执行一次周期备份；
 * 是否真正执行由 backup_schedule_config.enabled 与 cron 共同决定（默认关闭）。
 */
@Component
@RequiredArgsConstructor
public class BackupScheduleJob {

    private final BackupScheduleService backupScheduleService;

    @Scheduled(fixedDelayString = "${backup.schedule.tick-ms:30000}", initialDelayString = "${backup.schedule.initial-delay-ms:60000}")
    public void execute() {
        backupScheduleService.tick();
    }
}
