package com.synccloud.filesync.service.duplicate;

import com.synccloud.filesync.dto.PendingDuplicateStatsDTO;
import com.synccloud.filesync.entity.DuplicateFile;
import com.synccloud.filesync.entity.DuplicateGroup;
import com.synccloud.filesync.entity.DuplicateHistory;
import com.synccloud.filesync.entity.DuplicateTask;
import com.synccloud.filesync.repository.DuplicateFileRepository;
import com.synccloud.filesync.repository.DuplicateGroupRepository;
import com.synccloud.filesync.repository.DuplicateHistoryRepository;
import com.synccloud.filesync.repository.DuplicateTaskRepository;
import com.synccloud.filesync.service.DuplicateAnalyzerService;
import com.synccloud.filesync.service.DuplicateFilterService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 重复文件历史记录与统计服务
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DuplicateHistoryService {

    private final DuplicateHistoryRepository historyRepository;
    private final DuplicateTaskRepository taskRepository;
    private final DuplicateGroupRepository groupRepository;
    private final DuplicateFileRepository fileRepository;
    private final DuplicateFilterService filterService;
    private final DuplicateAnalyzerService analyzerService;

    @Transactional
    public void recordHistory(Long taskId, DuplicateHistory.OperationType operationType,
            String fileName, String filePath, String fileId, Long fileSize, String sha1,
            Long groupId, DuplicateHistory.OperationStatus status, String errorMessage) {
        String provider = null;
        Long cloudAccountId = null;
        if (taskId != null) {
            try {
                DuplicateTask task = taskRepository.findById(taskId).orElse(null);
                if (task != null) {
                    provider = task.getCloudAccountType();
                    if (task.getCloudAccountId() != null && !task.getCloudAccountId().isBlank()) {
                        try { cloudAccountId = Long.parseLong(task.getCloudAccountId()); } catch (NumberFormatException ignored) {}
                    }
                }
            } catch (Exception ignored) {}
        }
        DuplicateHistory history = DuplicateHistory.builder()
                .taskId(taskId)
                .operationType(operationType)
                .fileName(fileName)
                .filePath(filePath)
                .fileId(fileId)
                .fileSize(fileSize)
                .sha1(sha1)
                .groupId(groupId)
                .status(status)
                .errorMessage(errorMessage)
                .provider(provider)
                .cloudAccountId(cloudAccountId)
                .build();
        historyRepository.save(history);
    }

    public Page<DuplicateHistory> getHistory(Long taskId, int page, int size) {
        Pageable pageable = PageRequest.of(page, size);
        if (taskId != null) {
            return historyRepository.findByTaskIdOrderByOperationTimeDesc(taskId, pageable);
        }
        return historyRepository.findAllByOrderByOperationTimeDesc(pageable);
    }

    public long getSavedSpace() {
        Long total = historyRepository.sumFileSizeByStatusSuccessAndOperationTypeInDelete();
        return total != null ? total : 0L;
    }

    public PendingDuplicateStatsDTO getPendingDuplicateStats(Long taskId) {
        PendingStats s = computePendingStats(taskId);
        return PendingDuplicateStatsDTO.builder()
                .taskId(taskId)
                .pendingGroups(s.pendingGroups)
                .pendingFiles(s.pendingFiles)
                .build();
    }

    public long getPendingDuplicateGroupCount(Long taskId) {
        return computePendingStats(taskId).pendingGroups;
    }

    public void updateTaskStats(Long taskId) {
        if (taskId == null) return;
        try {
            PendingStats s = computePendingStats(taskId);
            taskRepository.findById(taskId).ifPresent(task -> {
                task.setDuplicateGroups((int) s.pendingGroups);
                task.setDuplicateFiles((int) s.pendingFiles);
                taskRepository.save(task);
            });
        } catch (Exception e) {
            log.error("更新任务统计失败: taskId={}", taskId, e);
        }
    }

    private static final class PendingStats {
        private final long pendingGroups;
        private final long pendingFiles;

        private PendingStats(long pendingGroups, long pendingFiles) {
            this.pendingGroups = pendingGroups;
            this.pendingFiles = pendingFiles;
        }
    }

    private PendingStats computePendingStats(Long taskId) {
        List<DuplicateGroup> pendingGroups;
        if (taskId != null) {
            pendingGroups = groupRepository.findByTaskIdAndStatus(taskId, DuplicateGroup.ProcessStatus.PENDING);
        } else {
            pendingGroups = groupRepository.findByStatus(DuplicateGroup.ProcessStatus.PENDING);
        }

        if (pendingGroups.isEmpty()) {
            return new PendingStats(0, 0);
        }

        List<Long> groupIds = pendingGroups.stream().map(DuplicateGroup::getId).filter(Objects::nonNull).toList();
        if (groupIds.isEmpty()) {
            return new PendingStats(0, 0);
        }

        List<DuplicateFile> files = fileRepository.findByGroupIdIn(groupIds);
        if (files.isEmpty()) {
            return new PendingStats(0, 0);
        }

        List<String> fileIds = files.stream().map(DuplicateFile::getFileId).filter(Objects::nonNull).distinct().toList();
        List<String> baseCodes = files.stream().map(DuplicateFile::getBaseCode).filter(s -> s != null && !s.isBlank()).distinct().toList();

        Set<String> whitelistedFileIds = filterService.getWhitelistedFileIds(fileIds);
        Set<String> whitelistedBaseCodes = filterService.getWhitelistedBaseCodes(baseCodes);
        Set<String> blacklistedFileIds = filterService.getBlacklistedFileIds(fileIds);
        Set<String> blacklistedBaseCodes = filterService.getBlacklistedBaseCodes(baseCodes);

        Map<Long, Long> remainingCountByGroupId = new HashMap<>();
        for (DuplicateFile f : files) {
            String fid = f.getFileId();
            String code = f.getBaseCode();
            boolean isWhite = (fid != null && whitelistedFileIds.contains(fid))
                    || (code != null && !code.isBlank() && whitelistedBaseCodes.contains(code));
            boolean isBlack = (fid != null && blacklistedFileIds.contains(fid))
                    || (code != null && !code.isBlank() && blacklistedBaseCodes.contains(code));
            if (!isWhite && !isBlack && f.getGroupId() != null) {
                remainingCountByGroupId.merge(f.getGroupId(), 1L, Long::sum);
            }
        }

        long validGroups = 0;
        long validFiles = 0;
        for (Long gid : groupIds) {
            long remain = remainingCountByGroupId.getOrDefault(gid, 0L);
            if (remain > 1) {
                validGroups++;
                validFiles += remain;
            }
        }
        return new PendingStats(validGroups, validFiles);
    }
}
