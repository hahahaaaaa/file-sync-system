package com.synccloud.filesync.scheduler;

import com.synccloud.filesync.service.FollowMonitorService;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 追更监听调度任务（独立 Job）：按每隔一分钟检查一次，由每个订阅自己的 cron 决定是否到期。
 *
 * <p>与备份周期、普通采集三者互不共用调度任务（S8 / NFR-10）。
 */
@Component
@RequiredArgsConstructor
public class FollowMonitorJob {

    private final FollowMonitorService followMonitorService;

    @Scheduled(fixedDelayString = "${follow.monitor.tick-ms:60000}",
            initialDelayString = "${follow.monitor.initial-delay-ms:120000}")
    public void execute() {
        followMonitorService.tick();
    }
}
