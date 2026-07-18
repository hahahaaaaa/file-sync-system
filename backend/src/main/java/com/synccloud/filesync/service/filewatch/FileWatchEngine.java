package com.synccloud.filesync.service.filewatch;

import com.synccloud.filesync.config.SyncProperties;
import com.synccloud.filesync.dto.FileWatchMetricsDTO;
import com.synccloud.filesync.entity.SyncTask;
import com.synccloud.filesync.repository.SyncTaskRepository;
import com.synccloud.filesync.service.FileSyncService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

/**
 * 文件监控引擎
 * WatchService 基础设施、事件聚合、重命名检测、处理器分发
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FileWatchEngine {

    private final SyncTaskRepository taskRepository;
    private final SyncProperties syncProperties;
    private final List<FileWatchHandler> handlers;
    private final FileWatchConflictResolver conflictResolver;

    private final Map<Long, WatchServiceHolder> watchServiceMap = new ConcurrentHashMap<>();
    private final Map<String, FileChangeWindow> pendingChanges = new ConcurrentHashMap<>();
    private final Map<String, RenameCandidate> renameCandidates = new ConcurrentHashMap<>();

    private ScheduledExecutorService scheduler;
    private final AtomicBoolean running = new AtomicBoolean(false);

    private List<Pattern> ignorePatterns;

    private final AtomicLong totalEventsReceived = new AtomicLong(0);
    private final AtomicLong totalEventsProcessed = new AtomicLong(0);
    private final AtomicLong totalEventsMerged = new AtomicLong(0);
    private final Map<String, AtomicLong> eventTypeCounters = new ConcurrentHashMap<>();

    @PostConstruct
    public void init() {
        running.set(true);
        scheduler = Executors.newScheduledThreadPool(3);

        compileIgnorePatterns();

        scheduler.scheduleWithFixedDelay(this::processPendingChanges, 5, 1, TimeUnit.SECONDS);
        scheduler.scheduleWithFixedDelay(this::cleanupRenameCandidates, 10, 5, TimeUnit.SECONDS);
        scheduler.scheduleWithFixedDelay(this::handlerTick, 5, 3, TimeUnit.SECONDS);

        loadWatchTasks();

        log.info("文件监控服务已启动 - 防抖延迟: {}秒", syncProperties.getFileWatchDebounceSeconds());
    }

    @PreDestroy
    public void shutdown() {
        running.set(false);

        for (WatchServiceHolder holder : watchServiceMap.values()) {
            holder.stop();
        }
        watchServiceMap.clear();

        if (scheduler != null) {
            scheduler.shutdown();
        }

        log.info("文件监控服务已关闭");
    }

    private void compileIgnorePatterns() {
        ignorePatterns = new ArrayList<>();
        for (String pattern : syncProperties.getFileWatchIgnorePatterns()) {
            String regex = pattern
                    .replace(".", "\\.")
                    .replace("*", ".*")
                    .replace("?", ".");
            ignorePatterns.add(Pattern.compile(regex, Pattern.CASE_INSENSITIVE));
        }
        log.info("文件监控忽略模式: {}", syncProperties.getFileWatchIgnorePatterns());
    }

    private boolean shouldIgnoreFile(Path filePath) {
        String fileName = filePath.getFileName().toString();
        String fullPath = filePath.toString();

        for (Pattern pattern : ignorePatterns) {
            if (pattern.matcher(fileName).matches() || pattern.matcher(fullPath).find()) {
                log.debug("忽略文件: {} (匹配模式: {})", fileName, pattern.pattern());
                return true;
            }
        }
        return false;
    }

    public void loadWatchTasks() {
        List<SyncTask> tasks = taskRepository.findAll();
        for (SyncTask task : tasks) {
            if (task.getExecutionMode() == SyncTask.ExecutionMode.CLIENT) {
                continue;
            }
            if (task.isEnabled() && Boolean.TRUE.equals(task.getRealTimeSync()) &&
                    (task.getSyncDirection() == SyncTask.SyncDirection.UPLOAD_ONLY ||
                     task.getSyncDirection() == SyncTask.SyncDirection.BIDIRECTIONAL)) {
                startWatching(task);
            }
        }
    }

    public void startWatching(SyncTask task) {
        if (task.getExecutionMode() == SyncTask.ExecutionMode.CLIENT) {
            stopWatching(task.getId());
            return;
        }
        if (!Boolean.TRUE.equals(task.getRealTimeSync())) {
            return;
        }
        stopWatching(task.getId());

        try {
            Path watchPath = Paths.get(task.getLocalPath());
            if (!Files.exists(watchPath)) {
                Files.createDirectories(watchPath);
            }

            WatchService watchService = FileSystems.getDefault().newWatchService();
            registerDirectoryRecursively(watchPath, watchService);

            WatchServiceHolder holder = new WatchServiceHolder(task.getId(), watchService, watchPath);
            watchServiceMap.put(task.getId(), holder);
            holder.start();

            log.info("开始监控任务 {} 的本地目录: {}", task.getTaskName(), task.getLocalPath());
        } catch (Exception e) {
            log.error("启动文件监控失败: {}", task.getTaskName(), e);
        }
    }

    public void stopWatching(Long taskId) {
        WatchServiceHolder holder = watchServiceMap.remove(taskId);
        if (holder != null) {
            holder.stop();
            log.info("停止监控任务: {}", taskId);
        }
    }

    private void registerDirectoryRecursively(Path root, WatchService watchService) throws IOException {
        Files.walkFileTree(root, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                dir.register(watchService,
                        StandardWatchEventKinds.ENTRY_CREATE,
                        StandardWatchEventKinds.ENTRY_MODIFY,
                        StandardWatchEventKinds.ENTRY_DELETE);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private void handleFileChange(Long taskId, Path filePath, WatchEvent.Kind<?> kind) {
        if (shouldIgnoreFile(filePath)) {
            return;
        }
        if (FileSyncService.isFileSyncing(filePath.toString())) {
            return;
        }

        String fileKey = taskId + ":" + filePath.toString();
        long now = System.currentTimeMillis();

        FileChangeWindow window = pendingChanges.computeIfAbsent(fileKey,
                k -> new FileChangeWindow(taskId, filePath));
        window.addEvent(kind, now);

        totalEventsReceived.incrementAndGet();
        eventTypeCounters.computeIfAbsent(kind.name(), k -> new AtomicLong(0))
                .incrementAndGet();

        if (kind == StandardWatchEventKinds.ENTRY_DELETE) {
            detectRenameOperation(taskId, filePath, now);
        } else if (kind == StandardWatchEventKinds.ENTRY_CREATE) {
            completeRenameOperation(taskId, filePath, now);
        }

        log.debug("文件变化事件: {} -> {} (任务:{}) [总事件: {}]",
                kind.name(), filePath.getFileName(), taskId, totalEventsReceived.get());
    }

    private void detectRenameOperation(Long taskId, Path filePath, long timestamp) {
        String key = taskId + ":" + filePath.toString();
        renameCandidates.put(key, new RenameCandidate(taskId, filePath, timestamp));
    }

    private void completeRenameOperation(Long taskId, Path newPath, long timestamp) {
        long threshold = 2000;

        for (Map.Entry<String, RenameCandidate> entry : renameCandidates.entrySet()) {
            RenameCandidate candidate = entry.getValue();
            if (candidate.taskId.equals(taskId) &&
                    (timestamp - candidate.timestamp) < threshold) {
                if (candidate.path.getParent().equals(newPath.getParent())) {
                    log.info("检测到重命名操作: {} -> {} (任务:{})",
                            candidate.path.getFileName(), newPath.getFileName(), taskId);

                    String oldKey = taskId + ":" + candidate.path.toString();
                    pendingChanges.remove(oldKey);

                    String newKey = taskId + ":" + newPath.toString();
                    FileChangeWindow window = pendingChanges.computeIfAbsent(newKey,
                            k -> new FileChangeWindow(taskId, newPath));
                    window.setRenameFrom(candidate.path);

                    renameCandidates.remove(entry.getKey());
                    return;
                }
            }
        }
    }

    private void cleanupRenameCandidates() {
        long now = System.currentTimeMillis();
        long threshold = 5000;
        renameCandidates.entrySet().removeIf(entry ->
                (now - entry.getValue().timestamp) > threshold);
    }

    private void processPendingChanges() {
        if (!running.get()) {
            return;
        }

        long now = System.currentTimeMillis();
        long debounceMillis = syncProperties.getFileWatchDebounceSeconds() * 1000L;
        List<FileWatchProcessableChange> toProcess = new ArrayList<>();

        Iterator<Map.Entry<String, FileChangeWindow>> iterator = pendingChanges.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<String, FileChangeWindow> entry = iterator.next();
            FileChangeWindow window = entry.getValue();

            if (now - window.lastEventTime >= debounceMillis) {
                WatchEvent.Kind<?> finalKind = window.getFinalEventKind();
                if (finalKind != null) {
                    toProcess.add(new FileWatchProcessableChange(
                            window.taskId,
                            window.filePath,
                            finalKind,
                            window.renameFrom
                    ));
                    int mergedCount = window.events.size() - 1;
                    if (mergedCount > 0) {
                        totalEventsMerged.addAndGet(mergedCount);
                    }
                    totalEventsProcessed.incrementAndGet();
                }
                iterator.remove();
            }
        }

        Map<Long, List<FileWatchProcessableChange>> taskChanges = new HashMap<>();
        for (FileWatchProcessableChange change : toProcess) {
            taskChanges.computeIfAbsent(change.taskId, k -> new ArrayList<>()).add(change);
        }

        for (Map.Entry<Long, List<FileWatchProcessableChange>> entry : taskChanges.entrySet()) {
            Long taskId = entry.getKey();
            List<FileWatchProcessableChange> changes = entry.getValue();
            processTaskFileChanges(taskId, changes);
        }
    }

    private void handlerTick() {
        if (!running.get()) {
            return;
        }
        for (FileWatchHandler handler : handlers) {
            try {
                handler.onTick();
            } catch (Exception e) {
                log.error("Handler tick failed: {}", handler.getClass().getSimpleName(), e);
            }
        }
    }

    @Async
    public void processTaskFileChanges(Long taskId, List<FileWatchProcessableChange> changes) {
        try {
            Optional<SyncTask> taskOpt = taskRepository.findById(taskId);
            if (!taskOpt.isPresent()) {
                return;
            }

            SyncTask task = taskOpt.get();
            if (!task.isEnabled() || !Boolean.TRUE.equals(task.getRealTimeSync())) {
                return;
            }

            Path basePath = Paths.get(task.getLocalPath());
            List<FileWatchProcessableChange> filteredChanges = new ArrayList<>();

            for (FileWatchProcessableChange change : changes) {
                Path filePath = change.filePath;

                if (Files.exists(filePath) && Files.isDirectory(filePath)) {
                    continue;
                }

                if (!conflictResolver.matchesFileTypeFilter(task, filePath)) {
                    continue;
                }

                if (Files.exists(filePath) && !conflictResolver.matchesFileSizeLimit(task, filePath)) {
                    continue;
                }

                if (FileSyncService.isFileSyncing(filePath.toString()) ||
                        (change.renameFrom != null && FileSyncService.isFileSyncing(change.renameFrom.toString()))) {
                    String relativePath = basePath.relativize(filePath).toString().replace("\\", "/");
                    log.debug("跳过正在同步中的文件事件: {} {}", change.kind, relativePath);
                    continue;
                }

                filteredChanges.add(change);
            }

            if (filteredChanges.isEmpty()) {
                return;
            }

            FileWatchHandler handler = null;
            for (FileWatchHandler h : handlers) {
                if (h.supports(task)) {
                    handler = h;
                    break;
                }
            }

            if (handler == null) {
                log.warn("未找到支持的任务处理器: {}", taskId);
                return;
            }

            handler.handleChanges(task, basePath, filteredChanges);

        } catch (Exception e) {
            log.error("处理任务文件变化失败: {}", taskId, e);
        }
    }

    public void refreshWatch(SyncTask task) {
        if (task.isEnabled() && Boolean.TRUE.equals(task.getRealTimeSync()) &&
                (task.getSyncDirection() == SyncTask.SyncDirection.UPLOAD_ONLY ||
                 task.getSyncDirection() == SyncTask.SyncDirection.BIDIRECTIONAL)) {
            startWatching(task);
        } else {
            stopWatching(task.getId());
        }
    }

    public FileWatchMetricsDTO getMetrics() {
        List<FileWatchMetricsDTO.TaskWatchStatus> taskStatuses = new ArrayList<>();
        for (Map.Entry<Long, WatchServiceHolder> entry : watchServiceMap.entrySet()) {
            Long taskId = entry.getKey();
            WatchServiceHolder holder = entry.getValue();

            Optional<SyncTask> taskOpt = taskRepository.findById(taskId);
            if (!taskOpt.isPresent()) {
                continue;
            }

            SyncTask task = taskOpt.get();

            long pendingCount = pendingChanges.entrySet().stream()
                    .filter(e -> e.getValue().taskId.equals(taskId))
                    .count();

            taskStatuses.add(FileWatchMetricsDTO.TaskWatchStatus.builder()
                    .taskId(taskId)
                    .taskName(task.getTaskName())
                    .watchPath(task.getLocalPath())
                    .isRunning(holder.running)
                    .pendingFileCount((int) pendingCount)
                    .build());
        }

        Map<String, Long> eventTypeCounts = new HashMap<>();
        for (Map.Entry<String, AtomicLong> entry : eventTypeCounters.entrySet()) {
            eventTypeCounts.put(entry.getKey(), entry.getValue().get());
        }

        FileWatchMetricsDTO.EventStatistics eventStats =
                FileWatchMetricsDTO.EventStatistics.builder()
                        .eventsLastHour(totalEventsReceived.get())
                        .eventsLast24Hours(totalEventsReceived.get())
                        .eventTypeCount(eventTypeCounts)
                        .debouncedEventsCount(totalEventsMerged.get())
                        .averageWindowSize(pendingChanges.isEmpty() ? 0.0 :
                                pendingChanges.values().stream()
                                        .mapToInt(w -> w.events.size())
                                        .average()
                                        .orElse(0.0))
                        .build();

        return FileWatchMetricsDTO.builder()
                .watchingTaskCount(watchServiceMap.size())
                .pendingChangesCount(pendingChanges.size())
                .renameCandidatesCount(renameCandidates.size())
                .debounceSeconds(syncProperties.getFileWatchDebounceSeconds())
                .ignorePatterns(syncProperties.getFileWatchIgnorePatterns())
                .taskStatuses(taskStatuses)
                .eventStats(eventStats)
                .build();
    }

    public void resetMetrics() {
        totalEventsReceived.set(0);
        totalEventsProcessed.set(0);
        totalEventsMerged.set(0);
        eventTypeCounters.clear();
    }

    private static class FileChangeWindow {
        final Long taskId;
        final Path filePath;
        final List<WatchEvent.Kind<?>> events = new ArrayList<>();
        volatile long lastEventTime;
        volatile Path renameFrom;

        FileChangeWindow(Long taskId, Path filePath) {
            this.taskId = taskId;
            this.filePath = filePath;
            this.lastEventTime = System.currentTimeMillis();
        }

        synchronized void addEvent(WatchEvent.Kind<?> kind, long timestamp) {
            events.add(kind);
            lastEventTime = timestamp;
        }

        synchronized void setRenameFrom(Path oldPath) {
            this.renameFrom = oldPath;
        }

        synchronized WatchEvent.Kind<?> getFinalEventKind() {
            if (events.isEmpty()) {
                return null;
            }

            boolean hasCreate = events.contains(StandardWatchEventKinds.ENTRY_CREATE);
            boolean hasDelete = events.contains(StandardWatchEventKinds.ENTRY_DELETE);
            boolean hasModify = events.contains(StandardWatchEventKinds.ENTRY_MODIFY);

            if (hasCreate && hasDelete) {
                return null;
            }

            if (hasDelete) {
                return StandardWatchEventKinds.ENTRY_DELETE;
            }

            if (hasCreate) {
                return StandardWatchEventKinds.ENTRY_CREATE;
            }

            if (hasModify) {
                return StandardWatchEventKinds.ENTRY_MODIFY;
            }

            return events.get(events.size() - 1);
        }
    }

    private static class RenameCandidate {
        final Long taskId;
        final Path path;
        final long timestamp;

        RenameCandidate(Long taskId, Path path, long timestamp) {
            this.taskId = taskId;
            this.path = path;
            this.timestamp = timestamp;
        }
    }

    private class WatchServiceHolder {
        final Long taskId;
        final WatchService watchService;
        final Path watchPath;
        private Thread watchThread;
        private volatile boolean running = false;

        WatchServiceHolder(Long taskId, WatchService watchService, Path watchPath) {
            this.taskId = taskId;
            this.watchService = watchService;
            this.watchPath = watchPath;
        }

        void start() {
            running = true;
            watchThread = new Thread(() -> {
                while (running) {
                    try {
                        WatchKey key = watchService.poll(1, TimeUnit.SECONDS);
                        if (key == null) {
                            continue;
                        }

                        Path dir = (Path) key.watchable();

                        for (WatchEvent<?> event : key.pollEvents()) {
                            WatchEvent.Kind<?> kind = event.kind();

                            if (kind == StandardWatchEventKinds.OVERFLOW) {
                                continue;
                            }

                            @SuppressWarnings("unchecked")
                            WatchEvent<Path> ev = (WatchEvent<Path>) event;
                            Path fileName = ev.context();
                            Path fullPath = dir.resolve(fileName);

                            if (kind == StandardWatchEventKinds.ENTRY_CREATE &&
                                    Files.isDirectory(fullPath)) {
                                try {
                                    registerDirectoryRecursively(fullPath, watchService);
                                } catch (IOException e) {
                                    log.error("注册新目录监控失败: {}", fullPath, e);
                                }
                            }

                            handleFileChange(taskId, fullPath, kind);
                        }

                        boolean valid = key.reset();
                        if (!valid) {
                            break;
                        }

                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    } catch (ClosedWatchServiceException e) {
                        break;
                    } catch (Throwable t) {
                        if (t instanceof ClosedWatchServiceException) {
                            break;
                        }
                        log.error("文件监控异常: {}", taskId, t);
                    }
                }
            }, "file-watch-" + taskId);

            watchThread.setDaemon(true);
            watchThread.start();
        }

        void stop() {
            running = false;
            if (watchThread != null) {
                watchThread.interrupt();
            }
            try {
                watchService.close();
            } catch (IOException e) {
                log.error("关闭WatchService失败", e);
            }
        }
    }
}
