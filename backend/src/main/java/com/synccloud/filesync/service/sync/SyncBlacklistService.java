package com.synccloud.filesync.service.sync;

import com.synccloud.filesync.client.Cloud115ApiClient;
import com.synccloud.filesync.config.MetricsConfig;
import com.synccloud.filesync.entity.FileFilterList;
import com.synccloud.filesync.repository.FileFilterListRepository;
import com.synccloud.filesync.repository.SyncHistoryRepository;
import com.synccloud.filesync.service.DuplicateAnalyzerService;
import com.synccloud.filesync.service.FileSyncService;
import com.synccloud.filesync.service.OAuthService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 同步黑白名单服务
 * 负责：黑名单/白名单 CRUD、任务级黑名单构建、黑名单文件下载
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SyncBlacklistService {

    private final FileFilterListRepository filterListRepository;
    private final Cloud115ApiClient apiClient;
    private final OAuthService oAuthService;
    private final DuplicateAnalyzerService duplicateAnalyzerService;
    private final MetricsConfig metricsConfig;
    private final SyncHistoryRepository historyRepository;

    /**
     * 添加到黑名单
     */
    @Transactional
    public void addToBlacklist(String fileId, String pickCode, String fileName, Long taskId, String reason) {
        if (filterListRepository.existsByFileIdAndListType(fileId, FileFilterList.ListType.BLACKLIST)) {
            log.info("文件已在同步黑名单中: {}", fileName);
            return;
        }
        FileFilterList blacklist = FileFilterList.builder()
                .fileId(fileId)
                .pickCode(pickCode)
                .fileName(fileName)
                .baseCode(fileName != null ? duplicateAnalyzerService.extractBaseCode(fileName) : null)
                .listType(FileFilterList.ListType.BLACKLIST)
                .syncTaskId(taskId)
                .reason(reason)
                .build();
        filterListRepository.save(blacklist);
        metricsConfig.setBlacklistCount(filterListRepository.findByListType(FileFilterList.ListType.BLACKLIST).size());
    }

    /**
     * 添加到白名单
     */
    @Transactional
    public void addToWhitelist(String fileId, String pickCode, String fileName, Long taskId, String reason) {
        if (filterListRepository.existsByFileIdAndListType(fileId, FileFilterList.ListType.WHITELIST)) {
            log.info("文件已在同步白名单中: {}", fileName);
            return;
        }
        FileFilterList whitelist = FileFilterList.builder()
                .fileId(fileId)
                .pickCode(pickCode)
                .fileName(fileName)
                .listType(FileFilterList.ListType.WHITELIST)
                .syncTaskId(taskId)
                .reason(reason)
                .build();
        filterListRepository.save(whitelist);
        metricsConfig.setWhitelistCount(filterListRepository.findByListType(FileFilterList.ListType.WHITELIST).size());
    }

    /**
     * 手动下载黑名单文件
     */
    public boolean downloadBlacklistFile(Long filterListId, String localPath) {
        try {
            FileFilterList filterItem = filterListRepository.findById(filterListId)
                    .orElseThrow(() -> new RuntimeException("黑名单条目不存在"));

            if (filterItem.getListType() != FileFilterList.ListType.BLACKLIST) {
                throw new RuntimeException("该条目不是黑名单条目");
            }

            String pickCode = filterItem.getPickCode();
            if (pickCode == null || pickCode.isEmpty()) {
                throw new RuntimeException("缺少文件提取码，无法下载");
            }

            Path targetPath = Paths.get(localPath, filterItem.getFileName());
            FileSyncService.markFileSyncing(targetPath.toString());
            boolean success;
            try {
                success = apiClient.downloadFile(pickCode, targetPath, null);
            } finally {
                FileSyncService.markFileSyncComplete(targetPath.toString());
            }

            if (success) {
                // 下载成功后从黑名单移除
                filterListRepository.delete(filterItem);
                log.info("黑名单文件下载成功并已移除: {}", filterItem.getFileName());
            }

            return success;
        } catch (Exception e) {
            log.error("下载黑名单文件失败", e);
            return false;
        }
    }

    /**
     * 解析日期字符串，支持 yyyy-MM-dd 和 ISO 8601 格式
     */
    private LocalDateTime parseDate(String dateStr) {
        if (dateStr == null || dateStr.isBlank()) return null;
        if (dateStr.length() == 10) {
            // yyyy-MM-dd
            return LocalDateTime.parse(dateStr + "T00:00:00");
        }
        return LocalDateTime.parse(dateStr);
    }

    /**
     * 获取黑名单（支持关键词搜索和日期筛选）
     */
    public List<FileFilterList> getBlacklist(String keyword, String startDate, String endDate) {
        return searchFilterList(FileFilterList.ListType.BLACKLIST, keyword, startDate, endDate);
    }

    /**
     * 获取白名单（支持关键词搜索和日期筛选）
     */
    public List<FileFilterList> getWhitelist(String keyword, String startDate, String endDate) {
        return searchFilterList(FileFilterList.ListType.WHITELIST, keyword, startDate, endDate);
    }

    private List<FileFilterList> searchFilterList(FileFilterList.ListType listType, String keyword, String startDate, String endDate) {
        LocalDateTime start = parseDate(startDate);
        LocalDateTime end = parseDate(endDate);
        if (end != null && end.getHour() == 0 && end.getMinute() == 0 && end.getSecond() == 0) {
            end = end.withHour(23).withMinute(59).withSecond(59);
        }

        // 只查文件名单（scope=FILE）：V40 起采集作品名单复用同一张表，不能混进同步页面
        List<FileFilterList> items;
        if (start != null && end != null) {
            items = filterListRepository.findFileScopedByListTypeAndCreatedAtBetweenOrderByCreatedAtDesc(listType, start, end);
        } else if (start != null) {
            items = filterListRepository.findFileScopedByListTypeAndCreatedAtGreaterThanEqualOrderByCreatedAtDesc(listType, start);
        } else if (end != null) {
            items = filterListRepository.findFileScopedByListTypeAndCreatedAtLessThanEqualOrderByCreatedAtDesc(listType, end);
        } else {
            items = filterListRepository.findFileScopedByListTypeOrderByCreatedAtDesc(listType);
        }

        if (keyword == null || keyword.isBlank()) {
            return items;
        }
        String normalizedKeyword = keyword.toLowerCase(Locale.ROOT);
        return items.stream()
                .filter(item -> containsIgnoreCase(item.getFileName(), normalizedKeyword)
                        || containsIgnoreCase(item.getPickCode(), normalizedKeyword)
                        || containsIgnoreCase(item.getBaseCode(), normalizedKeyword)
                        || containsIgnoreCase(item.getFilePath(), normalizedKeyword)
                        || containsIgnoreCase(item.getReason(), normalizedKeyword))
                .toList();
    }

    private boolean containsIgnoreCase(String value, String normalizedKeyword) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(normalizedKeyword);
    }

    /**
     * 获取黑名单（无筛选，兼容旧调用）
     */
    public List<FileFilterList> getBlacklist() {
        return getBlacklist(null, null, null);
    }

    /**
     * 获取白名单（无筛选，兼容旧调用）
     */
    public List<FileFilterList> getWhitelist() {
        return getWhitelist(null, null, null);
    }

    /**
     * 从黑/白名单移除
     */
    @Transactional
    public void removeFromFilterList(Long id) {
        filterListRepository.deleteById(id);
        metricsConfig.setBlacklistCount(filterListRepository.findByListType(FileFilterList.ListType.BLACKLIST).size());
        metricsConfig.setWhitelistCount(filterListRepository.findByListType(FileFilterList.ListType.WHITELIST).size());
    }

    /**
     * 按fileId批量从黑名单移除
     */
    @Transactional
    public int batchRemoveBlacklistByFileIds(List<String> fileIds) {
        if (fileIds == null || fileIds.isEmpty()) return 0;
        List<FileFilterList> items = filterListRepository.findByListTypeAndFileIdIn(FileFilterList.ListType.BLACKLIST, fileIds);
        int count = items.size();
        filterListRepository.deleteAll(items);
        metricsConfig.setBlacklistCount(filterListRepository.findByListType(FileFilterList.ListType.BLACKLIST).size());
        return count;
    }

    /**
     * 获取总同步字节数
     */
    public long getTotalSyncedBytes() {
        Long total = historyRepository.sumFileSizeByStatusSuccessAndOperationTypeInUploadOrDownload();
        return total != null ? total : 0L;
    }

    // ==================== 任务级黑白名单 ====================

    /**
     * 按任务查询黑名单（任务级优先，合并全局）
     */
    public List<FileFilterList> getBlacklistByTaskId(Long taskId) {
        if (taskId == null) {
            return getBlacklist();
        }
        List<FileFilterList> taskList = filterListRepository.findFileScopedBySyncTaskId(taskId).stream()
                .filter(f -> f.getListType() == FileFilterList.ListType.BLACKLIST)
                .toList();
        Set<String> taskFileIds = taskList.stream().map(FileFilterList::getFileId).collect(Collectors.toSet());
        List<FileFilterList> globalList = filterListRepository.findFileScopedByListType(FileFilterList.ListType.BLACKLIST).stream()
                .filter(f -> !taskFileIds.contains(f.getFileId()))
                .toList();
        List<FileFilterList> merged = new ArrayList<>(taskList);
        merged.addAll(globalList);
        return merged;
    }

    /**
     * 按任务查询白名单（任务级优先，合并全局）
     */
    public List<FileFilterList> getWhitelistByTaskId(Long taskId) {
        if (taskId == null) {
            return getWhitelist();
        }
        List<FileFilterList> taskList = filterListRepository.findFileScopedBySyncTaskId(taskId).stream()
                .filter(f -> f.getListType() == FileFilterList.ListType.WHITELIST)
                .toList();
        Set<String> taskFileIds = taskList.stream().map(FileFilterList::getFileId).collect(Collectors.toSet());
        List<FileFilterList> globalList = filterListRepository.findFileScopedByListType(FileFilterList.ListType.WHITELIST).stream()
                .filter(f -> !taskFileIds.contains(f.getFileId()))
                .toList();
        List<FileFilterList> merged = new ArrayList<>(taskList);
        merged.addAll(globalList);
        return merged;
    }

    /**
     * 构建任务的黑名单fileId集合（任务级+全局）
     */
    public Set<String> buildBlacklistForTask(Long taskId) {
        Set<String> ids = new HashSet<>();
        if (taskId != null) {
            filterListRepository.findFileScopedBySyncTaskId(taskId).stream()
                    .filter(f -> f.getListType() == FileFilterList.ListType.BLACKLIST)
                    .map(FileFilterList::getFileId)
                    .filter(Objects::nonNull)
                    .forEach(ids::add);
        }
        filterListRepository.findFileScopedByListType(FileFilterList.ListType.BLACKLIST).stream()
                .map(FileFilterList::getFileId)
                .filter(Objects::nonNull)
                .forEach(ids::add);
        return ids;
    }
}
