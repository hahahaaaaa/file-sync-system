package com.synccloud.filesync.service.videostrm;

import com.synccloud.filesync.client.Cloud115ApiClient;
import com.synccloud.filesync.config.VideoStrmProperties;
import com.synccloud.filesync.dto.VideoStrmRunSummaryDTO;
import com.synccloud.filesync.entity.VideoStrmMapping;
import com.synccloud.filesync.entity.VideoStrmTask;
import com.synccloud.filesync.model.videostrm.RunSummary;
import com.synccloud.filesync.model.videostrm.ScannedVideo;
import com.synccloud.filesync.repository.VideoStrmMappingRepository;
import com.synccloud.filesync.repository.VideoStrmTaskRepository;
import com.synccloud.filesync.service.Cloud115AccountIssueService;
import com.synccloud.filesync.service.MediaLibraryRefreshService;
import com.synccloud.filesync.service.VideoStrmProgressService;
import com.synccloud.filesync.util.RedirectUrlUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;

@Slf4j
@Service
@RequiredArgsConstructor
public class StrmGenerator {
    private final Cloud115ApiClient apiClient;
    private final VideoStrmTaskRepository taskRepository;
    private final VideoStrmMappingRepository mappingRepository;
    private final VideoStrmProperties properties;
    private final ObjectProvider<MediaLibraryRefreshService> mediaLibraryRefreshServiceProvider;
    private final VideoStrmProgressService progressService;
    private final Cloud115AccountIssueService cloud115AccountIssueService;
    private final StrmScanner strmScanner;
    private final StrmProbeService strmProbeService;
    private final StrmHistoryService historyService;

