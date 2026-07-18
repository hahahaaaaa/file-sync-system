package com.synccloud.filesync.service;

import com.synccloud.filesync.client.Cloud115ApiClient;
import com.synccloud.filesync.config.DirectoryTreeCacheProperties;
import com.synccloud.filesync.model.cache.CacheStatus;
import com.synccloud.filesync.model.cache.DirNode;
import com.synccloud.filesync.model.cache.FileNode;
import com.synccloud.filesync.model.cache.RefreshProgress;
import com.synccloud.filesync.model.cache.Snapshot;
import com.synccloud.filesync.service.cache.DirectoryTreeLoader;
import com.synccloud.filesync.service.cache.DirectoryTreeSnapshot;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import jakarta.annotation.PostConstruct;

import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

@Slf4j
@Service
@RequiredArgsConstructor
public class DirectoryTreeCacheService {

    private final Cloud115ApiClient apiClient;
    private final DirectoryTreeCacheProperties properties;
    private final DirectoryTreeLoader treeLoader;
    private final DirectoryTreeSnapshot treeSnapshot;

    private final AtomicReference<Snapshot> snapshotRef = new AtomicReference<>(Snapshot.empty());
    private final AtomicBoolean isRefreshing = new AtomicBoolean(false);
    private final AtomicReference<RefreshProgress> refreshProgressRef = new AtomicReference<>(RefreshProgress.idle());
    private final Object refreshLock = new Object();

    @PostConstruct
    public void warmup() {
        if (!properties.isEnabled()) return;
        Snapshot cur = snapshotRef.get();
        snapshotRef.set(cur.copyWithMessage("on-demand"));
    }

    public CacheStatus getStatus() {
        Snapshot s = snapshotRef.get();
        RefreshProgress p = refreshProgressRef.get();
        boolean enabled = properties.isEnabled();
        boolean ready = s.ready();
        long now = System.currentTimeMillis();
        boolean stale = ready && properties.getStaleAfterSeconds() > 0
                && (now - s.lastSuccessAtMs()) > properties.getStaleAfterSeconds() * 1000L;
        return new CacheStatus(
                enabled,
                ready,
                stale,
                !s.dirtyDirIds().isEmpty(),
                isRefreshing.get(),
                s.lastSuccessAtMs(),
                s.lastAttemptAtMs(),
                s.consecutiveFailures(),
                s.idToDir().size(),
                s.fileCount(),
                s.lastMessage(),
                p.phase(),
                p.startedAtMs(),
                p.currentDirId(),
                p.processedDirs(),
                p.pendingDirs(),
                p.discoveredDirs(),
                p.fileCountSoFar()
        );
    }

    public Optional<String> resolvePathToId(String path) {
        if (path == null) return Optional.empty();
        String normalized = com.synccloud.filesync.model.cache.CacheUtils.normalizeCloudPath(path);
        Snapshot s = snapshotRef.get();
        String id = s.pathToId().get(normalized);
        return Optional.ofNullable(id);
    }

    public Optional<Map<String, Object>> getDirectoryInfo(String dirId) {
        if (dirId == null || dirId.isEmpty()) return Optional.empty();
        Snapshot s = snapshotRef.get();
        DirNode node = s.idToDir().get(dirId);
        if (node == null) return Optional.empty();
        Map<String, Object> info = new HashMap<>();
        info.put("id", node.id());
        info.put("fid", node.id());
        info.put("name", node.name());
        info.put("fn", node.name());
        info.put("path", node.path());
        info.put("parentId", node.parentId());
        info.put("childrenCount", node.childDirIds().size());
        info.put("fileCount", node.files().size());
        info.put("cachedAt", s.lastSuccessAtMs());
        return Optional.of(info);
    }

