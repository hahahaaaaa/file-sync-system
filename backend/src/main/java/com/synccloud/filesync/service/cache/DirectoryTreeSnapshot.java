package com.synccloud.filesync.service.cache;

import com.synccloud.filesync.model.cache.DirNode;
import com.synccloud.filesync.model.cache.Snapshot;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Collections;
import java.util.Map;
import java.util.Set;

/**
 * 目录树快照管理：负责快照构建、脏数据追踪辅助
 */
@Slf4j
@Service
public class DirectoryTreeSnapshot {

    public Snapshot buildAfterLoad(Snapshot current,
                                   Map<String, DirNode> idToDir,
                                   Map<String, String> pathToId,
                                   String loadedDirId,
                                   long attemptAt) {
        int totalFiles = 0;
        boolean ready = false;
        for (DirNode n : idToDir.values()) {
            totalFiles += n.files().size();
            if (n.loaded()) ready = true;
        }

        return new Snapshot(
                ready,
                System.currentTimeMillis(),
                attemptAt,
                0,
                totalFiles,
                "loaded " + loadedDirId,
                Collections.unmodifiableMap(idToDir),
                Collections.unmodifiableMap(pathToId),
                current.dirtyDirIds(),
                current.trackedDirIds()
        );
    }

    public Snapshot buildAfterTrackedRefresh(Snapshot current,
                                              Map<String, DirNode> idToDir,
                                              Map<String, String> pathToId,
                                              Set<String> refreshedIds,
                                              long attemptAt,
                                              long successAt) {
        int totalFiles = 0;
        boolean ready = false;
        for (DirNode n : idToDir.values()) {
            totalFiles += n.files().size();
            if (n.loaded()) ready = true;
        }

        for (String dirId : refreshedIds) {
            current.dirtyDirIds().remove(dirId);
        }

        return new Snapshot(
                ready,
                successAt,
                attemptAt,
                0,
                totalFiles,
                "tracked refreshed @" + Instant.ofEpochMilli(successAt),
                Collections.unmodifiableMap(idToDir),
                Collections.unmodifiableMap(pathToId),
                current.dirtyDirIds(),
                current.trackedDirIds()
        );
    }

    public Snapshot buildFailed(Snapshot current, String message) {
        return current.failed(message);
    }

    public Snapshot buildWithMessage(Snapshot current, String message) {
        return current.copyWithMessage(message);
    }
}
