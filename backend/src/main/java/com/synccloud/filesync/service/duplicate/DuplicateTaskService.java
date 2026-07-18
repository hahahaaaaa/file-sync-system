package com.synccloud.filesync.service.duplicate;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.dto.CloudDirectoryRef;
import com.synccloud.filesync.dto.DuplicateTaskDTO;
import com.synccloud.filesync.dto.DuplicateProgressDTO;
import com.synccloud.filesync.dto.PendingDuplicateStatsDTO;
import com.synccloud.filesync.entity.DuplicateGroup;
import com.synccloud.filesync.entity.DuplicateHistory;
import com.synccloud.filesync.entity.DuplicateTask;
import com.synccloud.filesync.entity.OAuthToken;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.DuplicateFileRepository;
import com.synccloud.filesync.repository.DuplicateGroupRepository;
import com.synccloud.filesync.repository.DuplicateTaskRepository;
import com.synccloud.filesync.client.Cloud115ApiClient;
import com.synccloud.filesync.scheduler.DuplicateSchedulerService;
import com.synccloud.filesync.service.Cloud115AccountIssueService;
import com.synccloud.filesync.service.CloudAccountService;
import com.synccloud.filesync.service.DirectoryCacheService;
import com.synccloud.filesync.service.OAuthService;
import com.synccloud.filesync.storage.StorageProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * 排重任务管理服务
 * <p>
 * 负责任务的增删改查、启停、调度
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DuplicateTaskService {

    private final DuplicateTaskRepository taskRepository;
    private final DuplicateGroupRepository groupRepository;
    private final DuplicateFileRepository fileRepository;
    private final Cloud115ApiClient apiClient;
    private final OAuthService oAuthService;
    private final CloudAccountService cloudAccountService;
    private final Cloud115AccountIssueService cloud115AccountIssueService;
    private final DirectoryCacheService directoryCacheService;
    private final ObjectMapper objectMapper;
    private final DuplicateSchedulerService duplicateSchedulerService;
    private final DuplicateScanOrchestrator scanOrchestrator;
    private final DuplicateHistoryService historyService;

    public List<DuplicateTaskDTO> getAllTasks() {
        return taskRepository.findAllByOrderByCreatedAtDesc().stream()
                .map(t -> convertToTaskDTO(t, historyService.getPendingDuplicateStats(t.getId())))
                .collect(Collectors.toList());
    }

    @Transactional
    public DuplicateTaskDTO createTask(DuplicateTaskDTO dto) {
        List<CloudDirectoryRef> normalizedCloudDirs = normalizeCloudDirectoriesForSave(dto.getCloudDirectories(), dto.isFetchFileDetails());
        DuplicateTask task = DuplicateTask.builder()
                .taskName(dto.getTaskName())
                .description(dto.getDescription())
                .cloudDirectories(toJsonCloudDirs(normalizedCloudDirs))
                .cloudAccountType(dto.getCloudAccountType())
                .cloudAccountId(dto.getCloudAccountId())
                .executionMode(parseExecutionMode(dto.getExecutionMode()))
                .localDirectories(toJsonStringList(dto.getLocalDirectories()))
                .includeTypes(toJsonStringList(dto.getIncludeTypes()))
                .includeSuffixes(toJsonStringList(dto.getIncludeSuffixes()))
                .checkByCode(dto.isCheckByCode())
                .checkBySize(dto.isCheckBySize())
                .checkByName(dto.isCheckByName())
                .customRegex(dto.getCustomRegex())
                .fetchFileDetails(dto.isFetchFileDetails())
                .scheduleEnabled(dto.isScheduleEnabled())
                .cronExpression(dto.getCronExpression())
                .status(DuplicateTask.TaskStatus.IDLE)
                .build();
        task = taskRepository.save(task);
        log.info("创建排重任务: {}", task.getTaskName());
        return convertToTaskDTO(task);
    }

    @Transactional
    public DuplicateTaskDTO updateTask(DuplicateTaskDTO dto) {
        DuplicateTask task = taskRepository.findById(dto.getId())
                .orElseThrow(() -> new RuntimeException("任务不存在: " + dto.getId()));
        task.setTaskName(dto.getTaskName());
        task.setDescription(dto.getDescription());
        List<CloudDirectoryRef> normalizedCloudDirs = normalizeCloudDirectoriesForSave(dto.getCloudDirectories(), dto.isFetchFileDetails());
        task.setCloudDirectories(toJsonCloudDirs(normalizedCloudDirs));
        task.setCloudAccountType(dto.getCloudAccountType());
        task.setCloudAccountId(dto.getCloudAccountId());
        if (dto.getExecutionMode() != null && !dto.getExecutionMode().isBlank()) {
            task.setExecutionMode(parseExecutionMode(dto.getExecutionMode()));
        }
        task.setLocalDirectories(toJsonStringList(dto.getLocalDirectories()));
        task.setIncludeTypes(toJsonStringList(dto.getIncludeTypes()));
        task.setIncludeSuffixes(toJsonStringList(dto.getIncludeSuffixes()));
        task.setCheckByCode(dto.isCheckByCode());
        task.setCheckBySize(dto.isCheckBySize());
        task.setCheckByName(dto.isCheckByName());
        task.setCustomRegex(dto.getCustomRegex());
        task.setFetchFileDetails(dto.isFetchFileDetails());
        task.setCronExpression(dto.getCronExpression());
        task = taskRepository.save(task);
        log.info("更新排重任务: {}", task.getTaskName());
        return convertToTaskDTO(task);
    }

    @Transactional
    public void deleteTask(Long taskId) {
        List<DuplicateGroup> groups = groupRepository.findByTaskId(taskId);
        for (DuplicateGroup group : groups) {
            fileRepository.deleteByGroupId(group.getId());
        }
        groupRepository.deleteByTaskId(taskId);
        taskRepository.deleteById(taskId);
        log.info("删除排重任务: {}", taskId);
    }

    @Async
    public void runTask(Long taskId) {
        DuplicateTask task = taskRepository.findById(taskId)
                .orElseThrow(() -> new RuntimeException("任务不存在: " + taskId));
        if (task.getExecutionMode() == DuplicateTask.ExecutionMode.CLIENT) {
            task.setStatus(DuplicateTask.TaskStatus.IDLE);
            task.setLastRunTime(LocalDateTime.now());
            taskRepository.save(task);
            historyService.recordHistory(taskId,
                    DuplicateHistory.OperationType.IGNORE,
                    task.getTaskName(), null, null, null, null, null,
                    DuplicateHistory.OperationStatus.SKIPPED,
                    "客户端排重任务由 Windows 客户端执行，后端不扫描本机路径");
            throw new BusinessException("客户端排重任务需要由 Windows 客户端执行");
        }

        if (task.getCloudAccountId() != null && !task.getCloudAccountId().isBlank()) {
            String actualAccountId = resolveActualAccountId(
                    "BAIDU_PAN".equals(task.getCloudAccountType()) ? StorageProvider.BAIDU_PAN : StorageProvider.CLOUD115,
                    task.getCloudAccountId()
            );
            if ("BAIDU_PAN".equals(task.getCloudAccountType())) {
                oAuthService.setActiveAccount(StorageProvider.BAIDU_PAN, actualAccountId);
            } else if ("CLOUD115".equals(task.getCloudAccountType())) {
                oAuthService.setActiveAccount(StorageProvider.CLOUD115, actualAccountId);
            }
        }

        if (cloud115AccountIssueService != null && cloud115AccountIssueService.isBlocked()) {
            if (!"BAIDU_PAN".equals(task.getCloudAccountType())) {
                task.setStatus(DuplicateTask.TaskStatus.PAUSED);
                task.setLastRunTime(LocalDateTime.now());
                taskRepository.save(task);
                historyService.recordHistory(taskId,
                        DuplicateHistory.OperationType.ACCOUNT_ISSUE_PAUSE,
                        task.getTaskName(), null, null, null, null, null,
                        DuplicateHistory.OperationStatus.SKIPPED,
                        "115账号异常：请在手机App完成验证/激活后继续");
                return;
            }
        }

        List<CloudDirectoryRef> cloudDirRefs = fromJsonCloudDirs(task.getCloudDirectories());
        List<String> cloudDirs = resolveCloudDirectoryIds(cloudDirRefs, taskId, task.isFetchFileDetails());
        List<String> localDirs = fromJsonStringList(task.getLocalDirectories());

        task.setStatus(DuplicateTask.TaskStatus.SCANNING);
        task.setLastRunTime(LocalDateTime.now());
        taskRepository.save(task);

        scanOrchestrator.scanDuplicatesAsync(cloudDirs, localDirs, taskId);
    }

    @Transactional
    public void toggleTaskSchedule(Long taskId, boolean enabled) {
        DuplicateTask task = taskRepository.findById(taskId)
                .orElseThrow(() -> new RuntimeException("任务不存在: " + taskId));
        task.setScheduleEnabled(enabled);
        taskRepository.save(task);
        log.info("任务 {} 定时状态: {}", task.getTaskName(), enabled ? "启用" : "禁用");
        try {
            if (enabled) {
                duplicateSchedulerService.scheduleTask(task);
            } else {
                duplicateSchedulerService.unscheduleTask(taskId);
            }
        } catch (org.quartz.SchedulerException e) {
            log.error("更新排重任务调度失败: {}", task.getTaskName(), e);
        }
    }

    public boolean pauseTask(Long taskId) {
        scanOrchestrator.requestStop();
        markTaskPaused(taskId, "任务已暂停");
        DuplicateProgressDTO progress = scanOrchestrator.getProgress();
        if (progress != null) {
            progress.setStatus("PAUSED");
            progress.setCurrentPhase("已暂停");
            scanOrchestrator.broadcastProgress();
        }
        return true;
    }

    public boolean resumeTask(Long taskId) {
        scanOrchestrator.resetStop();
        DuplicateTask task = taskRepository.findById(taskId).orElse(null);
        if (task != null) {
            task.setStatus(DuplicateTask.TaskStatus.IDLE);
            taskRepository.save(task);
        }
        runTask(taskId);
        return true;
    }

    public void markTaskPaused(Long taskId, String reason) {
        if (taskId == null) return;
        DuplicateTask task = taskRepository.findById(taskId).orElse(null);
        if (task == null) return;
        task.setStatus(DuplicateTask.TaskStatus.PAUSED);
        task.setLastRunTime(LocalDateTime.now());
        taskRepository.save(task);
        historyService.recordHistory(taskId,
                DuplicateHistory.OperationType.IGNORE,
                task.getTaskName(), null, null, null, null, null,
                DuplicateHistory.OperationStatus.SKIPPED, reason);
    }

    // ==================== 辅助方法 ====================

    private String resolveActualAccountId(StorageProvider provider, String accountId) {
        if (accountId == null || accountId.isBlank()) {
            return null;
        }
        try {
            Long dbId = Long.parseLong(accountId);
            Optional<OAuthToken> token = oAuthService.getTokenByDbId(dbId);
            if (token.isPresent()) {
                OAuthToken t = token.get();
                if (provider == t.getProvider()
                        || (provider == StorageProvider.CLOUD115 && t.getProvider() == null)) {
                    log.debug("通过数据库 ID 解析账号：dbId={}, actualAccountId={}", dbId, t.getAccountId());
                    return t.getAccountId();
                }
            }
        } catch (NumberFormatException e) {
        }
        return accountId;
    }

    private DuplicateTaskDTO convertToTaskDTO(DuplicateTask task) {
        CloudAccountInfo cloudInfo = resolveCloudAccountInfo(task.getCloudAccountType(), task.getCloudAccountId());
        return DuplicateTaskDTO.builder()
                .id(task.getId())
                .taskName(task.getTaskName())
                .description(task.getDescription())
                .cloudDirectories(fromJsonCloudDirs(task.getCloudDirectories()))
                .cloudAccountType(task.getCloudAccountType())
                .cloudAccountId(task.getCloudAccountId())
                .executionMode(task.getExecutionMode() != null ? task.getExecutionMode().name() : DuplicateTask.ExecutionMode.SERVER.name())
                .cloudAccountDisplayName(cloudInfo.displayName())
                .cloudAccountProvider(cloudInfo.provider())
                .localDirectories(fromJsonStringList(task.getLocalDirectories()))
                .includeTypes(fromJsonStringList(task.getIncludeTypes()))
                .includeSuffixes(fromJsonStringList(task.getIncludeSuffixes()))
                .checkByCode(task.isCheckByCode())
                .checkBySize(task.isCheckBySize())
                .checkByName(task.isCheckByName())
                .customRegex(task.getCustomRegex())
                .fetchFileDetails(task.isFetchFileDetails())
                .scheduleEnabled(task.isScheduleEnabled())
                .cronExpression(task.getCronExpression())
                .status(task.getStatus().name())
                .totalFiles(task.getTotalFiles())
                .scannedFiles(task.getScannedFiles())
                .duplicateGroups(task.getDuplicateGroups())
                .duplicateFiles(task.getDuplicateFiles())
                .lastRunTime(task.getLastRunTime())
                .nextRunTime(task.getNextRunTime())
                .createdAt(task.getCreatedAt())
                .build();
    }

    private DuplicateTaskDTO convertToTaskDTO(DuplicateTask task, PendingDuplicateStatsDTO stats) {
        DuplicateTaskDTO dto = convertToTaskDTO(task);
        if (stats != null) {
            dto.setDuplicateGroups((int) stats.getPendingGroups());
            dto.setDuplicateFiles((int) stats.getPendingFiles());
        }
        return dto;
    }

    private CloudAccountInfo resolveCloudAccountInfo(String cloudAccountType, String cloudAccountId) {
        if (cloudAccountType == null || cloudAccountType.isBlank()) {
            return new CloudAccountInfo(null, null);
        }
        String type = cloudAccountType.trim();
        String id = cloudAccountId != null ? cloudAccountId.trim() : "";

        if ("OBJECT_STORAGE".equalsIgnoreCase(type)) {
            if (id.isBlank()) {
                return new CloudAccountInfo("默认账号", null);
            }
            try {
                Long numericId = Long.parseLong(id);
                return cloudAccountService.get(numericId)
                        .map(a -> new CloudAccountInfo(
                                a.getName() != null && !a.getName().isBlank() ? a.getName() : String.valueOf(a.getId()),
                                a.getProvider() != null ? a.getProvider().name() : null
                        ))
                        .orElse(new CloudAccountInfo(id, null));
            } catch (Exception ignored) {
                return new CloudAccountInfo(id, null);
            }
        }

        if ("CLOUD115".equalsIgnoreCase(type)) {
            return resolveOAuthAccount(StorageProvider.CLOUD115, id);
        }
        if ("BAIDU_PAN".equalsIgnoreCase(type)) {
            return resolveOAuthAccount(StorageProvider.BAIDU_PAN, id);
        }

        return new CloudAccountInfo(id.isBlank() ? "默认账号" : id, type);
    }

    private CloudAccountInfo resolveOAuthAccount(StorageProvider provider, String accountId) {
        String p = provider != null ? provider.name() : null;
        if (provider == null) return new CloudAccountInfo(accountId, null);

        if (accountId == null || accountId.isBlank()) {
            return oAuthService.getActiveToken(provider)
                    .map(t -> new CloudAccountInfo(
                            t.getAccountName() != null && !t.getAccountName().isBlank() ? t.getAccountName() : t.getAccountId(),
                            p
                    ))
                    .orElse(new CloudAccountInfo("默认账号", p));
        }

        try {
            Long dbId = Long.parseLong(accountId);
            Optional<OAuthToken> token = oAuthService.getTokenByDbId(dbId);
            if (token.isPresent() && (token.get().getProvider() == null || token.get().getProvider() == provider)) {
                OAuthToken t = token.get();
                return new CloudAccountInfo(
                        t.getAccountName() != null && !t.getAccountName().isBlank() ? t.getAccountName() : t.getAccountId(),
                        p
                );
            }
        } catch (NumberFormatException e) {
        }

        return oAuthService.getAllTokens(provider).stream()
                .filter(t -> accountId.equals(t.getAccountId()))
                .findFirst()
                .map(t -> new CloudAccountInfo(
                        t.getAccountName() != null && !t.getAccountName().isBlank() ? t.getAccountName() : t.getAccountId(),
                        p
                ))
                .orElse(new CloudAccountInfo(accountId, p));
    }

    private record CloudAccountInfo(String displayName, String provider) {
    }

    private DuplicateTask.ExecutionMode parseExecutionMode(String executionMode) {
        if (executionMode == null || executionMode.isBlank()) {
            return DuplicateTask.ExecutionMode.SERVER;
        }
        try {
            return DuplicateTask.ExecutionMode.valueOf(executionMode.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return DuplicateTask.ExecutionMode.SERVER;
        }
    }

    private List<CloudDirectoryRef> normalizeCloudDirectoriesForSave(List<CloudDirectoryRef> input, boolean fetchFileDetails) {
        if (input == null || input.isEmpty()) return Collections.emptyList();
        List<CloudDirectoryRef> result = new ArrayList<>();
        for (CloudDirectoryRef ref : input) {
            if (ref == null) continue;
            String id = ref.getId();
            String path = ref.getPath();
            if ((id == null || id.isBlank()) && path != null && !path.isBlank()) {
                String resolved = directoryCacheService.getDirectoryId(path);
                if ((resolved == null || resolved.isBlank()) && fetchFileDetails) {
                    try {
                        Map<String, Object> info = apiClient.getFileInfoByPath(path);
                        if (info != null && info.get("file_id") != null) {
                            resolved = String.valueOf(info.get("file_id"));
                        }
                    } catch (Exception ignored) {
                    }
                }
                if (resolved == null || resolved.isBlank()) {
                    throw new BusinessException("云端目录不存在或已删除: " + path);
                }
                id = resolved;
            }
            if ((path == null || path.isBlank()) && id != null && !id.isBlank() && fetchFileDetails) {
                try {
                    Map<String, Object> info = directoryCacheService.getDirectoryInfo(id);
                    if (info != null && info.get("path") != null) {
                        path = String.valueOf(info.get("path"));
                    }
                } catch (Exception ignored) {
                }
            }
            result.add(new CloudDirectoryRef(id, path));
        }
        return result;
    }

    private List<String> resolveCloudDirectoryIds(List<CloudDirectoryRef> refs, Long taskId, boolean fetchFileDetails) {
        if (refs == null || refs.isEmpty()) return Collections.emptyList();
        List<String> ids = new ArrayList<>();
        List<CloudDirectoryRef> normalized = new ArrayList<>();
        boolean updated = false;
        for (CloudDirectoryRef ref : refs) {
            if (ref == null) continue;
            String id = ref.getId();
            String path = ref.getPath();
            String resolvedId = null;
            String resolvedPath = path;
            if (id != null && !id.isBlank()) {
                if (fetchFileDetails) {
                    try {
                        Map<String, Object> info = directoryCacheService.getDirectoryInfo(id);
                        if (info != null) {
                            resolvedId = id;
                            if (resolvedPath == null || resolvedPath.isBlank()) {
                                Object p = info.get("path");
                                if (p != null) resolvedPath = String.valueOf(p);
                            }
                        }
                    } catch (Exception ignored) {
                    }
                } else {
                    resolvedId = id;
                }
            }
            if (resolvedId == null && path != null && !path.isBlank() && fetchFileDetails) {
                try {
                    Map<String, Object> info = apiClient.getFileInfoByPath(path);
                    if (info != null && info.get("file_id") != null) {
                        resolvedId = String.valueOf(info.get("file_id"));
                    }
                } catch (Exception ignored) {
                }
                if (resolvedId == null) {
                    resolvedId = directoryCacheService.getDirectoryId(path);
                }
            }
            if (resolvedId == null || resolvedId.isBlank()) {
                if (fetchFileDetails) {
                    throw new BusinessException("云端目录不存在或已删除: " + (path != null && !path.isBlank() ? path : id));
                } else {
                    throw new BusinessException("关闭文件详情获取时，必须提供目录ID而非路径: " + (path != null && !path.isBlank() ? path : id));
                }
            }
            if (resolvedPath == null || resolvedPath.isBlank()) {
                if (fetchFileDetails) {
                    try {
                        Map<String, Object> info = directoryCacheService.getDirectoryInfo(resolvedId);
                        if (info != null && info.get("path") != null) {
                            resolvedPath = String.valueOf(info.get("path"));
                        }
                    } catch (Exception ignored) {
                    }
                }
            }
            if (!Objects.equals(resolvedId, id) || !Objects.equals(resolvedPath, path)) {
                updated = true;
            }
            ids.add(resolvedId);
            normalized.add(new CloudDirectoryRef(resolvedId, resolvedPath));
        }
        if (updated && taskId != null) {
            DuplicateTask task = taskRepository.findById(taskId).orElse(null);
            if (task != null) {
                task.setCloudDirectories(toJsonCloudDirs(normalized));
                taskRepository.save(task);
            }
        }
        return ids;
    }

    private String toJsonStringList(List<String> list) {
        if (list == null || list.isEmpty()) return null;
        try {
            return objectMapper.writeValueAsString(list);
        } catch (Exception e) {
            return null;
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

    private String toJsonCloudDirs(List<CloudDirectoryRef> list) {
        if (list == null || list.isEmpty()) return null;
        try {
            return objectMapper.writeValueAsString(list);
        } catch (Exception e) {
            return null;
        }
    }

    private List<CloudDirectoryRef> fromJsonCloudDirs(String json) {
        if (json == null || json.isEmpty()) return Collections.emptyList();
        try {
            JsonNode node = objectMapper.readTree(json);
            if (node.isArray()) {
                List<CloudDirectoryRef> result = new ArrayList<>();
                for (JsonNode n : node) {
                    if (n.isTextual()) {
                        result.add(new CloudDirectoryRef(n.asText(), null));
                    } else if (n.isObject()) {
                        String id = n.has("id") ? n.get("id").asText()
                                : (n.has("fid") ? n.get("fid").asText()
                                : (n.has("directoryId") ? n.get("directoryId").asText()
                                : (n.has("file_id") ? n.get("file_id").asText() : null)));
                        String path = n.has("path") ? n.get("path").asText()
                                : (n.has("directoryPath") ? n.get("directoryPath").asText()
                                : (n.has("dirPath") ? n.get("dirPath").asText() : null));
                        result.add(new CloudDirectoryRef(id, path));
                    }
                }
                return result;
            }
            return Collections.emptyList();
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }
}
