package com.synccloud.filesync.service;

import com.synccloud.filesync.dto.SyncProgressDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
@RequiredArgsConstructor
public class SyncProgressEsPublisher {
    private static final long MIN_INTERVAL_MS = 5000;

    private final ElasticsearchLogService elasticsearchLogService;
    private final ConcurrentHashMap<Long, Snapshot> snapshots = new ConcurrentHashMap<>();

    public void publish(SyncProgressDTO progress) {
        if (progress == null || progress.getTaskId() == null) return;
        if (!elasticsearchLogService.isEnabled()) return;

        long now = System.currentTimeMillis();
        long taskId = progress.getTaskId();
        Snapshot prev = snapshots.computeIfAbsent(taskId, k -> new Snapshot());

        int percentInt = (int) Math.floor(progress.getProgressPercent());
        String phase = safe(progress.getPhase());
        String status = safe(progress.getStatus());

        boolean phaseChanged = !phase.equals(prev.phase);
        boolean statusChanged = !status.equals(prev.status);
        boolean percentChanged = percentInt != prev.percentInt;
        boolean intervalReached = now - prev.lastSentMs >= MIN_INTERVAL_MS;

        if (!(phaseChanged || statusChanged || percentChanged || intervalReached)) {
            return;
        }

        prev.lastSentMs = now;
        prev.phase = phase;
        prev.status = status;
        prev.percentInt = percentInt;

        Map<String, Object> extra = new HashMap<>();
        extra.put("category", "PROGRESS");
        extra.put("taskId", progress.getTaskId());
        extra.put("taskName", progress.getTaskName());
        extra.put("status", progress.getStatus());
        extra.put("phase", progress.getPhase());
        extra.put("currentFile", progress.getCurrentFile());
        extra.put("processedFiles", progress.getProcessedFiles());
        extra.put("totalFiles", progress.getTotalFiles());
        extra.put("progressPercent", progress.getProgressPercent());
        extra.put("transferSpeed", progress.getTransferSpeed());
        extra.put("totalBytes", progress.getTotalBytes());
        extra.put("transferredBytes", progress.getTransferredBytes());
        extra.put("estimatedTime", progress.getEstimatedTime());
        extra.put("fetchedDetails", progress.getFetchedDetails());
        extra.put("totalToFetch", progress.getTotalToFetch());
        extra.put("fetchPhase", progress.getFetchPhase());
        extra.put("activeDownloads", progress.getActiveDownloads());
        extra.put("downloadThreads", progress.getDownloadThreads());

        String message = "任务进度 " + progress.getTaskId() + " " + percentInt + "% " + phase + " " + status;
        elasticsearchLogService.logInfo("PROGRESS", message, extra);

        if (!"RUNNING".equalsIgnoreCase(status) && !"".equals(status)) {
            snapshots.remove(taskId);
        }
    }

    private String safe(String s) {
        return s == null ? "" : s;
    }

    private static class Snapshot {
        private long lastSentMs = 0L;
        private int percentInt = -1;
        private String phase = "";
        private String status = "";
    }
}