    @Transactional
    public RunSummary runTask(Long taskId, String operator) {
        VideoStrmTask task = taskRepository.findById(taskId)
                .orElseThrow(() -> new IllegalArgumentException("任务不存在: " + taskId));

        if (cloud115AccountIssueService != null && cloud115AccountIssueService.isBlocked()) {
            historyService.recordHistory(task, operator, com.synccloud.filesync.entity.VideoStrmHistory.OperationType.ACCOUNT_ISSUE_PAUSE,
                    com.synccloud.filesync.entity.VideoStrmHistory.OperationStatus.SKIPPED,
                    task.getTaskName(), null, null, null, 0L,
                    historyService.buildAccountIssueMessage(null, null),
                    null);
            RunSummary s = new RunSummary();
            s.skippedCount = 1;
            s.durationMs = 0;
            return s;
        }

        int concurrency = task.getConcurrency() != null ? task.getConcurrency() : properties.getDefaultConcurrency();
        boolean recursive = Boolean.TRUE.equals(task.getRecursive());
        String outputBasePath = task.getOutputBasePath();
        boolean isSeparateMode = "SEPARATE".equalsIgnoreCase(task.getGenerateMode());
        boolean fetchPickCode = !isSeparateMode;
        String accountName = getCloudAccountName(task.getCloudAccountId());
        log.info("STRM任务开始: taskId={}, taskName={}, operator={}, recursive={}, concurrency={}, rootPath={}, outputBasePath={}, generateMode={}, fetchPickCode={}, cloudAccountName={}",
                taskId, task.getTaskName(), operator, recursive, concurrency, task.getRootPath(), outputBasePath, task.getGenerateMode(), fetchPickCode, accountName);

        try {
            progressService.start(taskId, task.getTaskName());
            validateOutputPath(outputBasePath);
            progressService.awaitIfPaused(taskId);

            String startCid = strmScanner.resolveRootCid(task);

            Path outputBase = Paths.get(outputBasePath).toAbsolutePath().normalize();
            try {
                Files.createDirectories(outputBase);
            } catch (Exception e) {
                throw new RuntimeException("创建输出目录失败: " + e.getMessage(), e);
            }

            long startMs = System.currentTimeMillis();
            RunSummary summary = new RunSummary();

            List<VideoStrmMapping> existingMappings = mappingRepository.findByTaskId(taskId);
            ConcurrentHashMap<String, VideoStrmMapping> mappingByFileId = new ConcurrentHashMap<>();
            for (VideoStrmMapping m : existingMappings) {
                mappingByFileId.put(m.getFileId(), m);
            }

            Set<String> locallyDeletedFileIds = handleLocalDeletedStrm(task, existingMappings, operator, summary);

            List<ScannedVideo> scannedVideos = new ArrayList<>();
            try {
                progressService.markScanning(taskId);
                progressService.awaitIfPaused(taskId);
                scannedVideos = strmScanner.scanDirectory(taskId, startCid, "", recursive, true, fetchPickCode, strmScanner.getTargetAccountId(task));
                LinkedHashMap<String, ScannedVideo> uniqueByFileId = new LinkedHashMap<>();
                for (ScannedVideo v : scannedVideos) {
                    uniqueByFileId.putIfAbsent(v.fileId, v);
                }
                scannedVideos = new ArrayList<>(uniqueByFileId.values());

                summary.scannedCount = scannedVideos.size();
                historyService.recordHistory(task, operator, com.synccloud.filesync.entity.VideoStrmHistory.OperationType.SCAN,
                        com.synccloud.filesync.entity.VideoStrmHistory.OperationStatus.SUCCESS,
                        "SCAN", null, null, null, System.currentTimeMillis() - startMs, null, null);
            } catch (Exception e) {
                historyService.recordHistory(task, operator, com.synccloud.filesync.entity.VideoStrmHistory.OperationType.SCAN,
                        com.synccloud.filesync.entity.VideoStrmHistory.OperationStatus.FAILED,
                        "SCAN", null, null, null, System.currentTimeMillis() - startMs, e.getMessage(), null);
                throw new RuntimeException("扫描目录失败: " + e.getMessage(), e);
            }

            Set<String> scannedFileIds = new HashSet<>();
            for (ScannedVideo v : scannedVideos) {
                scannedFileIds.add(v.fileId);
            }

            List<ScannedVideo> toProcess = new ArrayList<>();
            progressService.markFiltering(taskId, scannedVideos.size());

            for (ScannedVideo v : scannedVideos) {
                if (locallyDeletedFileIds.contains(v.fileId)) {
                    progressService.incProcessed(taskId);
                    continue;
                }

                boolean needsProcessing = false;
                VideoStrmMapping mapping = mappingByFileId.get(v.fileId);

                if (mapping == null) {
                    needsProcessing = true;
                } else {
                    if (!Objects.equals(mapping.getPickCode(), v.pickCode) ||
                            !Objects.equals(mapping.getSha1(), v.sha1) ||
                            !Objects.equals(mapping.getVideoName(), v.fileName) ||
                            !Objects.equals(mapping.getVideoRelativePath(), v.relativePath) ||
                            mapping.getStatus() != VideoStrmMapping.Status.ACTIVE ||
                            mapping.getLastError() != null) {
                        needsProcessing = true;
                    } else {
                        String desiredStrmPath = computeStrmPath(outputBase, v.relativePath, v.fileName);
                        if (!Objects.equals(normalizePath(mapping.getStrmPath()), normalizePath(desiredStrmPath))) {
                            needsProcessing = true;
                        } else {
                            if (!Files.exists(Paths.get(desiredStrmPath))) {
                                needsProcessing = true;
                            } else {
                                if (shouldRefreshExistingUrl(task, mapping.getLastGeneratedAt())) {
                                    needsProcessing = true;
                                }
                            }
                        }
                    }
                }

                if (needsProcessing) {
                    toProcess.add(v);
                } else {
                    summary.skippedCount++;
                }
                progressService.incProcessed(taskId);
            }

            progressService.markGenerating(taskId, toProcess.size());

            ExecutorService executor = Executors.newFixedThreadPool(Math.max(1, concurrency));
            try {
                ExecutorCompletionService<Void> completionService = new ExecutorCompletionService<>(executor);
                int submitted = 0;
                for (ScannedVideo v : toProcess) {
                    completionService.submit(() -> {
                        progressService.awaitIfPaused(taskId);
                        progressService.setCurrentFile(taskId, v.fileName);
                        try {
                            processVideo(task, v, outputBase, mappingByFileId, operator, summary);
                        } finally {
                            progressService.incProcessed(taskId);
                        }
                        return null;
                    });
                    submitted++;
                }
                for (int i = 0; i < submitted; i++) {
                    completionService.take().get();
                }
            } finally {
                executor.shutdown();
                try {
                    executor.awaitTermination(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }

            reconcileCloudDeletedVideos(task, existingMappings, scannedFileIds, operator, summary);

            if (summary.hasStrmChanges() && Boolean.TRUE.equals(task.getEmbyRefreshEnabled())) {
                MediaLibraryRefreshService refreshService = mediaLibraryRefreshServiceProvider.getIfAvailable();
                if (refreshService != null) {
                    refreshService.requestRefresh(task, operator);
                }
            }

            summary.durationMs = System.currentTimeMillis() - startMs;
            progressService.complete(taskId, VideoStrmRunSummaryDTO.builder()
                    .durationMs(summary.durationMs)
                    .scannedCount(summary.scannedCount)
                    .generatedCount(summary.generatedCount)
                    .refreshedCount(summary.refreshedCount)
                    .movedCount(summary.movedCount)
                    .deletedStrmCount(summary.deletedStrmCount)
                    .deletedCloudCount(summary.deletedCloudCount)
                    .failedCount(summary.failedCount)
                    .skippedCount(summary.skippedCount)
                    .build());

            log.info("STRM任务结束: taskId={}, taskName={}, status=SUCCESS, durationMs={}, scanned={}, generated={}, refreshed={}, moved={}, deletedStrm={}, deletedCloud={}, skipped={}, failed={}",
                    taskId, task.getTaskName(), summary.durationMs, summary.scannedCount, summary.generatedCount, summary.refreshedCount,
                    summary.movedCount, summary.deletedStrmCount, summary.deletedCloudCount, summary.skippedCount, summary.failedCount);
            return summary;
        } catch (Exception e) {
            progressService.fail(taskId, e.getMessage());
            log.error("STRM任务结束: taskId={}, taskName={}, status=FAILED, error={}", taskId, task.getTaskName(), e.getMessage(), e);
            if (e instanceof RuntimeException re) {
                throw re;
            }
            throw new RuntimeException(e);
        }
    }

    private void processVideo(VideoStrmTask task,
                              ScannedVideo video,
                              Path outputBase,
                              Map<String, VideoStrmMapping> mappingByFileId,
                              String operator,
                              RunSummary summary) {
        long startMs = System.currentTimeMillis();
        try {
            progressService.awaitIfPaused(task.getId());
            VideoStrmMapping mapping = mappingByFileId.get(video.fileId);
            String desiredStrmPath = computeStrmPath(outputBase, video.relativePath, video.fileName);
            String cloudFullPath = strmScanner.buildCloudFullPath(task, video.relativePath, video.fileName);

            if (mapping == null) {
                VideoStrmMapping newMapping = VideoStrmMapping.builder()
                        .taskId(task.getId())
                        .fileId(video.fileId)
                        .pickCode(video.pickCode)
                        .sha1(video.sha1)
                        .videoName(video.fileName)
                        .videoCid(video.cid)
                        .videoRelativePath(video.relativePath)
                        .strmPath(desiredStrmPath)
                        .status(VideoStrmMapping.Status.ACTIVE)
                        .build();
                mapping = mappingRepository.save(newMapping);
                mappingByFileId.put(video.fileId, mapping);
            } else {
                mapping.setPickCode(video.pickCode);
                mapping.setSha1(video.sha1);
                mapping.setVideoName(video.fileName);
                mapping.setVideoCid(video.cid);
                mapping.setVideoRelativePath(video.relativePath);
                mapping.setStatus(VideoStrmMapping.Status.ACTIVE);
                if (!Objects.equals(normalizePath(mapping.getStrmPath()), normalizePath(desiredStrmPath))) {
                    moveStrmFileIfExists(mapping.getStrmPath(), desiredStrmPath);
                    historyService.recordHistory(task, operator, com.synccloud.filesync.entity.VideoStrmHistory.OperationType.MOVE_STRM,
                            com.synccloud.filesync.entity.VideoStrmHistory.OperationStatus.SUCCESS,
                            video.fileName, desiredStrmPath, cloudFullPath, null, null, null, video.sha1);
                    summary.movedCount++;
                    mapping.setStrmPath(desiredStrmPath);
                }
            }

            boolean shouldGenerate = shouldRefresh(mapping.getLastGeneratedAt(), task.getUrlExpiryHours());
            Path strmPath = Paths.get(mapping.getStrmPath());
            if (!Files.exists(strmPath)) {
                shouldGenerate = true;
            }

            if (!shouldGenerate) {
                mappingRepository.save(mapping);
                summary.skippedCount++;
                return;
            }

            progressService.awaitIfPaused(task.getId());

            String generateMode = task.getGenerateMode();
            boolean isSeparateMode = "SEPARATE".equalsIgnoreCase(generateMode);
            boolean useRedirect = (task.getRedirectEnabled() != null ? task.getRedirectEnabled() : properties.getRedirect().isEnabled());

            String normalizedPlayUrl = null;
            if (isSeparateMode) {
                String baseUrl = getRedirectBaseUrl(task);
                normalizedPlayUrl = baseUrl + "/api/strm/redirect/" + mapping.getId();
                log.debug("SEPARATE mode: Using redirect URL for mapping {}: {}", mapping.getId(), normalizedPlayUrl);
            } else if (useRedirect) {
                String baseUrl = getRedirectBaseUrl(task);
                normalizedPlayUrl = baseUrl + "/api/strm/redirect/" + mapping.getId();
                log.debug("FULL mode + redirect: Using redirect URL for mapping {}: {}", mapping.getId(), normalizedPlayUrl);
            } else {
                if (video.pickCode == null || video.pickCode.isBlank()) {
                    throw new RuntimeException("缺少文件提取码 (pc)，无法获取播放地址");
                }
                String playUrl = strmProbeService.fetchPlayUrl(video.pickCode, strmScanner.getTargetAccountId(task));
                if (playUrl == null || playUrl.isEmpty()) {
                    throw new RuntimeException("未获取到播放地址");
                }
                normalizedPlayUrl = strmProbeService.normalizeStrmUrl(playUrl);
                if (normalizedPlayUrl == null || normalizedPlayUrl.isBlank()) {
                    throw new RuntimeException("播放地址无效");
                }
            }

            Files.createDirectories(strmPath.toAbsolutePath().normalize().getParent());
            progressService.awaitIfPaused(task.getId());

            String strmContent = (normalizedPlayUrl != null) ? (normalizedPlayUrl + "\n") : "\n";
            Files.writeString(strmPath, strmContent, java.nio.charset.StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);

            String urlHash = (normalizedPlayUrl != null) ? sha1Hex(normalizedPlayUrl) : null;
            boolean isRefresh = mapping.getLastGeneratedAt() != null;
            mapping.setLastPlayUrlHash(urlHash);
            mapping.setLastGeneratedAt(LocalDateTime.now());
            mapping.setLastError(null);
            mappingRepository.save(mapping);

            if (isRefresh) {
                summary.refreshedCount++;
                com.synccloud.filesync.entity.VideoStrmHistory.OperationType histType = isSeparateMode
                        ? com.synccloud.filesync.entity.VideoStrmHistory.OperationType.GENERATE
                        : com.synccloud.filesync.entity.VideoStrmHistory.OperationType.REFRESH_URL;
                historyService.recordHistory(task, operator, histType,
                        com.synccloud.filesync.entity.VideoStrmHistory.OperationStatus.SUCCESS,
                        video.fileName, strmPath.toString(), cloudFullPath, null, System.currentTimeMillis() - startMs, null, video.sha1);
            } else {
                summary.generatedCount++;
                historyService.recordHistory(task, operator, com.synccloud.filesync.entity.VideoStrmHistory.OperationType.GENERATE,
                        com.synccloud.filesync.entity.VideoStrmHistory.OperationStatus.SUCCESS,
                        video.fileName, strmPath.toString(), cloudFullPath, null, System.currentTimeMillis() - startMs, null, video.sha1);
            }
        } catch (Exception e) {
            summary.failedCount++;
            try {
                VideoStrmMapping mapping = mappingByFileId.get(video.fileId);
                if (mapping != null) {
                    mapping.setStatus(VideoStrmMapping.Status.FAILED);
                    mapping.setLastError(e.getMessage());
                    mappingRepository.save(mapping);
                }
            } catch (Exception ignored) {
            }
            historyService.recordHistory(task, operator, com.synccloud.filesync.entity.VideoStrmHistory.OperationType.GENERATE,
                    com.synccloud.filesync.entity.VideoStrmHistory.OperationStatus.FAILED,
                    video.fileName, null, strmScanner.buildCloudFullPath(task, video.relativePath, video.fileName),
                    null, System.currentTimeMillis() - startMs, e.getMessage(), video.sha1);
        }
    }

    private Set<String> handleLocalDeletedStrm(VideoStrmTask task,
                                               List<VideoStrmMapping> existingMappings,
                                               String operator,
                                               RunSummary summary) {
        Set<String> deletedFileIds = new HashSet<>();
        if (!Boolean.TRUE.equals(task.getDeleteCloudWhenStrmMissing())) {
            return deletedFileIds;
        }

        List<VideoStrmMapping> toDelete = new ArrayList<>();
        for (VideoStrmMapping m : existingMappings) {
            progressService.awaitIfPaused(task.getId());
            if (m.getStatus() != VideoStrmMapping.Status.ACTIVE) {
                continue;
            }
            Path strmPath = Paths.get(m.getStrmPath());
            if (Files.exists(strmPath)) {
                continue;
            }
            toDelete.add(m);
        }

        if (toDelete.isEmpty()) {
            return deletedFileIds;
        }

        List<String> fileIdsToDelete = new ArrayList<>();
        for (VideoStrmMapping m : toDelete) {
            if (m.getFileId() != null && !m.getFileId().isBlank()) {
                fileIdsToDelete.add(m.getFileId());
            }
        }

        long startMs = System.currentTimeMillis();
        try {
            if (!fileIdsToDelete.isEmpty()) {
                apiClient.deleteFiles(fileIdsToDelete, strmScanner.getTargetAccountId(task));
            }
            for (VideoStrmMapping m : toDelete) {
                m.setStatus(VideoStrmMapping.Status.DELETED);
                m.setLastError(null);
                mappingRepository.save(m);
                deletedFileIds.add(m.getFileId());
                summary.deletedCloudCount++;
                historyService.recordHistory(task, operator, com.synccloud.filesync.entity.VideoStrmHistory.OperationType.DELETE_CLOUD,
                        com.synccloud.filesync.entity.VideoStrmHistory.OperationStatus.SUCCESS,
                        m.getVideoName(), m.getStrmPath(), strmScanner.buildCloudFullPath(task, m.getVideoRelativePath(), m.getVideoName()),
                        null, System.currentTimeMillis() - startMs, null, m.getSha1());
            }
        } catch (Exception e) {
            for (VideoStrmMapping m : toDelete) {
                historyService.recordHistory(task, operator, com.synccloud.filesync.entity.VideoStrmHistory.OperationType.DELETE_CLOUD,
                        com.synccloud.filesync.entity.VideoStrmHistory.OperationStatus.FAILED,
                        m.getVideoName(), m.getStrmPath(), strmScanner.buildCloudFullPath(task, m.getVideoRelativePath(), m.getVideoName()),
                        null, System.currentTimeMillis() - startMs, e.getMessage(), m.getSha1());
            }
        }
        return deletedFileIds;
    }

    private void reconcileCloudDeletedVideos(VideoStrmTask task,
                                             List<VideoStrmMapping> existingMappings,
                                             Set<String> scannedFileIds,
                                             String operator,
                                             RunSummary summary) {
        if (!Boolean.TRUE.equals(task.getDeleteStrmWhenCloudMissing())) {
            return;
        }
        for (VideoStrmMapping m : existingMappings) {
            progressService.awaitIfPaused(task.getId());
            if (m.getStatus() != VideoStrmMapping.Status.ACTIVE) {
                continue;
            }
            if (scannedFileIds.contains(m.getFileId())) {
                continue;
            }
            long startMs = System.currentTimeMillis();
            try {
                Path strmPath = Paths.get(m.getStrmPath());
                Files.deleteIfExists(strmPath);
                m.setStatus(VideoStrmMapping.Status.DELETED);
                m.setLastError(null);
                mappingRepository.save(m);
                summary.deletedStrmCount++;
                historyService.recordHistory(task, operator, com.synccloud.filesync.entity.VideoStrmHistory.OperationType.DELETE_STRM,
                        com.synccloud.filesync.entity.VideoStrmHistory.OperationStatus.SUCCESS,
                        m.getVideoName(), m.getStrmPath(), strmScanner.buildCloudFullPath(task, m.getVideoRelativePath(), m.getVideoName()),
                        null, System.currentTimeMillis() - startMs, null, m.getSha1());
            } catch (Exception e) {
                historyService.recordHistory(task, operator, com.synccloud.filesync.entity.VideoStrmHistory.OperationType.DELETE_STRM,
                        com.synccloud.filesync.entity.VideoStrmHistory.OperationStatus.FAILED,
                        m.getVideoName(), m.getStrmPath(), strmScanner.buildCloudFullPath(task, m.getVideoRelativePath(), m.getVideoName()),
                        null, System.currentTimeMillis() - startMs, e.getMessage(), m.getSha1());
            }
        }
    }

    private String getCloudAccountName(Long cloudAccountId) {
        if (cloudAccountId == null || cloudAccountId == 0L) {
            return "115-默认账号";
        }
        try {
            return historyService.resolveCloudAccountDisplayName(cloudAccountId);
        } catch (Exception e) {
            log.debug("Failed to get account name for id: {}", cloudAccountId, e);
            return "115-账号" + cloudAccountId;
        }
    }

    private String computeStrmPath(Path outputBase, String relativePath, String videoName) {
        String sanitizedName = sanitizeFileName(videoName);
        int dot = sanitizedName.lastIndexOf('.');
        String base = dot > 0 ? sanitizedName.substring(0, dot) : sanitizedName;
        String strmName = base + ".strm";
        if (relativePath == null || relativePath.isEmpty()) {
            return outputBase.resolve(strmName).toString();
        }
        return outputBase.resolve(relativePath.replace("/", java.io.File.separator)).resolve(strmName).toString();
    }

    private void moveStrmFileIfExists(String oldPath, String newPath) {
        try {
            if (oldPath == null || newPath == null) return;
            Path src = Paths.get(oldPath);
            if (!Files.exists(src)) return;
            Path dst = Paths.get(newPath);
            Files.createDirectories(dst.getParent());
            Files.move(src, dst, StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) {
            throw new RuntimeException("移动STRM失败: " + e.getMessage(), e);
        }
    }

    private boolean shouldRefresh(LocalDateTime lastGeneratedAt, Integer expiryHours) {
        if (lastGeneratedAt == null) return true;
        int hours = (expiryHours != null && expiryHours > 0) ? expiryHours : properties.getEffectiveDefaultUrlExpiryHours();
        Duration age = Duration.between(lastGeneratedAt, LocalDateTime.now());
        return age.toHours() >= Math.max(1, hours - 1);
    }

    private boolean shouldRefreshExistingUrl(VideoStrmTask task, LocalDateTime lastGeneratedAt) {
        if (!isScheduledUrlRefreshEnabled(task)) {
            return false;
        }
        if (usesRedirectUrl(task)) {
            return false;
        }
        return shouldRefresh(lastGeneratedAt, task.getUrlExpiryHours());
    }

    private boolean isScheduledUrlRefreshEnabled(VideoStrmTask task) {
        String refreshMode = task.getRefreshMode();
        return "SCHEDULED".equalsIgnoreCase(refreshMode) || "ALL".equalsIgnoreCase(refreshMode);
    }

    private boolean usesRedirectUrl(VideoStrmTask task) {
        boolean isSeparateMode = "SEPARATE".equalsIgnoreCase(task.getGenerateMode());
        boolean useRedirect = task.getRedirectEnabled() != null
                ? task.getRedirectEnabled()
                : properties.getRedirect().isEnabled();
        return isSeparateMode || useRedirect;
    }

    private String getRedirectBaseUrl(VideoStrmTask task) {
        String taskBaseUrl = RedirectUrlUtils.normalizeBaseUrl(task.getRedirectBaseUrl());
        if (taskBaseUrl != null) {
            return taskBaseUrl;
        }
        String defaultBaseUrl = properties.getRedirect() != null
                ? RedirectUrlUtils.normalizeBaseUrl(properties.getRedirect().getBaseUrl())
                : null;
        return defaultBaseUrl != null ? defaultBaseUrl : "http://localhost:8080";
    }

    private String sha1Hex(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] bytes = md.digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : bytes) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
    }

    private String sanitizeFileName(String name) {
        if (name == null) return "unknown";
        return name.replaceAll("[<>:\"/\\\\|?*]", "_").trim();
    }

    private String sanitizePathSegment(String name) {
        return sanitizeFileName(name);
    }

    private String normalizePath(String p) {
        if (p == null) return null;
        return Paths.get(p).toAbsolutePath().normalize().toString();
    }

    private void validateOutputPath(String outputBasePath) {
        if (outputBasePath == null || outputBasePath.isBlank()) {
            throw new IllegalArgumentException("输出目录不能为空");
        }
        if (properties.getOutputRoot() == null || properties.getOutputRoot().isBlank() || "*".equals(properties.getOutputRoot().trim())) {
            return;
        }
        Path allowedRoot = Paths.get(properties.getOutputRoot()).toAbsolutePath().normalize();
        Path out = Paths.get(outputBasePath).toAbsolutePath().normalize();
        if (!out.startsWith(allowedRoot)) {
            throw new IllegalArgumentException("输出路径不在允许范围内: " + out + "（允许根目录: " + allowedRoot + "；可通过 video-strm.output-root 或环境变量 VIDEO_STRM_OUTPUT_ROOT 修改）");
        }
    }
}
