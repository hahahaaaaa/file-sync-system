package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.DuplicateFile;
import com.synccloud.filesync.entity.DuplicateGroup;
import com.synccloud.filesync.entity.FileFilterList;
import com.synccloud.filesync.repository.DuplicateFileRepository;
import com.synccloud.filesync.repository.DuplicateGroupRepository;
import com.synccloud.filesync.repository.DuplicateTaskRepository;
import com.synccloud.filesync.repository.FileFilterListRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 重复文件过滤（白名单/黑名单）管理服务
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DuplicateFilterService {

    private final FileFilterListRepository filterListRepository;
    private final DuplicateFileRepository fileRepository;
    private final DuplicateGroupRepository groupRepository;
    private final DuplicateTaskRepository taskRepository;
    private final DuplicateAnalyzerService analyzerService;

    /**
     * 检查文件是否在白名单中
     */
    public boolean isWhitelisted(String fileId, String baseCode) {
        if (filterListRepository.existsByFileIdAndListType(fileId, FileFilterList.ListType.WHITELIST)) {
            return true;
        }
        if (baseCode != null && !baseCode.isEmpty()) {
            return filterListRepository.existsByBaseCodeAndListType(baseCode, FileFilterList.ListType.WHITELIST);
        }
        return false;
    }

    /**
     * 批量查询白名单文件 ID 集合
     */
    public java.util.Set<String> getWhitelistedFileIds(List<String> fileIds) {
        if (fileIds == null || fileIds.isEmpty()) return java.util.Collections.emptySet();
        return filterListRepository.findByListTypeAndFileIdIn(FileFilterList.ListType.WHITELIST, fileIds)
                .stream()
                .map(FileFilterList::getFileId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
    }

    /**
     * 批量查询白名单番号集合
     */
    public java.util.Set<String> getWhitelistedBaseCodes(List<String> baseCodes) {
        if (baseCodes == null || baseCodes.isEmpty()) return java.util.Collections.emptySet();
        return filterListRepository.findByListTypeAndBaseCodeIn(FileFilterList.ListType.WHITELIST, baseCodes)
                .stream()
                .map(FileFilterList::getBaseCode)
                .filter(s -> s != null && !s.isBlank())
                .collect(Collectors.toSet());
    }

    /**
     * 批量查询黑名单文件ID集合
     */
    public java.util.Set<String> getBlacklistedFileIds(List<String> fileIds) {
        if (fileIds == null || fileIds.isEmpty()) return java.util.Collections.emptySet();
        return filterListRepository.findByListTypeAndFileIdIn(FileFilterList.ListType.BLACKLIST, fileIds)
                .stream()
                .map(FileFilterList::getFileId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
    }

    /**
     * 批量查询黑名单番号集合
     */
    public java.util.Set<String> getBlacklistedBaseCodes(List<String> baseCodes) {
        if (baseCodes == null || baseCodes.isEmpty()) return java.util.Collections.emptySet();
        return filterListRepository.findByListTypeAndBaseCodeIn(FileFilterList.ListType.BLACKLIST, baseCodes)
                .stream()
                .map(FileFilterList::getBaseCode)
                .filter(s -> s != null && !s.isBlank())
                .collect(Collectors.toSet());
    }

    /**
     * 添加到排重白名单
     */
    @Transactional
    public void addToWhitelist(String fileId, String pickCode, String fileName, String reason) {
        FileFilterList whitelist = FileFilterList.builder()
                .fileId(fileId)
                .pickCode(pickCode)
                .fileName(fileName)
                .baseCode(fileName != null ? analyzerService.extractBaseCode(fileName) : null)
                .listType(FileFilterList.ListType.WHITELIST)
                .reason(reason != null ? reason : "手动添加到排重白名单")
                .build();
        filterListRepository.save(whitelist);

        List<DuplicateFile> affected = fileRepository.findByFileId(fileId);
        if (!affected.isEmpty()) {
            List<Long> groupIds = affected.stream()
                    .map(DuplicateFile::getGroupId)
                    .filter(Objects::nonNull)
                    .distinct()
                    .toList();
            fileRepository.deleteAll(affected);
            for (Long gid : groupIds) {
                DuplicateGroup group = groupRepository.findById(gid).orElse(null);
                if (group == null || group.getStatus() != DuplicateGroup.ProcessStatus.PENDING) {
                    continue;
                }
                List<DuplicateFile> remaining = fileRepository.findByGroupId(gid);
                int remainCount = remaining.size();
                if (remainCount <= 1) {
                    group.setStatus(DuplicateGroup.ProcessStatus.RESOLVED);
                    group.setProcessedAt(LocalDateTime.now());
                    group.setFileCount(Math.max(0, remainCount));
                    group.setRecommendedKeepFileId(remainCount == 1 ? remaining.get(0).getFileId() : null);
                    groupRepository.save(group);
                    fileRepository.deleteByGroupId(gid);
                } else {
                    group.setFileCount(remainCount);
                    String keepId = group.getRecommendedKeepFileId();
                    boolean keepValid = keepId != null && remaining.stream().anyMatch(f -> keepId.equals(f.getFileId()));
                    if (!keepValid) {
                        DuplicateFile chosen = remaining.stream().filter(DuplicateFile::isRecommended).findFirst().orElse(remaining.get(0));
                        group.setRecommendedKeepFileId(chosen.getFileId());
                    }
                    groupRepository.save(group);
                }
            }
        }
        log.info("添加到排重白名单: {}", fileName);
    }

    /**
     * 添加到排重黑名单
     */
    @Transactional
    public void addToBlacklist(String fileId, String pickCode, String fileName, String reason) {
        if (filterListRepository.existsByFileIdAndListType(fileId, FileFilterList.ListType.BLACKLIST)) {
            log.info("文件已在排重黑名单中: {}", fileName);
            return;
        }
        FileFilterList blacklist = FileFilterList.builder()
                .fileId(fileId)
                .pickCode(pickCode)
                .fileName(fileName)
                .baseCode(fileName != null ? analyzerService.extractBaseCode(fileName) : null)
                .listType(FileFilterList.ListType.BLACKLIST)
                .reason(reason != null ? reason : "手动添加到排重黑名单")
                .build();
        filterListRepository.save(blacklist);
        log.info("添加到排重黑名单: {}", fileName);
    }
}