    public List<Map<String, Object>> listChildDirectories(String parentId) {
        if (!properties.isEnabled()) throw new IllegalStateException("cache disabled");
        String pid = parentId != null ? parentId : "0";
        try {
            ensureDirectoryLoaded(pid, true);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        Snapshot s = snapshotRef.get();
        DirNode node = s.idToDir().get(pid);
        if (node == null) return Collections.emptyList();
        List<Map<String, Object>> result = new ArrayList<>();
        for (String childId : node.childDirIds()) {
            DirNode child = s.idToDir().get(childId);
            if (child == null) continue;
            Map<String, Object> m = new HashMap<>();
            m.put("fid", child.id());
            m.put("fn", child.name());
            m.put("fc", "0");
            m.put("pid", child.parentId());
            result.add(m);
        }
        return result;
    }

    public List<Map<String, Object>> listDirectoryContent(String cid, Integer limit, Integer offset) {
        if (!properties.isEnabled()) throw new IllegalStateException("cache disabled");
        String dirId = cid != null ? cid : "0";
        try {
            ensureDirectoryLoaded(dirId, true);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        Snapshot s = snapshotRef.get();
        DirNode node = s.idToDir().get(dirId);
        if (node == null) return Collections.emptyList();

        List<Map<String, Object>> items = new ArrayList<>(node.childDirIds().size() + node.files().size());
        for (String childId : node.childDirIds()) {
            DirNode child = s.idToDir().get(childId);
            if (child == null) continue;
            Map<String, Object> m = new HashMap<>();
            m.put("fid", child.id());
            m.put("fn", child.name());
            m.put("fc", "0");
            m.put("pid", child.parentId());
            m.put("upt", 0L);
            m.put("fs", 0L);
            items.add(m);
        }
        for (FileNode f : node.files()) {
            items.add(f.asMap());
        }

        int off = offset != null ? Math.max(0, offset) : 0;
        int lim = limit != null ? Math.max(1, limit) : items.size();
        if (off >= items.size()) return Collections.emptyList();
        int to = Math.min(items.size(), off + lim);
        return items.subList(off, to);
    }

    public int getDirectoryTotalCount(String cid) {
        if (!properties.isEnabled()) return 0;
        String dirId = cid != null ? cid : "0";
        Snapshot s = snapshotRef.get();
        DirNode node = s.idToDir().get(dirId);
        if (node == null) return 0;
        return node.childDirIds().size() + node.files().size();
    }

    public void markDirectoryDirty(String dirId) {
        if (dirId == null || dirId.isEmpty()) return;
        Snapshot s = snapshotRef.get();
        s.dirtyDirIds().add(dirId);
    }

    public void refreshDirectoryImmediately(String dirId) {
        if (dirId == null || dirId.isEmpty() || !properties.isEnabled()) return;
        log.info("立即刷新目录缓存: {}", dirId);
        try {
            markDirectoryDirty(dirId);
            ensureDirectoryLoaded(dirId, true);
            log.info("目录 {} 缓存刷新完成", dirId);
        } catch (Exception e) {
            log.error("立即刷新目录缓存失败: {}", dirId, e);
        }
    }

    public CacheStatus refreshNow(boolean fullRebuild) {
        if (!properties.isEnabled()) {
            Snapshot cur = snapshotRef.get();
            Snapshot next = cur.copyWithMessage("cache disabled");
            snapshotRef.set(next);
            return getStatus();
        }
        if (!isRefreshing.compareAndSet(false, true)) {
            return getStatus();
        }

        try {
            synchronized (refreshLock) {
                Snapshot current = snapshotRef.get();
                try {
                    Set<String> targets = new HashSet<>(current.trackedDirIds());
                    if (!fullRebuild) {
                        targets.retainAll(current.dirtyDirIds());
                    }
                    if (targets.isEmpty()) {
                        if (fullRebuild) {
                            ensureDirectoryLoaded("0", true);
                            return getStatus();
                        }
                        snapshotRef.set(current.copyWithMessage("skip refresh (no dirty tracked dirs)"));
                        return getStatus();
                    }
                    refreshProgressRef.set(new RefreshProgress("TRACKED_REFRESH", System.currentTimeMillis(), "", 0, targets.size(), targets.size(), 0));
                    Snapshot updated = refreshTrackedDirectories(current, targets);
                    snapshotRef.set(updated);
                } catch (Exception e) {
                    log.error("刷新缓存失败", e);
                    Snapshot failed = current.failed("refresh failed: " + e.getMessage());
                    snapshotRef.set(failed);
                }
            }
        } finally {
            isRefreshing.set(false);
            refreshProgressRef.set(RefreshProgress.idle());
        }
        return getStatus();
    }

    @Scheduled(fixedDelayString = "#{@directoryTreeCacheProperties.refreshIntervalSeconds * 1000L}")
    public void scheduledRefresh() {
        try {
            refreshNow(false);
        } catch (Exception e) {
            log.error("目录树缓存定时刷新失败", e);
        }
    }

    private void ensureDirectoryLoaded(String dirId, boolean track) throws Exception {
        if (dirId == null || dirId.isEmpty()) return;
        synchronized (refreshLock) {
            Snapshot current = snapshotRef.get();
            if (track) current.trackedDirIds().add(dirId);

            DirNode existing = current.idToDir().get(dirId);
            boolean isDirty = current.dirtyDirIds().contains(dirId);
            if (existing != null && existing.loaded() && !isDirty) {
                return;
            }

            long attemptAt = System.currentTimeMillis();
            Map<String, DirNode> idToDir = new HashMap<>(current.idToDir());
            Map<String, String> pathToId = new HashMap<>(current.pathToId());

            DirNode baseNode = existing;
            if (baseNode == null) {
                if ("0".equals(dirId)) {
                    baseNode = new DirNode("0", "根目录", "/", null, false);
                } else {
                    baseNode = new DirNode(dirId, dirId, "/" + dirId, "0", false);
                }
                idToDir.put(baseNode.id(), baseNode);
                pathToId.put(baseNode.path(), baseNode.id());
            }

            refreshProgressRef.set(new RefreshProgress(
                    "LOAD_DIR",
                    System.currentTimeMillis(),
                    dirId,
                    0,
                    1,
                    idToDir.size(),
                    0
            ));

            DirNode loaded = treeLoader.loadDirectoryIntoMaps(baseNode, idToDir, pathToId);
            idToDir.put(loaded.id(), loaded);
            pathToId.put(loaded.path(), loaded.id());
            current.dirtyDirIds().remove(dirId);

            Snapshot next = treeSnapshot.buildAfterLoad(current, idToDir, pathToId, dirId, attemptAt);
            snapshotRef.set(next);
            refreshProgressRef.set(RefreshProgress.idle());
        }
    }

    public CacheStatus clearAll() {
        if (!properties.isEnabled()) {
            Snapshot cur = snapshotRef.get();
            snapshotRef.set(cur.copyWithMessage("cache disabled"));
            return getStatus();
        }
        if (isRefreshing.get()) {
            Snapshot cur = snapshotRef.get();
            snapshotRef.set(cur.copyWithMessage("skip clear (refreshing)"));
            return getStatus();
        }
        synchronized (refreshLock) {
            snapshotRef.set(Snapshot.empty().copyWithMessage("cleared"));
            refreshProgressRef.set(RefreshProgress.idle());
        }
        return getStatus();
    }

    private Snapshot refreshTrackedDirectories(Snapshot current, Set<String> targets) throws Exception {
        long attemptAt = System.currentTimeMillis();
        Map<String, DirNode> idToDir = new HashMap<>(current.idToDir());
        Map<String, String> pathToId = new HashMap<>(current.pathToId());

        int processed = 0;
        int fileCountSoFar = 0;
        for (String dirId : targets) {
            DirNode base = idToDir.get(dirId);
            if (base == null) continue;
            processed++;
            refreshProgressRef.set(new RefreshProgress(
                    "TRACKED_REFRESH",
                    refreshProgressRef.get().startedAtMs(),
                    dirId,
                    processed,
                    Math.max(0, targets.size() - processed),
                    idToDir.size(),
                    fileCountSoFar
            ));
            DirNode loaded = treeLoader.loadDirectoryIntoMaps(base, idToDir, pathToId);
            idToDir.put(loaded.id(), loaded);
            pathToId.put(loaded.path(), loaded.id());
            current.dirtyDirIds().remove(dirId);
            fileCountSoFar += loaded.files().size();
        }

        long successAt = System.currentTimeMillis();
        return treeSnapshot.buildAfterTrackedRefresh(current, idToDir, pathToId, targets, attemptAt, successAt);
    }
}
