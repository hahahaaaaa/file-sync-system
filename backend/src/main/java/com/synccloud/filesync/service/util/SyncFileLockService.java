package com.synccloud.filesync.service.util;

import java.io.File;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * 文件同步锁服务
 * 用于避免下载的文件被实时同步重新上传
 */
public class SyncFileLockService {

    private static final com.github.benmanes.caffeine.cache.Cache<String, Long> syncingFileExpiry =
            com.github.benmanes.caffeine.cache.Caffeine.newBuilder()
                    .expireAfterWrite(6 * 60 * 60 * 1000L, TimeUnit.MILLISECONDS)
                    .maximumSize(100_000)
                    .build();
    private static final com.github.benmanes.caffeine.cache.Cache<String, Long> syncingDirExpiry =
            com.github.benmanes.caffeine.cache.Caffeine.newBuilder()
                    .expireAfterWrite(6 * 60 * 60 * 1000L, TimeUnit.MILLISECONDS)
                    .maximumSize(10_000)
                    .build();
    private static final long DEFAULT_FILE_SUPPRESS_MS = 30_000L;
    private static final long DEFAULT_DIR_SUPPRESS_MS = 120_000L;
    private static final long POST_COMPLETE_GRACE_MS = 10_000L;

    /**
     * 检查文件是否正在同步中
     */
    public static boolean isFileSyncing(String filePath) {
        if (filePath == null || filePath.isBlank()) return false;
        String normalized = normalizePathString(filePath, false);

        if (syncingFileExpiry.getIfPresent(normalized) != null) {
            return true;
        }

        for (String dirPrefix : syncingDirExpiry.asMap().keySet()) {
            if (normalized.startsWith(dirPrefix)) {
                return true;
            }
        }

        return false;
    }

    public static void markFileSyncing(String filePath) {
        markFileSyncing(filePath, DEFAULT_FILE_SUPPRESS_MS);
    }

    public static void markFileSyncComplete(String filePath) {
        if (filePath == null || filePath.isBlank()) return;
        String normalized = normalizePathString(filePath, false);
        syncingFileExpiry.put(normalized, System.currentTimeMillis() + POST_COMPLETE_GRACE_MS);
    }

    public static void markFileSyncing(String filePath, long ttlMs) {
        if (filePath == null || filePath.isBlank()) return;
        String normalized = normalizePathString(filePath, false);
        syncingFileExpiry.put(normalized, System.currentTimeMillis() + Math.max(1L, ttlMs));
    }

    public static void markDirectorySyncing(String dirPath) {
        markDirectorySyncing(dirPath, DEFAULT_DIR_SUPPRESS_MS);
    }

    public static void markDirectorySyncing(String dirPath, long ttlMs) {
        if (dirPath == null || dirPath.isBlank()) return;
        String normalized = normalizePathString(dirPath, true);
        syncingDirExpiry.put(normalized, System.currentTimeMillis() + Math.max(1L, ttlMs));
    }

    public static void markDirectorySyncComplete(String dirPath) {
        if (dirPath == null || dirPath.isBlank()) return;
        String normalized = normalizePathString(dirPath, true);
        syncingDirExpiry.put(normalized, System.currentTimeMillis() + POST_COMPLETE_GRACE_MS);
    }

    public static void endDirectorySyncing(String dirPath) {
        if (dirPath == null || dirPath.isBlank()) return;
        String normalized = normalizePathString(dirPath, true);
        syncingDirExpiry.put(normalized, System.currentTimeMillis() + POST_COMPLETE_GRACE_MS);
    }

    public static String normalizePathString(String path, boolean asDirectoryPrefix) {
        try {
            Path p = Paths.get(path).toAbsolutePath().normalize();
            String s = p.toString();
            if (File.separatorChar == '\\') {
                s = s.toLowerCase(Locale.ROOT);
            }
            if (asDirectoryPrefix && !s.endsWith(File.separator)) {
                s = s + File.separator;
            }
            return s;
        } catch (Exception e) {
            String s = path.trim();
            if (File.separatorChar == '\\') {
                s = s.toLowerCase(Locale.ROOT);
            }
            if (asDirectoryPrefix && !s.endsWith(File.separator)) {
                s = s + File.separator;
            }
            return s;
        }
    }
}
