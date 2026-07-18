package com.synccloud.filesync.model.cache;

/**
 * 目录树刷新进度
 */
public record RefreshProgress(
        String phase,
        long startedAtMs,
        String currentDirId,
        int processedDirs,
        int pendingDirs,
        int discoveredDirs,
        int fileCountSoFar
) {
    public static RefreshProgress idle() {
        return new RefreshProgress("", 0L, "", 0, 0, 0, 0);
    }
}
