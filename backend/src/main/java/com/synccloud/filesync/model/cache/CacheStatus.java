package com.synccloud.filesync.model.cache;

/**
 * 目录树缓存状态
 */
public record CacheStatus(
        boolean enabled,
        boolean ready,
        boolean stale,
        boolean dirty,
        boolean refreshing,
        long lastSuccessEpochMs,
        long lastAttemptEpochMs,
        int consecutiveFailures,
        int nodeCount,
        int fileCount,
        String message,
        String refreshPhase,
        long refreshStartedEpochMs,
        String refreshCurrentDirId,
        int refreshProcessedDirs,
        int refreshPendingDirs,
        int refreshDiscoveredDirs,
        int refreshFileCountSoFar
) {}
