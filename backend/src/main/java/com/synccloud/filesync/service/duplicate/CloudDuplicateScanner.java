package com.synccloud.filesync.service.duplicate;

import com.synccloud.filesync.client.Cloud115ApiClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 云端重复文件扫描器
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CloudDuplicateScanner implements DuplicateScanner {

    private final Cloud115ApiClient apiClient;
    private final DuplicateHashService hashService;

    @Override
    public List<Map<String, Object>> scan(ScanContext context) {
        List<Map<String, Object>> allFiles = new ArrayList<>();
        List<String> directories = context.getDirectories();

        if (directories != null && !directories.isEmpty()) {
            if (context.getProgress() != null) {
                context.getProgress().setCurrentPhase("扫描云端文件...");
            }
            context.broadcastProgress();

            List<String> typeIds = null;
            List<String> suffixList = null;
            List<String> types = context.getTypes();
            List<String> suffixes = context.getSuffixes();
            if ((types != null && !types.isEmpty()) || (suffixes != null && !suffixes.isEmpty())) {
                typeIds = hashService.mapTypes(types);
                if (typeIds.isEmpty()) typeIds = Collections.singletonList(null);
                suffixList = (suffixes == null || suffixes.isEmpty()) ? Collections.singletonList(null) : suffixes;
            }

            int threads = Math.max(2, Math.min(8, directories.size()));
            ExecutorService cloudScanExecutor = Executors.newFixedThreadPool(threads);
            try {
                List<CompletableFuture<List<Map<String, Object>>>> futures = new ArrayList<>();
                for (String dir : directories) {
                    final List<String> finalTypeIds = typeIds;
                    final List<String> finalSuffixList = suffixList;
                    futures.add(CompletableFuture.supplyAsync(() -> {
                        log.info("并行扫描云端目录: {} (线程: {})", dir, Thread.currentThread().getName());
                        List<Map<String, Object>> collected = new ArrayList<>();
                        try {
                            if (finalTypeIds != null || finalSuffixList != null) {
                                for (String typeId : finalTypeIds) {
                                    for (String suf : finalSuffixList) {
                                        int offset = 0;
                                        while (true) {
                                            context.checkStop();
                                            List<Map<String, Object>> items = apiClient.getFileList(dir, 1150, offset, typeId, suf);
                                            if (items.isEmpty()) break;
                                            for (Map<String, Object> item : items) {
                                                context.checkStop();
                                                String fc = String.valueOf(item.get("fc"));
                                                if ("1".equals(fc)) {
                                                    item.put("source", "CLOUD");
                                                    item.put("directoryId", dir);
                                                    collected.add(item);
                                                    int c = context.getScannedCount().incrementAndGet();
                                                    synchronized (context.getProgressLock()) {
                                                        if (context.getProgress() != null) {
                                                            context.getProgress().setScannedFiles(c);
                                                        }
                                                    }
                                                    int prev = context.getLastBroadcast().get();
                                                    if (c - prev >= 200 && context.getLastBroadcast().compareAndSet(prev, c)) {
                                                        context.broadcastProgress();
                                                    }
                                                }
                                            }
                                            if (items.size() < 1150) break;
                                            offset += 1150;
                                        }
                                    }
                                }
                            } else {
                                context.checkStop();
                                List<Map<String, Object>> videos = apiClient.getVideosByDirectory(dir, 1150);
                                for (Map<String, Object> video : videos) {
                                    context.checkStop();
                                    video.put("source", "CLOUD");
                                    video.put("directoryId", dir);
                                    collected.add(video);
                                    int c = context.getScannedCount().incrementAndGet();
                                    synchronized (context.getProgressLock()) {
                                        if (context.getProgress() != null) {
                                            context.getProgress().setScannedFiles(c);
                                        }
                                    }
                                    int prev = context.getLastBroadcast().get();
                                    if (c - prev >= 200 && context.getLastBroadcast().compareAndSet(prev, c)) {
                                        context.broadcastProgress();
                                    }
                                }
                            }
                        } catch (Exception e) {
                            if (e instanceof ScanPausedException) {
                                throw (ScanPausedException) e;
                            }
                            log.error("扫描云端目录失败: {}", dir, e);
                        }
                        return collected;
                    }, cloudScanExecutor));
                }

                for (CompletableFuture<List<Map<String, Object>>> f : futures) {
                    allFiles.addAll(f.join());
                }
            } finally {
                cloudScanExecutor.shutdown();
                try {
                    cloudScanExecutor.awaitTermination(30, TimeUnit.SECONDS);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                }
            }
        } else {
            scanAllCloudFiles(context, allFiles);
        }

        return allFiles;
    }

    private void scanAllCloudFiles(ScanContext context, List<Map<String, Object>> allFiles) {
        AtomicInteger scannedCount = context.getScannedCount();

        if (context.getProgress() != null) {
            context.getProgress().setCurrentPhase("扫描所有云端文件...");
        }
        context.broadcastProgress();

        List<String> types = context.getTypes();
        List<String> suffixes = context.getSuffixes();
        if ((types != null && !types.isEmpty()) || (suffixes != null && !suffixes.isEmpty())) {
            List<String> typeIds = hashService.mapTypes(types);
            if (typeIds.isEmpty()) typeIds = Collections.singletonList("4");
            List<String> suffixList = (suffixes == null || suffixes.isEmpty()) ? Collections.singletonList(null) : suffixes;
            for (String typeId : typeIds) {
                for (String suf : suffixList) {
                    int offset = 0;
                    while (true) {
                        try {
                            context.checkStop();
                            List<Map<String, Object>> items = apiClient.getFileList("0", 1150, offset, typeId, suf);
                            if (items.isEmpty()) break;
                            for (Map<String, Object> item : items) {
                                context.checkStop();
                                String fc = String.valueOf(item.get("fc"));
                                if ("1".equals(fc)) {
                                    item.put("source", "CLOUD");
                                    allFiles.add(item);
                                    scannedCount.incrementAndGet();
                                }
                            }
                            if (context.getProgress() != null) {
                                context.getProgress().setScannedFiles(scannedCount.get());
                            }
                            if (items.size() < 1150) break;
                            offset += 1150;
                            if (scannedCount.get() % 100 == 0) context.broadcastProgress();
                        } catch (Exception e) {
                            if (e instanceof ScanPausedException) {
                                throw (ScanPausedException) e;
                            }
                            log.error("扫描所有云端文件失败", e);
                            break;
                        }
                    }
                }
            }
        } else {
            try {
                context.checkStop();
                List<Map<String, Object>> cloudFiles = apiClient.getAllVideos(1150);
                for (Map<String, Object> file : cloudFiles) {
                    context.checkStop();
                    file.put("source", "CLOUD");
                    allFiles.add(file);
                    scannedCount.incrementAndGet();
                    if (context.getProgress() != null) {
                        context.getProgress().setScannedFiles(scannedCount.get());
                    }
                    if (scannedCount.get() % 100 == 0) {
                        context.broadcastProgress();
                    }
                }
            } catch (Exception e) {
                if (e instanceof ScanPausedException) {
                    throw (ScanPausedException) e;
                }
                log.error("扫描所有云端文件失败", e);
            }
        }
    }
}
