package com.synccloud.filesync.service;

import com.synccloud.filesync.dto.VideoStrmProgressDTO;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

@Service
public class VideoStrmProbeProgressService {
    private final Map<Long, ProgressState> states = new ConcurrentHashMap<>();

    public VideoStrmProgressDTO start(Long taskId, String taskName, String phase, int totalFiles, int probeThreads, int refreshThreads) {
        ProgressState st = new ProgressState(taskId, taskName);
        st.status = "RUNNING";
        st.phase = phase;
        st.totalFiles = Math.max(0, totalFiles);
        st.probeThreads = Math.max(1, probeThreads);
        st.refreshThreads = Math.max(1, refreshThreads);
        st.pauseRequested = false;
        states.put(taskId, st);
        return toDto(st);
    }

    public void markPhase(Long taskId, String phase, int totalFiles) {
        ProgressState st = states.get(taskId);
        if (st == null) return;
        st.phase = phase;
        st.totalFiles = Math.max(0, totalFiles);
        st.processedFiles.set(0);
        if ("REFRESHING_URL".equals(phase)) {
            st.refreshOk.set(0);
            st.refreshFailed.set(0);
        }
    }

    public void setCurrentFile(Long taskId, String currentFile) {
        ProgressState st = states.get(taskId);
        if (st == null) return;
        st.currentFile = currentFile;
    }

    public void incProcessed(Long taskId) {
        ProgressState st = states.get(taskId);
        if (st == null) return;
        st.processedFiles.incrementAndGet();
    }

    public void incProbePlayable(Long taskId) {
        ProgressState st = states.get(taskId);
        if (st == null) return;
        st.probePlayable.incrementAndGet();
    }

    public void incProbeUnplayable(Long taskId) {
        ProgressState st = states.get(taskId);
        if (st == null) return;
        st.probeUnplayable.incrementAndGet();
    }

    public void incRefreshOk(Long taskId) {
        ProgressState st = states.get(taskId);
        if (st == null) return;
        st.refreshOk.incrementAndGet();
    }

    public void incRefreshFailed(Long taskId) {
        ProgressState st = states.get(taskId);
        if (st == null) return;
        st.refreshFailed.incrementAndGet();
    }

    public void complete(Long taskId) {
        ProgressState st = states.get(taskId);
        if (st == null) return;
        st.pauseRequested = false;
        st.status = "COMPLETED";
    }

    public void fail(Long taskId, String errorMessage) {
        ProgressState st = states.get(taskId);
        if (st == null) return;
        st.pauseRequested = false;
        st.status = "FAILED";
        st.errorMessage = errorMessage;
    }

    public boolean requestPause(Long taskId) {
        ProgressState st = states.get(taskId);
        if (st == null) return false;
        if (!"RUNNING".equals(st.status)) return false;
        st.pauseRequested = true;
        st.status = "PAUSED";
        return true;
    }

    public boolean requestResume(Long taskId) {
        ProgressState st = states.get(taskId);
        if (st == null) return false;
        if (!"PAUSED".equals(st.status)) return false;
        st.pauseRequested = false;
        st.status = "RUNNING";
        return true;
    }

    public void awaitIfPaused(Long taskId) {
        ProgressState st = states.get(taskId);
        if (st == null) return;
        while (st.pauseRequested) {
            try {
                Thread.sleep(250);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    public VideoStrmProgressDTO get(Long taskId) {
        ProgressState st = states.get(taskId);
        if (st == null) return null;
        return toDto(st);
    }

    public List<VideoStrmProgressDTO> getAllRunning() {
        return states.values().stream()
                .filter(s -> "RUNNING".equals(s.status) || "PAUSED".equals(s.status))
                .sorted(Comparator.comparingLong(s -> s.taskId))
                .map(this::toDto)
                .toList();
    }

    private VideoStrmProgressDTO toDto(ProgressState st) {
        int processed = st.processedFiles.get();
        int total = Math.max(0, st.totalFiles);
        double percent = total > 0 ? (processed * 100.0 / total) : 0.0;
        if (percent < 0) percent = 0;
        if (percent > 100) percent = 100;

        return VideoStrmProgressDTO.builder()
                .taskId(st.taskId)
                .taskName(st.taskName)
                .currentFile(st.currentFile)
                .processedFiles(processed)
                .totalFiles(total)
                .progressPercent(percent)
                .status(st.status)
                .phase(st.phase)
                .errorMessage(st.errorMessage)
                .probeThreads(st.probeThreads)
                .refreshThreads(st.refreshThreads)
                .probePlayable(st.probePlayable.get())
                .probeUnplayable(st.probeUnplayable.get())
                .refreshOk(st.refreshOk.get())
                .refreshFailed(st.refreshFailed.get())
                .build();
    }

    private static class ProgressState {
        final long taskId;
        final String taskName;
        volatile String currentFile;
        volatile int totalFiles;
        final AtomicInteger processedFiles = new AtomicInteger(0);
        volatile String status;
        volatile String phase;
        volatile String errorMessage;
        volatile int probeThreads = 10;
        volatile int refreshThreads = 5;
        final AtomicInteger probePlayable = new AtomicInteger(0);
        final AtomicInteger probeUnplayable = new AtomicInteger(0);
        final AtomicInteger refreshOk = new AtomicInteger(0);
        final AtomicInteger refreshFailed = new AtomicInteger(0);
        volatile boolean pauseRequested;

        ProgressState(long taskId, String taskName) {
            this.taskId = taskId;
            this.taskName = taskName;
        }
    }
}
