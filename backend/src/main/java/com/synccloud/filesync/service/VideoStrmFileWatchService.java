package com.synccloud.filesync.service;

import com.synccloud.filesync.client.Cloud115ApiClient;
import com.synccloud.filesync.config.VideoStrmProperties;
import com.synccloud.filesync.entity.VideoStrmHistory;
import com.synccloud.filesync.entity.VideoStrmMapping;
import com.synccloud.filesync.entity.VideoStrmTask;
import com.synccloud.filesync.repository.VideoStrmHistoryRepository;
import com.synccloud.filesync.repository.VideoStrmMappingRepository;
import com.synccloud.filesync.repository.VideoStrmTaskRepository;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
@RequiredArgsConstructor
public class VideoStrmFileWatchService {
    private final VideoStrmTaskRepository taskRepository;
    private final VideoStrmMappingRepository mappingRepository;
    private final VideoStrmHistoryRepository historyRepository;
    private final Cloud115ApiClient apiClient;
    private final VideoStrmProperties properties;

    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(2);
    private final Map<Long, WatchContext> contexts = new ConcurrentHashMap<>();

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        try {
            List<VideoStrmTask> tasks = taskRepository.findByRealTimeWatchEnabledTrue();
            for (VideoStrmTask t : tasks) {
                if (Boolean.TRUE.equals(t.getRealTimeWatchEnabled())) {
                    startOrUpdateWatch(t.getId());
                }
            }
        } catch (Exception e) {
            log.error("初始化STRM实时文件监控失败（忽略以保证应用启动）", e);
        }
    }

    @PreDestroy
    public void shutdown() {
        for (Long taskId : new ArrayList<>(contexts.keySet())) {
            stopWatch(taskId);
        }
        scheduler.shutdownNow();
    }

    public void startOrUpdateWatch(Long taskId) {
        stopWatch(taskId);

        VideoStrmTask task = taskRepository.findById(taskId).orElse(null);
        if (task == null || !Boolean.TRUE.equals(task.getRealTimeWatchEnabled())) {
            return;
        }

        Path root = Paths.get(task.getOutputBasePath()).toAbsolutePath().normalize();
        try {
            Files.createDirectories(root);
        } catch (IOException e) {
            log.error("创建STRM监控目录失败: {}", root, e);
            return;
        }

        WatchContext ctx = new WatchContext(taskId, root);
        contexts.put(taskId, ctx);

        try {
            ctx.watchService = FileSystems.getDefault().newWatchService();
            registerAll(ctx, root);
        } catch (Exception e) {
            contexts.remove(taskId);
            log.error("启动STRM文件监控失败: taskId={}", taskId, e);
            return;
        }

        ctx.thread = new Thread(() -> runLoop(ctx), "video-strm-watch-" + taskId);
        ctx.thread.setDaemon(true);
        ctx.thread.start();
        log.info("STRM文件监控已启动: taskId={}, root={}", taskId, root);
    }

    public void stopWatch(Long taskId) {
        WatchContext ctx = contexts.remove(taskId);
        if (ctx == null) return;
        ctx.running = false;
        if (ctx.scheduledFlush != null) {
            ctx.scheduledFlush.cancel(false);
        }
        try {
            if (ctx.thread != null) {
                ctx.thread.interrupt();
            }
        } catch (Exception ignored) {
        }
        try {
            if (ctx.watchService != null) {
                ctx.watchService.close();
            }
        } catch (Exception ignored) {
        }
    }

    private void runLoop(WatchContext ctx) {
        while (ctx.running) {
            WatchKey key;
            try {
                key = ctx.watchService.take();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (ClosedWatchServiceException e) {
                return;
            }

            Path dir = ctx.keyToDir.get(key);
            if (dir == null) {
                key.reset();
                continue;
            }

            for (WatchEvent<?> event : key.pollEvents()) {
                WatchEvent.Kind<?> kind = event.kind();
                if (kind == StandardWatchEventKinds.OVERFLOW) continue;

                Path name = (Path) event.context();
                Path fullPath = dir.resolve(name).toAbsolutePath().normalize();

                if (kind == StandardWatchEventKinds.ENTRY_CREATE) {
                    try {
                        if (Files.isDirectory(fullPath)) {
                            registerAll(ctx, fullPath);
                        }
                    } catch (Exception ignored) {
                    }
                }

                if (kind == StandardWatchEventKinds.ENTRY_DELETE) {
                    if (fullPath.getFileName() != null && fullPath.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".strm")) {
                        onStrmDeleted(ctx, fullPath);
                    }
                }
            }

            boolean valid = key.reset();
            if (!valid) {
                ctx.keyToDir.remove(key);
                if (ctx.keyToDir.isEmpty()) {
                    return;
                }
            }
        }
    }

    private void onStrmDeleted(WatchContext ctx, Path strmPath) {
        synchronized (ctx) {
            ctx.pendingDeletedStrmPaths.add(strmPath.toString());
            if (ctx.scheduledFlush != null) {
                ctx.scheduledFlush.cancel(false);
            }
            long delay = Math.max(1, properties.getWatchDeleteDebounceSeconds());
            ctx.scheduledFlush = scheduler.schedule(() -> flushDeletes(ctx), delay, TimeUnit.SECONDS);
        }
    }

    private void flushDeletes(WatchContext ctx) {
        List<String> deleted;
        synchronized (ctx) {
            if (ctx.pendingDeletedStrmPaths.isEmpty()) return;
            deleted = new ArrayList<>(ctx.pendingDeletedStrmPaths);
            ctx.pendingDeletedStrmPaths.clear();
            ctx.scheduledFlush = null;
        }

        VideoStrmTask task = taskRepository.findById(ctx.taskId).orElse(null);
        if (task == null) return;

        List<VideoStrmMapping> mappings = mappingRepository.findByTaskId(ctx.taskId);
        Map<String, VideoStrmMapping> mappingByPath = new HashMap<>();
        for (VideoStrmMapping m : mappings) {
            if (m.getStrmPath() == null) continue;
            mappingByPath.put(normalize(m.getStrmPath()), m);
        }

        List<VideoStrmMapping> matchedMappings = new ArrayList<>();
        List<String> fileIdsToDelete = new ArrayList<>();
        for (String p : deleted) {
            VideoStrmMapping mapping = mappingByPath.get(normalize(p));
            if (mapping == null) continue;
            matchedMappings.add(mapping);
            if (mapping.getFileId() != null && !mapping.getFileId().isBlank()) {
                fileIdsToDelete.add(mapping.getFileId());
            }
        }

        if (matchedMappings.isEmpty()) return;

        if (Boolean.TRUE.equals(task.getDeleteCloudWhenStrmMissing())) {
            log.info("STRM监控删除开始: taskId={}, count={}, deleteCloud=true", ctx.taskId, matchedMappings.size());
            long startMs = System.currentTimeMillis();
            try {
                if (!fileIdsToDelete.isEmpty()) {
                    apiClient.deleteFiles(fileIdsToDelete);
                }
                for (VideoStrmMapping m : matchedMappings) {
                    m.setStatus(VideoStrmMapping.Status.DELETED);
                    m.setLastError(null);
                    mappingRepository.save(m);
                    recordHistory(task, "watch", VideoStrmHistory.OperationType.DELETE_CLOUD, VideoStrmHistory.OperationStatus.SUCCESS,
                            m.getVideoName(), m.getStrmPath(), buildCloudFullPath(task, m.getVideoRelativePath(), m.getVideoName()), System.currentTimeMillis() - startMs, null, m.getSha1());
                }
                log.info("STRM监控删除结束: taskId={}, status=SUCCESS, count={}, durationMs={}", ctx.taskId, matchedMappings.size(), System.currentTimeMillis() - startMs);
            } catch (Exception e) {
                log.error("STRM监控删除结束: taskId={}, status=FAILED, count={}, error={}", ctx.taskId, matchedMappings.size(), e.getMessage(), e);
                for (VideoStrmMapping m : matchedMappings) {
                    recordHistory(task, "watch", VideoStrmHistory.OperationType.DELETE_CLOUD, VideoStrmHistory.OperationStatus.FAILED,
                            m.getVideoName(), m.getStrmPath(), buildCloudFullPath(task, m.getVideoRelativePath(), m.getVideoName()), System.currentTimeMillis() - startMs, e.getMessage(), m.getSha1());
                }
            }
            return;
        }

        log.info("STRM监控删除开始: taskId={}, count={}, deleteCloud=false", ctx.taskId, matchedMappings.size());
        for (VideoStrmMapping m : matchedMappings) {
            long startMs = System.currentTimeMillis();
            try {
                m.setStatus(VideoStrmMapping.Status.DELETED);
                m.setLastError(null);
                mappingRepository.save(m);
                recordHistory(task, "watch", VideoStrmHistory.OperationType.DELETE_STRM, VideoStrmHistory.OperationStatus.SUCCESS,
                        m.getVideoName(), m.getStrmPath(), buildCloudFullPath(task, m.getVideoRelativePath(), m.getVideoName()), System.currentTimeMillis() - startMs, null, m.getSha1());
            } catch (Exception e) {
                recordHistory(task, "watch", VideoStrmHistory.OperationType.DELETE_STRM, VideoStrmHistory.OperationStatus.FAILED,
                        m.getVideoName(), m.getStrmPath(), buildCloudFullPath(task, m.getVideoRelativePath(), m.getVideoName()), System.currentTimeMillis() - startMs, e.getMessage(), m.getSha1());
            }
        }
        log.info("STRM监控删除结束: taskId={}, status=SUCCESS, count={}", ctx.taskId, matchedMappings.size());
    }

    private String buildCloudFullPath(VideoStrmTask task, String relativePath, String fileName) {
        boolean is115 = task.getCloudAccountId() == null || task.getCloudAccountId() == 0L;

        String root = task.getRootPath() == null ? "" : task.getRootPath().trim();
        root = root.replace("\\", "/");

        String rel = relativePath == null ? "" : relativePath.trim();
        rel = rel.replace("\\", "/");
        while (rel.startsWith("/")) rel = rel.substring(1);
        while (rel.endsWith("/")) rel = rel.substring(0, rel.length() - 1);

        String name = fileName == null ? "" : fileName.trim();

        if (is115) {
            if (root.isBlank() || "/".equals(root)) {
                root = "";
            } else {
                if (!root.startsWith("/")) root = "/" + root;
                while (root.endsWith("/")) root = root.substring(0, root.length() - 1);
            }
            String base = root.isBlank() ? "" : root;
            String mid = rel.isBlank() ? "" : "/" + rel;
            String full = base + mid + "/" + name;
            return full.startsWith("/") ? full : ("/" + full);
        }

        while (root.startsWith("/")) root = root.substring(1);
        while (root.endsWith("/")) root = root.substring(0, root.length() - 1);
        String base = root.isBlank() ? "" : root;
        String mid = rel.isBlank() ? "" : "/" + rel;
        if (base.isBlank()) {
            return (mid.startsWith("/") ? mid.substring(1) : mid) + (mid.isBlank() ? "" : "/") + name;
        }
        return base + mid + "/" + name;
    }

    private void recordHistory(VideoStrmTask task,
                               String operator,
                               VideoStrmHistory.OperationType type,
                               VideoStrmHistory.OperationStatus status,
                               String fileName,
                               String localPath,
                               String cloudPath,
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

    private void registerAll(WatchContext ctx, Path start) throws IOException {
        Files.walkFileTree(start, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                register(ctx, dir);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private void register(WatchContext ctx, Path dir) throws IOException {
        WatchKey key = dir.register(ctx.watchService,
                StandardWatchEventKinds.ENTRY_CREATE,
                StandardWatchEventKinds.ENTRY_DELETE);
        ctx.keyToDir.put(key, dir);
    }

    private String normalize(String p) {
        return Paths.get(p).toAbsolutePath().normalize().toString();
    }

    private static class WatchContext {
        final Long taskId;
        final Path root;
        final Map<WatchKey, Path> keyToDir = new HashMap<>();
        final Set<String> pendingDeletedStrmPaths = new HashSet<>();
        volatile boolean running = true;
        volatile WatchService watchService;
        volatile Thread thread;
        volatile ScheduledFuture<?> scheduledFlush;

        WatchContext(Long taskId, Path root) {
            this.taskId = taskId;
            this.root = root;
        }
    }
}
