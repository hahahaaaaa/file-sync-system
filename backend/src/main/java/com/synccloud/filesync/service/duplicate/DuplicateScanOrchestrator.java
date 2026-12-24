package com.synccloud.filesync.service.duplicate;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.config.DuplicateProperties;
import com.synccloud.filesync.dto.DuplicateProgressDTO;
import com.synccloud.filesync.entity.DuplicateFile;
import com.synccloud.filesync.entity.DuplicateGroup;
import com.synccloud.filesync.entity.DuplicateTask;
import com.synccloud.filesync.repository.DuplicateFileRepository;
import com.synccloud.filesync.repository.DuplicateGroupRepository;
import com.synccloud.filesync.repository.DuplicateTaskRepository;
import com.synccloud.filesync.service.Cloud115AccountIssueService;
import com.synccloud.filesync.service.DirectoryCacheService;
import com.synccloud.filesync.service.DuplicateAnalyzerService;
import com.synccloud.filesync.service.DuplicateFilterService;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/**
 * 重复文件扫描编排器
 * <p>
 * 负责协调扫描流程、进度追踪、结果持久化
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DuplicateScanOrchestrator {

    private final DuplicateProperties duplicateProperties;
    private final DuplicateAnalyzerService analyzerService;
    private final DuplicateFilterService filterService;
    private final DuplicateGroupRepository groupRepository;
    private final DuplicateFileRepository fileRepository;
    private final DuplicateTaskRepository taskRepository;
    private final CloudDuplicateScanner cloudDuplicateScanner;
    private final LocalDuplicateScanner localDuplicateScanner;
    private final DuplicateHistoryService historyService;
    private final DirectoryCacheService directoryCacheService;
    private final Cloud115AccountIssueService cloud115AccountIssueService;
    private final SimpMessagingTemplate messagingTemplate;
    private final MeterRegistry meterRegistry;
    private final ObjectMapper objectMapper;

    private final AtomicBoolean isScanning = new AtomicBoolean(false);
    private volatile DuplicateProgressDTO currentProgress;
    private final AtomicBoolean stopRequested = new AtomicBoolean(false);

    // ==================== 扫描状态查询 ====================

    public boolean isScanning() {
        return isScanning.get();
    }

    public DuplicateProgressDTO getProgress() {
        return currentProgress;
    }

    // ==================== 暂停/停止控制 ====================

    public void checkStop(Long taskId) {
        if (stopRequested.get()) {
            throw new ScanPausedException();
        }
    }

    public void requestStop() {
        stopRequested.set(true);
    }

    public void resetStop() {
        stopRequested.set(false);
    }

    // ==================== 广播进度 ====================

    public void broadcastProgress() {
        if (currentProgress != null) {
            messagingTemplate.convertAndSend("/topic/duplicate-progress", currentProgress);
        }
    }

    // ==================== 异步扫描入口 ====================

    @Async
    public void scanDuplicatesAsync(List<String> cloudDirectories, List<String> localDirectories) {
        doScan(cloudDirectories, localDirectories, null);
    }

    @Async
    public void scanDuplicatesAsync(List<String> cloudDirectories, List<String> localDirectories, Long taskId) {
        doScan(cloudDirectories, localDirectories, taskId);
    }

    private void doScan(List<String> cloudDirectories, List<String> localDirectories, Long taskId) {
        if (!isScanning.compareAndSet(false, true)) {
            log.warn("扫描任务已在进行中");
            return;
        }

        stopRequested.set(false);

        try {
            log.info("开始扫描重复文件, 云端目录: {}, 本地目录: {}", cloudDirectories, localDirectories);

            List<String> types = new ArrayList<>();
            List<String> suffixes = new ArrayList<>();
            String customRegex = null;
            if (taskId != null) {
                DuplicateTask t = taskRepository.findById(taskId).orElse(null);
                if (t != null) {
                    types = fromJsonStringList(t.getIncludeTypes());
                    suffixes = fromJsonStringList(t.getIncludeSuffixes());
                    customRegex = t.getCustomRegex();
                }
            }
            if (types == null) types = new ArrayList<>();
            if (suffixes == null) suffixes = new ArrayList<>();

            currentProgress = DuplicateProgressDTO.builder()
                    .taskId(taskId)
                    .scannedFiles(0)
                    .totalFiles(0)
                    .duplicateGroups(0)
                    .duplicateFiles(0)
                    .progressPercent(0)
                    .status("SCANNING")
                    .currentPhase("扫描中...")
                    .build();

            broadcastProgress();

            List<Map<String, Object>> allFiles = new ArrayList<>();
            AtomicInteger scannedCount = new AtomicInteger(0);

            Runnable stopChecker = () -> {
                if (stopRequested.get()) {
                    throw new ScanPausedException();
                }
            };

            if (cloudDirectories != null && !cloudDirectories.isEmpty()
                    || (cloudDirectories == null || cloudDirectories.isEmpty())) {
                ScanContext cloudContext = new ScanContext(
                        cloudDirectories != null ? cloudDirectories : Collections.emptyList(),
                        types, suffixes, taskId, stopRequested, scannedCount, currentProgress, messagingTemplate, stopChecker);
                List<Map<String, Object>> cloudFiles = cloudDuplicateScanner.scan(cloudContext);
                allFiles.addAll(cloudFiles);
            }

            if (localDirectories != null && !localDirectories.isEmpty()) {
                ScanContext localContext = new ScanContext(
                        localDirectories, types, suffixes, taskId, stopRequested, scannedCount, currentProgress, messagingTemplate, stopChecker);
                List<Map<String, Object>> localFiles = localDuplicateScanner.scan(localContext);
                allFiles.addAll(localFiles);
            }

            currentProgress.setTotalFiles(allFiles.size());
            currentProgress.setStatus("ANALYZING");
            currentProgress.setCurrentPhase("分析重复文件...");
            broadcastProgress();

            // 过滤白名单文件（批量查询，避免 N+1）
            List<String> allFileIds = allFiles.stream()
                    .map(f -> (String) f.get("fid"))
                    .filter(Objects::nonNull)
                    .collect(Collectors.toList());
            List<String> allFileNames = allFiles.stream()
                    .map(f -> (String) f.get("fn"))
                    .filter(Objects::nonNull)
                    .collect(Collectors.toList());
            List<String> allBaseCodes = allFileNames.stream()
                    .map(analyzerService::extractBaseCode)
                    .filter(c -> c != null && !c.isEmpty())
                    .distinct()
                    .collect(Collectors.toList());
            java.util.Set<String> whitelistedFileIds = filterService.getWhitelistedFileIds(allFileIds);
            java.util.Set<String> whitelistedBaseCodes = filterService.getWhitelistedBaseCodes(allBaseCodes);
            java.util.Set<String> whitelistedFileNames = filterService.getWhitelistedFileNames(allFileNames);

            List<Map<String, Object>> filteredFiles = allFiles.stream()
                    .filter(f -> {
                        String fid = (String) f.get("fid");
                        String fn = (String) f.get("fn");
                        if (fid != null && whitelistedFileIds.contains(fid)) return false;
                        String code = analyzerService.extractBaseCode(fn);
                        if (code != null && !code.isEmpty() && whitelistedBaseCodes.contains(code)) return false;
                        if (fn != null && whitelistedFileNames.contains(filterService.normalizeFilterFilename(fn))) return false;
                        // 黑名单文件必须保留在重复组中并标记，不能在扫描阶段过滤掉。
                        return true;
                    })
                    .collect(Collectors.toList());

            // 检测重复
            List<Map.Entry<DuplicateGroup.DuplicateType, List<Map<String, Object>>>> typedDuplicates = new ArrayList<>();
            final Long finalTaskId = taskId;

            if (isDuplicateCheckBySha1(taskId)) {
                checkStop(taskId);
                currentProgress.setCurrentPhase("按SHA1检测重复...");
                broadcastProgress();
                analyzerService.findDuplicatesBySha1(filteredFiles, () -> checkStop(finalTaskId))
                        .forEach(g -> typedDuplicates.add(Map.entry(DuplicateGroup.DuplicateType.BY_SHA1, g)));
            }

            if (isDuplicateCheckByCode(taskId)) {
                checkStop(taskId);
                currentProgress.setCurrentPhase("按番号检测重复...");
                broadcastProgress();
                analyzerService.findDuplicatesByCode(filteredFiles, () -> checkStop(finalTaskId))
                        .forEach(g -> typedDuplicates.add(Map.entry(DuplicateGroup.DuplicateType.BY_CODE, g)));
            }

            if (isDuplicateCheckBySize(taskId)) {
                checkStop(taskId);
                currentProgress.setCurrentPhase("按大小检测重复...");
                broadcastProgress();
                analyzerService.findDuplicatesBySize(filteredFiles, () -> checkStop(finalTaskId))
                        .forEach(g -> typedDuplicates.add(Map.entry(DuplicateGroup.DuplicateType.BY_SIZE, g)));
            }

            if (isDuplicateCheckByName(taskId)) {
                checkStop(taskId);
                currentProgress.setCurrentPhase("按文件名检测重复...");
                broadcastProgress();
                analyzerService.findDuplicatesByName(filteredFiles, () -> checkStop(finalTaskId))
                        .forEach(g -> typedDuplicates.add(Map.entry(DuplicateGroup.DuplicateType.BY_NAME, g)));
            }

            List<String> regexRules = analyzerService.parseCustomRegexRules(customRegex);
            if (!regexRules.isEmpty()) {
                for (int i = 0; i < regexRules.size(); i++) {
                    checkStop(taskId);
                    currentProgress.setCurrentPhase("按自定义规则检测重复... (" + (i + 1) + "/" + regexRules.size() + ")");
                    broadcastProgress();
                    analyzerService.findDuplicatesByRegex(filteredFiles, regexRules.get(i), () -> checkStop(finalTaskId))
                            .forEach(g -> typedDuplicates.add(Map.entry(DuplicateGroup.DuplicateType.BY_REGEX, g)));
                }
            }

            // 去重（不同策略可能找到同一组文件）
            List<Map.Entry<DuplicateGroup.DuplicateType, List<Map<String, Object>>>> deduped = analyzerService.deduplicateTypedGroups(typedDuplicates);

            // 保存结果到数据库（带事务）
            saveDuplicateGroupsTyped(deduped, taskId);

            int groupCount = deduped.size();
            int fileCount = deduped.stream().mapToInt(e -> e.getValue().size()).sum();

            if (taskId != null) {
                DuplicateTask task = taskRepository.findById(taskId).orElse(null);
                if (task != null) {
                    task.setDuplicateGroups(groupCount);
                    task.setDuplicateFiles(fileCount);
                    task.setTotalFiles(currentProgress.getTotalFiles());
                    task.setScannedFiles(currentProgress.getScannedFiles());
                    task.setStatus(DuplicateTask.TaskStatus.IDLE);
                    taskRepository.save(task);
                    log.info("更新任务统计: taskId={}, groups={}, files={}", taskId, groupCount, fileCount);
                }
            }

            currentProgress.setDuplicateGroups(groupCount);
            currentProgress.setDuplicateFiles(fileCount);
            currentProgress.setProgressPercent(100);
            currentProgress.setStatus("COMPLETED");
            currentProgress.setCurrentPhase("完成");
            broadcastProgress();

            Counter.builder("duplicate.scan.completed")
                    .tag("groups", String.valueOf(deduped.size()))
                    .register(meterRegistry)
                    .increment();

            log.info("扫描完成，发现 {} 组重复文件", deduped.size());

        } catch (java.util.concurrent.CompletionException e) {
            if (e.getCause() instanceof ScanPausedException) {
                if (currentProgress != null) {
                    currentProgress.setStatus("PAUSED");
                    currentProgress.setCurrentPhase("已暂停");
                    broadcastProgress();
                }
            } else {
                throw e;
            }
        } catch (ScanPausedException e) {
            if (currentProgress != null) {
                currentProgress.setStatus("PAUSED");
                currentProgress.setCurrentPhase("已暂停");
                broadcastProgress();
            }
        } catch (Exception e) {
            log.error("扫描重复文件失败", e);
            if (currentProgress != null) {
                currentProgress.setStatus("ERROR");
                currentProgress.setCurrentPhase("错误: " + e.getMessage());
                broadcastProgress();
            }
        } finally {
            isScanning.set(false);
            stopRequested.set(false);
        }
    }

    // ==================== 检测配置读取 ====================

    private boolean isDuplicateCheckBySha1(Long taskId) {
        return duplicateProperties.isCheckBySha1();
    }

    private boolean isDuplicateCheckByCode(Long taskId) {
        if (taskId != null) {
            DuplicateTask t = taskRepository.findById(taskId).orElse(null);
            if (t != null) return t.isCheckByCode();
        }
        return duplicateProperties.isCheckByCode();
    }

    private boolean isDuplicateCheckBySize(Long taskId) {
        if (taskId != null) {
            DuplicateTask t = taskRepository.findById(taskId).orElse(null);
            if (t != null) return t.isCheckBySize();
        }
        return duplicateProperties.isCheckBySize();
    }

    private boolean isDuplicateCheckByName(Long taskId) {
        if (taskId != null) {
            DuplicateTask t = taskRepository.findById(taskId).orElse(null);
            if (t != null) return t.isCheckByName();
        }
        return duplicateProperties.isCheckByName();
    }

    // ==================== 结果持久化 ====================

    @Transactional
    public void saveDuplicateGroups(List<List<Map<String, Object>>> duplicates) {
        log.info("保存重复组（无类型）: 组数={}", duplicates != null ? duplicates.size() : 0);
        saveDuplicateGroups(duplicates, null);
    }

    @Transactional
    public void saveDuplicateGroups(List<List<Map<String, Object>>> duplicates, Long taskId) {
        log.info("保存重复组: taskId={}, 组数={}", taskId, duplicates != null ? duplicates.size() : 0);
        List<Map.Entry<DuplicateGroup.DuplicateType, List<Map<String, Object>>>> typed = duplicates.stream()
                .map(g -> Map.entry(DuplicateGroup.DuplicateType.BY_CODE, g))
                .collect(Collectors.toList());
        saveDuplicateGroupsTyped(typed, taskId);
    }

    @Transactional
    public void saveDuplicateGroupsTyped(List<Map.Entry<DuplicateGroup.DuplicateType, List<Map<String, Object>>>> duplicates, Long taskId) {
        log.info("保存重复组（带类型）: taskId={}, 组数={}", taskId, duplicates != null ? duplicates.size() : 0);
        boolean fetchFileDetails = true;
        if (taskId != null) {
            fetchFileDetails = taskRepository.findById(taskId)
                    .map(DuplicateTask::isFetchFileDetails)
                    .orElse(true);
        }

        List<DuplicateGroup> oldGroups;
        if (taskId != null) {
            oldGroups = groupRepository.findByTaskIdAndStatus(taskId, DuplicateGroup.ProcessStatus.PENDING);
        } else {
            oldGroups = groupRepository.findByStatus(DuplicateGroup.ProcessStatus.PENDING).stream()
                    .filter(g -> g.getTaskId() == null)
                    .collect(Collectors.toList());
        }

        List<Map<String, Object>> duplicateFiles = duplicates == null ? Collections.emptyList()
                : duplicates.stream().filter(Objects::nonNull).flatMap(entry -> entry.getValue().stream()).toList();
        List<String> duplicateFileIds = duplicateFiles.stream()
                .map(file -> (String) file.get("fid"))
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        List<String> duplicateFileNames = duplicateFiles.stream()
                .map(file -> (String) file.get("fn"))
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        java.util.Set<String> blacklistedFileIds = filterService.getBlacklistedFileIds(duplicateFileIds);
        java.util.Set<String> blacklistedFileNames = filterService.getBlacklistedFileNames(duplicateFileNames);

        for (DuplicateGroup g : oldGroups) {
            fileRepository.findByGroupId(g.getId()).forEach(fileRepository::delete);
            groupRepository.delete(g);
        }

        int threads = Math.max(4, Math.min(20, Runtime.getRuntime().availableProcessors() * 2));
        ExecutorService dirInfoExecutor = Executors.newFixedThreadPool(threads);
        ConcurrentHashMap<String, CompletableFuture<String>> dirPathFutures = new ConcurrentHashMap<>();
        try {
            if (fetchFileDetails) {
                for (Map.Entry<DuplicateGroup.DuplicateType, List<Map<String, Object>>> entry : duplicates) {
                    List<Map<String, Object>> group = entry.getValue();
                    if (group == null || group.isEmpty()) continue;
                    if (group.size() > 10) continue;
                    for (Map<String, Object> file : group) {
                        String source = (String) file.getOrDefault("source", "CLOUD");
                        if ("LOCAL".equals(source)) continue;
                        String parentId = (String) file.getOrDefault("pid", (String) file.getOrDefault("directoryId", null));
                        if (parentId == null || parentId.isEmpty()) continue;
                        dirPathFutures.computeIfAbsent(parentId, pid -> CompletableFuture.supplyAsync(() -> {
                            try {
                                Map<String, Object> dirInfo = directoryCacheService.getDirectoryInfo(pid);
                                Object p = dirInfo != null ? dirInfo.get("path") : null;
                                return p != null ? String.valueOf(p) : null;
                            } catch (Exception ignored) {
                                return null;
                            }
                        }, dirInfoExecutor));
                    }
                }
            }

            for (Map.Entry<DuplicateGroup.DuplicateType, List<Map<String, Object>>> entry : duplicates) {
                DuplicateGroup.DuplicateType duplicateType = entry.getKey();
                List<Map<String, Object>> group = entry.getValue();
                if (group == null || group.isEmpty()) continue;

                Map<String, Object> firstFile = group.get(0);
                String baseCode = analyzerService.extractBaseCode((String) firstFile.get("fn"));
                Long fileSize = (Long) firstFile.get("fs");

                DuplicateGroup duplicateGroup = DuplicateGroup.builder()
                        .taskId(taskId)
                        .groupKey(UUID.randomUUID().toString())
                        .duplicateType(duplicateType)
                        .baseCode(baseCode)
                        .fileSize(fileSize)
                        .fileCount(group.size())
                        .status(DuplicateGroup.ProcessStatus.PENDING)
                        .build();

                duplicateGroup = groupRepository.save(duplicateGroup);

                Map<String, Object> recommendedFile = analyzerService.chooseRecommendedFile(group);

                boolean skipPaths = group.size() > 10;

                List<DuplicateFile> filesToSave = new ArrayList<>();
                for (Map<String, Object> file : group) {
                    boolean isRecommended = file.equals(recommendedFile);
                    String source = (String) file.getOrDefault("source", "CLOUD");
                    String localPath = (String) file.get("localPath");
                    String fileNameVal = (String) file.get("fn");
                    String fid = (String) file.get("fid");
                    boolean isBlacklisted = (fid != null && blacklistedFileIds.contains(fid))
                            || (fileNameVal != null && blacklistedFileNames.contains(filterService.normalizeFilterFilename(fileNameVal)));

                    String cloudPath = null;
                    if (!skipPaths && !"LOCAL".equals(source)) {
                        String parentId = (String) file.getOrDefault("pid", (String) file.getOrDefault("directoryId", null));
                        try {
                            String dirPath = parentId != null ? dirPathFutures.getOrDefault(parentId, CompletableFuture.completedFuture(null)).join() : null;
                            if (dirPath != null && fileNameVal != null) {
                                cloudPath = (dirPath.endsWith("/") ? dirPath : dirPath + "/") + fileNameVal;
                            } else if (fileNameVal != null) {
                                cloudPath = "/" + fileNameVal;
                            }
                        } catch (Exception ignored) {
                            cloudPath = fileNameVal != null ? ("/" + fileNameVal) : null;
                        }
                    }

                    filesToSave.add(DuplicateFile.builder()
                            .groupId(duplicateGroup.getId())
                            .fileId(fid)
                            .pickCode((String) file.get("pc"))
                            .fileName(fileNameVal)
                            .filePath(cloudPath)
                            .fileSize((Long) file.get("fs"))
                            .baseCode(analyzerService.extractBaseCode(fileNameVal))
                            .source("LOCAL".equals(source) ? DuplicateFile.FileSource.LOCAL : DuplicateFile.FileSource.CLOUD)
                            .localPath(localPath)
                            .recommended(isRecommended)
                            .selected(isRecommended)
                            .blacklisted(isBlacklisted)
                            .action(DuplicateFile.FileAction.PENDING)
                            .build());
                }
                fileRepository.saveAll(filesToSave);

                duplicateGroup.setRecommendedKeepFileId((String) recommendedFile.get("fid"));
                groupRepository.save(duplicateGroup);
            }
        } finally {
            dirInfoExecutor.shutdown();
            try {
                dirInfoExecutor.awaitTermination(30, TimeUnit.SECONDS);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private List<String> fromJsonStringList(String json) {
        if (json == null || json.isEmpty()) return Collections.emptyList();
        try {
            return objectMapper.readValue(json, new TypeReference<List<String>>() {});
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }
}
