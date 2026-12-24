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
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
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
        if (existsFileScoped(fileId, FileFilterList.ListType.WHITELIST)) {
            return true;
        }
        if (baseCode != null && !baseCode.isEmpty()) {
            return existsFileScopedBaseCode(baseCode, FileFilterList.ListType.WHITELIST);
        }
        return false;
    }

    /**
     * 批量查询白名单文件 ID 集合
     */
    public java.util.Set<String> getWhitelistedFileIds(List<String> fileIds) {
        if (fileIds == null || fileIds.isEmpty()) return java.util.Collections.emptySet();
        return filterListRepository.findFileScopedByListTypeAndFileIdIn(FileFilterList.ListType.WHITELIST, fileIds)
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
        return filterListRepository.findFileScopedByListTypeAndBaseCodeIn(FileFilterList.ListType.WHITELIST, baseCodes)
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
        return filterListRepository.findFileScopedByListTypeAndFileIdIn(FileFilterList.ListType.BLACKLIST, fileIds)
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
        return filterListRepository.findFileScopedByListTypeAndBaseCodeIn(FileFilterList.ListType.BLACKLIST, baseCodes)
                .stream()
                .map(FileFilterList::getBaseCode)
                .filter(s -> s != null && !s.isBlank())
                .collect(Collectors.toSet());
    }

    /**
     * 文件名是云盘文件跨扫描周期的稳定身份。保留扩展名，避免同番号不同版本相互命中。
     */
    public String normalizeFilterFilename(String fileName) {
        if (fileName == null || fileName.isBlank()) return "";
        return Normalizer.normalize(fileName, Normalizer.Form.NFC)
                .trim()
                .toLowerCase(Locale.ROOT);
    }

    public Set<String> getWhitelistedFileNames(List<String> fileNames) {
        return getFilterFileNames(FileFilterList.ListType.WHITELIST, fileNames);
    }

    public Set<String> getBlacklistedFileNames(List<String> fileNames) {
        return getFilterFileNames(FileFilterList.ListType.BLACKLIST, fileNames);
    }

    private Set<String> getFilterFileNames(FileFilterList.ListType listType, List<String> fileNames) {
        if (fileNames == null || fileNames.isEmpty()) return java.util.Collections.emptySet();
        Set<String> candidates = fileNames.stream()
                .map(this::normalizeFilterFilename)
                .filter(s -> !s.isBlank())
                .collect(Collectors.toSet());
        return filterListRepository.findFileScopedByListType(listType).stream()
                .map(FileFilterList::getFileName)
                .map(this::normalizeFilterFilename)
                .filter(candidates::contains)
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
        if (existsFileScoped(fileId, FileFilterList.ListType.BLACKLIST)) {
            log.info("文件已在排重黑名单中: {}", fileName);
            return;
        }
        String normalizedName = normalizeFilterFilename(fileName);
        if (!normalizedName.isBlank() && filterListRepository.findFileScopedByListType(FileFilterList.ListType.BLACKLIST).stream()
                .map(FileFilterList::getFileName)
                .map(this::normalizeFilterFilename)
                .anyMatch(normalizedName::equals)) {
            log.info("同名文件已在排重黑名单中: {}", fileName);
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

    /**
     * 文件名单查询一律限定 scope=FILE：V40 起采集作品名单复用同一张表，
     * 不能让作品 ID 命中排重/同步的文件判断。
     */
    private boolean existsFileScoped(String fileId, FileFilterList.ListType listType) {
        return filterListRepository.findFileScopedByListTypeAndFileIdIn(listType, List.of(fileId)).stream()
                .anyMatch(item -> fileId.equals(item.getFileId()));
    }

    private boolean existsFileScopedBaseCode(String baseCode, FileFilterList.ListType listType) {
        return filterListRepository.findFileScopedByListTypeAndBaseCodeIn(listType, List.of(baseCode)).stream()
                .anyMatch(item -> baseCode.equals(item.getBaseCode()));
    }
}
