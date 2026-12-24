package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.repository.CrawlerTaskRepository;
import com.synccloud.filesync.repository.DuplicateTaskRepository;
import com.synccloud.filesync.repository.SyncTaskRepository;
import com.synccloud.filesync.repository.VideoStrmTaskRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.quartz.CronTrigger;
import org.quartz.Scheduler;
import org.quartz.Trigger;
import org.quartz.TriggerKey;
import org.quartz.impl.matchers.GroupMatcher;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@RestController
@RequestMapping({"/scheduler", "/api/scheduler"})
@RequiredArgsConstructor
public class SchedulerController {
    private final Scheduler scheduler;
    private final SyncTaskRepository syncTaskRepository;
    private final VideoStrmTaskRepository videoStrmTaskRepository;
    private final DuplicateTaskRepository duplicateTaskRepository;
    private final CrawlerTaskRepository crawlerTaskRepository;

    @GetMapping("/status")
    public ApiResponse<Map<String, Object>> status() {
        Map<String, Object> out = new HashMap<>();

        out.put("quartz", quartzInfo());
        out.put("counts", counts());
        out.put("triggers", listAllTriggers());

        return ApiResponse.success(out);
    }

    private Map<String, Object> quartzInfo() {
        Map<String, Object> q = new HashMap<>();
        try {
            q.put("schedulerName", scheduler.getSchedulerName());
            q.put("schedulerInstanceId", scheduler.getSchedulerInstanceId());
            q.put("started", scheduler.isStarted());
            q.put("standbyMode", scheduler.isInStandbyMode());
            q.put("shutdown", scheduler.isShutdown());
        } catch (Exception e) {
            q.put("error", e.getMessage());
        }
        return q;
    }

    private Map<String, Object> counts() {
        Map<String, Object> c = new HashMap<>();
        try {
            c.put("syncEnabled", syncTaskRepository.findByEnabledTrue().size());
        } catch (Exception e) {
            c.put("syncEnabled", -1);
        }
        try {
            c.put("videoStrmEnabled", videoStrmTaskRepository.findByEnabledTrue().size());
        } catch (Exception e) {
            c.put("videoStrmEnabled", -1);
        }
        try {
            c.put("duplicateEnabled", duplicateTaskRepository.findByScheduleEnabledTrue().size());
        } catch (Exception e) {
            c.put("duplicateEnabled", -1);
        }
        try {
            c.put("crawlerEnabled", crawlerTaskRepository.findByScheduleEnabledTrue().size());
        } catch (Exception e) {
            c.put("crawlerEnabled", -1);
        }

        int syncScheduled = countJobsInGroup("sync-jobs");
        int videoStrmScheduled = countJobsInGroup("video-strm-jobs");
        int duplicateScheduled = countJobsInGroup("duplicate-jobs");
        int crawlerScheduled = countJobsInGroup("crawler-jobs");
        c.put("syncScheduled", syncScheduled);
        c.put("videoStrmScheduled", videoStrmScheduled);
        c.put("duplicateScheduled", duplicateScheduled);
        c.put("crawlerScheduled", crawlerScheduled);
        return c;
    }

    private int countJobsInGroup(String group) {
        try {
            return scheduler.getJobKeys(GroupMatcher.jobGroupEquals(group)).size();
        } catch (Exception e) {
            return -1;
        }
    }

    private List<Map<String, Object>> listAllTriggers() {
        List<Map<String, Object>> items = new ArrayList<>();
        try {
            for (String group : scheduler.getTriggerGroupNames()) {
                for (TriggerKey tk : scheduler.getTriggerKeys(GroupMatcher.triggerGroupEquals(group))) {
                    Trigger t = scheduler.getTrigger(tk);
                    if (t == null) continue;
                    Map<String, Object> row = new HashMap<>();
                    row.put("triggerKey", tk.getName());
                    row.put("triggerGroup", tk.getGroup());
                    row.put("jobKey", t.getJobKey() != null ? t.getJobKey().getName() : null);
                    row.put("jobGroup", t.getJobKey() != null ? t.getJobKey().getGroup() : null);
                    row.put("state", safeTriggerState(tk));
                    row.put("nextFireTime", toLocalDateTime(t.getNextFireTime()));
                    row.put("previousFireTime", toLocalDateTime(t.getPreviousFireTime()));
                    if (t instanceof CronTrigger ct) {
                        row.put("cron", ct.getCronExpression());
                    }
                    items.add(row);
                }
            }
        } catch (Exception e) {
            log.warn("获取Quartz触发器列表失败: {}", e.getMessage());
        }
        return items;
    }

    private String safeTriggerState(TriggerKey tk) {
        try {
            return String.valueOf(scheduler.getTriggerState(tk));
        } catch (Exception e) {
            return "UNKNOWN";
        }
    }

    private String toLocalDateTime(java.util.Date date) {
        if (date == null) return null;
        LocalDateTime t = LocalDateTime.ofInstant(date.toInstant(), ZoneId.systemDefault());
        return t.toString();
    }
}

