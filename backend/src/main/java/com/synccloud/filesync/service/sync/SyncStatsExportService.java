package com.synccloud.filesync.service.sync;

import com.synccloud.filesync.dto.SyncStatsDTO;
import com.synccloud.filesync.entity.SyncHistory;
import com.synccloud.filesync.entity.SyncTask;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.SyncHistoryRepository;
import com.synccloud.filesync.repository.SyncTaskRepository;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 同步统计与配置导入导出服务
 * 负责：同步统计、任务配置导入/导出
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SyncStatsExportService {

    private final SyncTaskRepository taskRepository;
    private final SyncHistoryRepository historyRepository;
    private final SyncBlacklistService syncBlacklistService;

    /**
     * 获取同步统计数据
     */
    public SyncStatsDTO getSyncStats(Long taskId, String granularity) {
        String periodFormat = switch (granularity != null ? granularity.toLowerCase() : "day") {
            case "hour" -> "YYYY-MM-DD HH24:00";
            case "week" -> "IYYY-IW";
            case "month" -> "YYYY-MM";
            case "day" -> "YYYY-MM-DD";
            default -> throw new BusinessException("不支持的统计周期: " + granularity);
        };

        List<Object[]> rawData;
        if (taskId != null) {
            rawData = historyRepository.findStatsByTaskAndPeriod(taskId, periodFormat);
        } else {
            rawData = historyRepository.findStatsByPeriod(periodFormat);
        }

        List<Map<String, Object>> timeSeriesData = rawData.stream().map(row -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("period", row[0]);
            m.put("upload_count", row[1]);
            m.put("download_count", row[2]);
            m.put("upload_bytes", row[3]);
            m.put("download_bytes", row[4]);
            m.put("success_count", row[5]);
            m.put("fail_count", row[6]);
            return m;
        }).toList();

        SyncStatsDTO.OverallSummary summary = getOverallSummary(taskId);

        return SyncStatsDTO.fromRawData(taskId, granularity, timeSeriesData, summary);
    }

    /**
     * 获取全局统计概览
     */
    public SyncStatsDTO.OverallSummary getOverallSummary() {
        return getOverallSummary(null);
    }

    /**
     * 获取统计概览（支持按任务筛选）
     */
    public SyncStatsDTO.OverallSummary getOverallSummary(Long taskId) {
        // Use simpler aggregate queries directly
        Long totalUp = historyRepository.countByOperationTypeAndStatus(SyncHistory.OperationType.UPLOAD, SyncHistory.OperationStatus.SUCCESS);
        Long totalDown = historyRepository.countByOperationTypeAndStatus(SyncHistory.OperationType.DOWNLOAD, SyncHistory.OperationStatus.SUCCESS);
        Long totalFail = historyRepository.countByStatus(SyncHistory.OperationStatus.FAILED);
        Long totalUpBytes = historyRepository.sumFileSizeByOperationTypeAndStatus(SyncHistory.OperationType.UPLOAD, SyncHistory.OperationStatus.SUCCESS);
        Long totalDownBytes = historyRepository.sumFileSizeByOperationTypeAndStatus(SyncHistory.OperationType.DOWNLOAD, SyncHistory.OperationStatus.SUCCESS);

        long uploads = totalUp != null ? totalUp : 0;
        long downloads = totalDown != null ? totalDown : 0;
        long fail = totalFail != null ? totalFail : 0;
        long uploadBytes = totalUpBytes != null ? totalUpBytes : 0;
        long downloadBytes = totalDownBytes != null ? totalDownBytes : 0;
        long success = uploads + downloads;
        long total = success + fail;

        long totalTasks = taskRepository.count();
        long activeTasks = taskRepository.findByEnabledTrue().size();

        return SyncStatsDTO.OverallSummary.builder()
                .totalFiles(success)
                .totalUploads(uploads)
                .totalDownloads(downloads)
                .totalUploadBytes(uploadBytes)
                .totalDownloadBytes(downloadBytes)
                .totalSuccess(success)
                .totalFail(fail)
                .overallSuccessRate(total > 0 ? (double) success / total * 100 : 100)
                .totalTasks(totalTasks)
                .activeTasks(activeTasks)
                .build();
    }

    // ==================== 导入/导出配置 ====================

    /**
     * 导出所有任务配置为JSON
     */
    public String exportAllTasks() {
        try {
            com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            mapper.registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule());
            mapper.disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

            Map<String, Object> export = new LinkedHashMap<>();
            export.put("version", "1.0");
            export.put("exportTime", LocalDateTime.now().toString());
            export.put("tasks", taskRepository.findAll().stream().map(this::taskToExportMap).toList());
            export.put("blacklist", syncBlacklistService.getBlacklist());
            export.put("whitelist", syncBlacklistService.getWhitelist());
            return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(export);
        } catch (Exception e) {
            throw new BusinessException("导出失败: " + e.getMessage());
        }
    }

    /**
     * 导出单个任务配置
     */
    public String exportTask(Long taskId) {
        SyncTask task = taskRepository.findById(taskId)
                .orElseThrow(() -> new BusinessException("任务不存在: " + taskId));
        try {
            com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            mapper.registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule());
            mapper.disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
            return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(taskToExportMap(task));
        } catch (Exception e) {
            throw new BusinessException("导出失败: " + e.getMessage());
        }
    }

    /**
     * 从JSON导入任务配置
     */
    @Transactional
    public int importTasks(String jsonConfig) {
        try {
            com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            mapper.registerModule(new com.fasterxml.jackson.databind.module.SimpleModule());
            mapper.registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule());

            JsonNode root = mapper.readTree(jsonConfig);
            int count = 0;

            if (root.has("tasks") && root.get("tasks").isArray()) {
                for (JsonNode taskNode : root.get("tasks")) {
                    try {
                        SyncTask task = taskFromImportMap(taskNode);
                        taskRepository.save(task);
                        count++;
                    } catch (Exception e) {
                        log.warn("导入任务失败: {}", e.getMessage());
                    }
                }
            } else if (root.has("taskName")) {
                // 单个任务
                SyncTask task = taskFromImportMap(root);
                taskRepository.save(task);
                count++;
            }

            log.info("导入任务配置: {} 个任务", count);
            return count;
        } catch (Exception e) {
            throw new BusinessException("导入失败: " + e.getMessage());
        }
    }

    public Map<String, Object> taskToExportMap(SyncTask task) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("taskName", task.getTaskName());
        m.put("localPath", task.getLocalPath());
        m.put("cloudPath", task.getCloudPath());
        m.put("cloudAccountId", task.getCloudAccountId());
        m.put("cloudAccountType", task.getCloudAccountType());
        m.put("syncDirection", task.getSyncDirection().name());
        m.put("syncFrequency", task.getSyncFrequency().name());
        m.put("cronExpression", task.getCronExpression());
        m.put("deleteSyncEnabled", task.isDeleteSyncEnabled());
        m.put("keepCloudOnLocalDelete", task.isKeepCloudOnLocalDelete());
        m.put("enabled", task.isEnabled());
        m.put("fileTypeFilter", task.getFileTypeFilter());
        m.put("customExtensions", task.getCustomExtensions());
        m.put("excludeFileTypeFilter", task.getExcludeFileTypeFilter());
        m.put("excludeCustomExtensions", task.getExcludeCustomExtensions());
        m.put("includePatterns", task.getIncludePatterns());
        m.put("excludePatterns", task.getExcludePatterns());
        m.put("downloadThreads", task.getDownloadThreads());
        m.put("downloadMode", task.getDownloadMode() != null ? task.getDownloadMode().name() : null);
        m.put("realTimeSync", task.getRealTimeSync());
        m.put("hashCompareEnabled", task.getHashCompareEnabled());
        m.put("maxFileSize", task.getMaxFileSize());
        m.put("minFileSize", task.getMinFileSize());
        m.put("uploadSpeedLimit", task.getUploadSpeedLimit());
        m.put("specificFiles", task.getSpecificFiles());
        m.put("conflictStrategy", task.getConflictStrategy() != null ? task.getConflictStrategy().name() : null);
        m.put("categoryFilterEnabled", task.getCategoryFilterEnabled());
        m.put("categoryCode", task.getCategoryCode());
        m.put("categoryFilterType", task.getCategoryFilterType() != null ? task.getCategoryFilterType().name() : null);
        m.put("categoryLimitValue", task.getCategoryLimitValue());
        m.put("categorySortField", task.getCategorySortField());
        m.put("categorySortAsc", task.getCategorySortAsc());
        return m;
    }

    public SyncTask taskFromImportMap(JsonNode node) {
        return SyncTask.builder()
                .taskName(node.has("taskName") ? node.get("taskName").asText() : "Imported Task")
                .localPath(node.has("localPath") ? node.get("localPath").asText() : "/")
                .cloudPath(node.has("cloudPath") ? node.get("cloudPath").asText() : "/")
                .cloudAccountId(node.has("cloudAccountId") && !node.get("cloudAccountId").isNull() ? node.get("cloudAccountId").asLong() : null)
                .cloudAccountType(node.has("cloudAccountType") ? node.get("cloudAccountType").asText() : null)
                .syncDirection(node.has("syncDirection") ? SyncTask.SyncDirection.valueOf(node.get("syncDirection").asText()) : SyncTask.SyncDirection.BIDIRECTIONAL)
                .syncFrequency(node.has("syncFrequency") ? SyncTask.SyncFrequency.valueOf(node.get("syncFrequency").asText()) : SyncTask.SyncFrequency.DAILY)
                .cronExpression(node.has("cronExpression") && !node.get("cronExpression").isNull() ? node.get("cronExpression").asText() : null)
                .deleteSyncEnabled(node.has("deleteSyncEnabled") && node.get("deleteSyncEnabled").asBoolean())
                .keepCloudOnLocalDelete(node.has("keepCloudOnLocalDelete") && node.get("keepCloudOnLocalDelete").asBoolean())
                .enabled(false)
                .fileTypeFilter(node.has("fileTypeFilter") && !node.get("fileTypeFilter").isNull() ? node.get("fileTypeFilter").asText() : null)
                .customExtensions(node.has("customExtensions") && !node.get("customExtensions").isNull() ? node.get("customExtensions").asText() : null)
                .excludeFileTypeFilter(node.has("excludeFileTypeFilter") && !node.get("excludeFileTypeFilter").isNull() ? node.get("excludeFileTypeFilter").asText() : null)
                .excludeCustomExtensions(node.has("excludeCustomExtensions") && !node.get("excludeCustomExtensions").isNull() ? node.get("excludeCustomExtensions").asText() : null)
                .includePatterns(node.has("includePatterns") && !node.get("includePatterns").isNull() ? node.get("includePatterns").asText() : null)
                .excludePatterns(node.has("excludePatterns") && !node.get("excludePatterns").isNull() ? node.get("excludePatterns").asText() : null)
                .downloadThreads(node.has("downloadThreads") ? node.get("downloadThreads").asInt(2) : 2)
                .downloadMode(node.has("downloadMode") && !node.get("downloadMode").isNull() ? SyncTask.DownloadMode.valueOf(node.get("downloadMode").asText()) : SyncTask.DownloadMode.RECURSIVE_FILES)
                .realTimeSync(node.has("realTimeSync") && node.get("realTimeSync").asBoolean())
                .hashCompareEnabled(node.has("hashCompareEnabled") && node.get("hashCompareEnabled").asBoolean())
                .maxFileSize(node.has("maxFileSize") && !node.get("maxFileSize").isNull() ? node.get("maxFileSize").asLong() : null)
                .minFileSize(node.has("minFileSize") && !node.get("minFileSize").isNull() ? node.get("minFileSize").asLong() : null)
                .uploadSpeedLimit(node.has("uploadSpeedLimit") && !node.get("uploadSpeedLimit").isNull() ? node.get("uploadSpeedLimit").asLong() : null)
                .specificFiles(node.has("specificFiles") && !node.get("specificFiles").isNull() ? node.get("specificFiles").asText() : null)
                .conflictStrategy(node.has("conflictStrategy") && !node.get("conflictStrategy").isNull() ? SyncTask.ConflictStrategy.valueOf(node.get("conflictStrategy").asText()) : SyncTask.ConflictStrategy.AUTO_RENAME)
                .categoryFilterEnabled(node.has("categoryFilterEnabled") && node.get("categoryFilterEnabled").asBoolean())
                .categoryCode(node.has("categoryCode") && !node.get("categoryCode").isNull() ? node.get("categoryCode").asText() : null)
                .categoryFilterType(node.has("categoryFilterType") && !node.get("categoryFilterType").isNull() ? SyncTask.CategoryFilterType.valueOf(node.get("categoryFilterType").asText()) : null)
                .categoryLimitValue(node.has("categoryLimitValue") && !node.get("categoryLimitValue").isNull() ? node.get("categoryLimitValue").asLong() : null)
                .categorySortField(node.has("categorySortField") && !node.get("categorySortField").isNull() ? node.get("categorySortField").asText() : "user_utime")
                .categorySortAsc(node.has("categorySortAsc") && node.get("categorySortAsc").asBoolean())
                .status(SyncTask.TaskStatus.PENDING)
                .build();
    }
}
