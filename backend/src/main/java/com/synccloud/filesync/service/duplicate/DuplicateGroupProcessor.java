package com.synccloud.filesync.service.duplicate;

import com.synccloud.filesync.client.Cloud115ApiClient;
import com.synccloud.filesync.dto.DuplicateFileDTO;
import com.synccloud.filesync.dto.DuplicateGroupDTO;
import com.synccloud.filesync.entity.DuplicateFile;
import com.synccloud.filesync.entity.DuplicateGroup;
import com.synccloud.filesync.entity.DuplicateHistory;
import com.synccloud.filesync.entity.DuplicateTask;
import com.synccloud.filesync.repository.DuplicateFileRepository;
import com.synccloud.filesync.repository.DuplicateGroupRepository;
import com.synccloud.filesync.repository.DuplicateTaskRepository;
import com.synccloud.filesync.service.DuplicateAnalyzerService;
import com.synccloud.filesync.service.DuplicateFilterService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 重复组处理器
 * <p>
 * 负责重复组查询、处理、删除、白名单管理
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DuplicateGroupProcessor {

    private final DuplicateGroupRepository groupRepository;
    private final DuplicateFileRepository fileRepository;
    private final DuplicateTaskRepository taskRepository;
    private final Cloud115ApiClient apiClient;
    private final DuplicateFilterService filterService;
    private final DuplicateAnalyzerService analyzerService;
    private final DuplicateHistoryService historyService;

    public String extractBaseCode(String filename) {
        return analyzerService.extractBaseCode(filename);
    }

    public boolean isWhitelisted(String fileId, String baseCode) {
        return filterService.isWhitelisted(fileId, baseCode);
    }

    @Transactional
    public void addToWhitelist(String fileId, String pickCode, String fileName, String reason) {
        filterService.addToWhitelist(fileId, pickCode, fileName, reason);
        List<DuplicateFile> affected = fileRepository.findByFileId(fileId);
        Set<Long> taskIds = affected.stream()
                .map(DuplicateFile::getGroupId)
                .filter(Objects::nonNull)
                .flatMap(gid -> groupRepository.findById(gid).stream())
                .map(DuplicateGroup::getTaskId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        taskIds.forEach(historyService::updateTaskStats);
    }

    @Transactional
    public void addToBlacklist(String fileId, String pickCode, String fileName, String reason) {
        filterService.addToBlacklist(fileId, pickCode, fileName, reason);
    }

    /**
     * 获取所有待处理的重复组
     */
    public List<DuplicateGroupDTO> getPendingDuplicateGroups(Long taskId) {
        List<DuplicateGroup> groups;
        if (taskId != null) {
            groups = groupRepository.findByTaskIdAndStatus(taskId, DuplicateGroup.ProcessStatus.PENDING);
        } else {
            groups = groupRepository.findByStatus(DuplicateGroup.ProcessStatus.PENDING);
        }

        if (groups.isEmpty()) {
            return Collections.emptyList();
        }

        List<Long> groupIds = groups.stream().map(DuplicateGroup::getId).collect(Collectors.toList());
        List<DuplicateFile> allFiles = fileRepository.findByGroupIdIn(groupIds);

        List<String> allFileIds = allFiles.stream().map(DuplicateFile::getFileId).filter(Objects::nonNull).distinct().toList();
        List<String> allFileNames = allFiles.stream().map(DuplicateFile::getFileName).filter(Objects::nonNull).distinct().toList();
        List<String> allBaseCodes = allFiles.stream().map(DuplicateFile::getBaseCode).filter(s -> s != null && !s.isBlank()).distinct().toList();
        Set<String> whitelistedFileIds = filterService.getWhitelistedFileIds(allFileIds);
        Set<String> whitelistedBaseCodes = filterService.getWhitelistedBaseCodes(allBaseCodes);
        Set<String> whitelistedFileNames = filterService.getWhitelistedFileNames(allFileNames);
        Set<String> blacklistedFileIds = filterService.getBlacklistedFileIds(allFileIds);
        Set<String> blacklistedFileNames = filterService.getBlacklistedFileNames(allFileNames);

        Map<Long, List<DuplicateFile>> filesByGroup = allFiles.stream().collect(Collectors.groupingBy(DuplicateFile::getGroupId));

        return groups.stream().map(g -> {
            List<DuplicateFile> files = filesByGroup.getOrDefault(g.getId(), Collections.emptyList());
                List<DuplicateFile> filteredFiles = files.stream()
                    .filter(f -> {
                        String fid = f.getFileId();
                        String code = f.getBaseCode();
                        boolean isWhite = (fid != null && whitelistedFileIds.contains(fid))
                                || (code != null && !code.isBlank() && whitelistedBaseCodes.contains(code))
                                || (f.getFileName() != null && whitelistedFileNames.contains(filterService.normalizeFilterFilename(f.getFileName())));
                        return !isWhite;
                    })
                    .toList();

            if (filteredFiles.size() <= 1) {
                return null;
            }

            List<DuplicateFileDTO> fileDTOs = filteredFiles.stream().map(f -> DuplicateFileDTO.builder()
                    .id(f.getId())
                    .fileId(f.getFileId())
                    .pickCode(f.getPickCode())
                    .fileName(f.getFileName())
                    .filePath(f.getFilePath())
                    .fileSize(f.getFileSize())
                    .baseCode(f.getBaseCode())
                    .source(f.getSource() != null ? f.getSource().name() : "CLOUD")
                    .localPath(f.getLocalPath())
                    .recommended(f.isRecommended())
                    .selected(f.isSelected())
                    .blacklisted(f.isBlacklisted()
                            || (f.getFileId() != null && blacklistedFileIds.contains(f.getFileId()))
                            || (f.getFileName() != null && blacklistedFileNames.contains(filterService.normalizeFilterFilename(f.getFileName()))))
                    .action(f.getAction().name())
                    .build()).collect(Collectors.toList());

            String keepId = g.getRecommendedKeepFileId();
            final String keepIdSnapshot = keepId;
            boolean keepValid = keepIdSnapshot != null && filteredFiles.stream().anyMatch(f -> keepIdSnapshot.equals(f.getFileId()));
            if (!keepValid) {
                DuplicateFile chosen = filteredFiles.stream().filter(DuplicateFile::isRecommended).findFirst().orElse(filteredFiles.get(0));
                keepId = chosen.getFileId();
            }

            return DuplicateGroupDTO.builder()
                    .id(g.getId())
                    .groupKey(g.getGroupKey())
                    .duplicateType(g.getDuplicateType().name())
                    .baseCode(g.getBaseCode())
                    .fileSize(g.getFileSize())
                    .fileCount(filteredFiles.size())
                    .status(g.getStatus().name())
                    .recommendedKeepFileId(keepId)
                    .hasBlacklistedFile(fileDTOs.stream().anyMatch(DuplicateFileDTO::isBlacklisted))
                    .files(fileDTOs)
                    .build();
        }).filter(Objects::nonNull).collect(Collectors.toList());
    }

    @Transactional
    public boolean processDuplicateGroup(Long groupId, List<String> keepFileIds, List<String> deleteFileIds) {
        try {
            DuplicateGroup group = groupRepository.findById(groupId)
                    .orElseThrow(() -> new RuntimeException("重复组不存在: " + groupId));

            if (deleteFileIds != null && !deleteFileIds.isEmpty()) {
                for (String deleteFileId : deleteFileIds) {
                    DuplicateFile file = fileRepository.findByFileId(deleteFileId).stream().findFirst().orElse(null);
                    if (file != null) {
                        historyService.recordHistory(group.getTaskId(), DuplicateHistory.OperationType.DELETE_CLOUD,
                                file.getFileName(), file.getFilePath(), deleteFileId, file.getFileSize(),
                                file.getBaseCode(), groupId, DuplicateHistory.OperationStatus.SUCCESS, null);
                    }
                }
                boolean deleted = apiClient.deleteFiles(deleteFileIds);
                if (!deleted) {
                    log.error("删除文件失败");
                    return false;
                }
            }

            group.setStatus(DuplicateGroup.ProcessStatus.RESOLVED);
            group.setProcessedAt(LocalDateTime.now());
            groupRepository.save(group);
            historyService.updateTaskStats(group.getTaskId());
            return true;
        } catch (Exception e) {
            log.error("处理重复组失败", e);
            return false;
        }
    }

    @Transactional
    public boolean batchDeleteFiles(List<String> deleteFileIds) {
        try {
            if (deleteFileIds == null || deleteFileIds.isEmpty()) return true;

            List<DuplicateFile> files = deleteFileIds.stream()
                    .flatMap(id -> fileRepository.findByFileId(id).stream())
                    .collect(Collectors.toList());

            for (DuplicateFile file : files) {
                historyService.recordHistory(null, DuplicateHistory.OperationType.DELETE_CLOUD,
                        file.getFileName(), file.getFilePath(), file.getFileId(), file.getFileSize(),
                        file.getBaseCode(), file.getGroupId(), DuplicateHistory.OperationStatus.SUCCESS, null);
            }

            boolean deleted = apiClient.deleteFiles(deleteFileIds);
            if (!deleted) {
                log.error("批量删除云端文件失败");
                return false;
            }

            Set<Long> affectedGroupIds = files.stream().map(DuplicateFile::getGroupId).collect(Collectors.toSet());
            for (Long gid : affectedGroupIds) {
                groupRepository.findById(gid).ifPresent(g -> {
                    g.setStatus(DuplicateGroup.ProcessStatus.RESOLVED);
                    g.setProcessedAt(LocalDateTime.now());
                    groupRepository.save(g);
                    historyService.updateTaskStats(g.getTaskId());
                });
            }
            log.info("批量删除完成，涉及组数: {}", affectedGroupIds.size());
            return true;
        } catch (Exception e) {
            log.error("批量删除选中文件失败", e);
            return false;
        }
    }

    @Transactional
    public boolean deleteAllFilesInGroup(Long groupId) {
        try {
            DuplicateGroup group = groupRepository.findById(groupId)
                    .orElseThrow(() -> new RuntimeException("重复组不存在: " + groupId));

            List<DuplicateFile> files = fileRepository.findByGroupId(groupId);
            List<String> fileIds = files.stream()
                    .filter(f -> f.getSource() == DuplicateFile.FileSource.CLOUD)
                    .map(DuplicateFile::getFileId)
                    .collect(Collectors.toList());

            for (DuplicateFile file : files) {
                if (file.getSource() == DuplicateFile.FileSource.CLOUD) {
                    historyService.recordHistory(group.getTaskId(), DuplicateHistory.OperationType.DELETE_CLOUD,
                            file.getFileName(), file.getFilePath(), file.getFileId(), file.getFileSize(),
                            file.getBaseCode(), groupId, DuplicateHistory.OperationStatus.SUCCESS, null);
                } else {
                    historyService.recordHistory(group.getTaskId(), DuplicateHistory.OperationType.DELETE_LOCAL,
                            file.getFileName(), file.getLocalPath(), file.getFileId(), file.getFileSize(),
                            file.getBaseCode(), groupId, DuplicateHistory.OperationStatus.SUCCESS, null);
                }
            }

            if (!fileIds.isEmpty()) {
                boolean deleted = apiClient.deleteFiles(fileIds);
                if (!deleted) {
                    log.error("删除云端文件失败");
                    return false;
                }
            }

            group.setStatus(DuplicateGroup.ProcessStatus.RESOLVED);
            group.setProcessedAt(LocalDateTime.now());
            groupRepository.save(group);
            historyService.updateTaskStats(group.getTaskId());
            log.info("已删除重复组 {} 中的所有文件", groupId);
            return true;
        } catch (Exception e) {
            log.error("删除重复组文件失败", e);
            return false;
        }
    }

    @Transactional
    public void clearAllGroups(Long taskId) {
        if (taskId != null) {
            List<DuplicateGroup> groups = groupRepository.findByTaskId(taskId);
            for (DuplicateGroup group : groups) {
                fileRepository.deleteByGroupId(group.getId());
            }
            groupRepository.deleteByTaskId(taskId);
            taskRepository.findById(taskId).ifPresent(task -> {
                task.setDuplicateGroups(0);
                task.setDuplicateFiles(0);
                taskRepository.save(task);
            });
        } else {
            fileRepository.deleteAll();
            groupRepository.deleteAll();
            List<DuplicateTask> tasks = taskRepository.findAll();
            tasks.forEach(t -> {
                t.setDuplicateGroups(0);
                t.setDuplicateFiles(0);
            });
            taskRepository.saveAll(tasks);
        }
        log.info("已清空所有重复组记录");
    }
}
