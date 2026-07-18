package com.synccloud.filesync.service;

import com.synccloud.filesync.dto.UnifiedHistoryView;
import com.synccloud.filesync.entity.NovelCrawlHistory;
import com.synccloud.filesync.entity.ReaderSyncHistory;
import com.synccloud.filesync.entity.SyncHistory;
import com.synccloud.filesync.repository.EmbyHistoryRepository;
import com.synccloud.filesync.repository.DuplicateHistoryRepository;
import com.synccloud.filesync.repository.SyncHistoryRepository;
import com.synccloud.filesync.repository.VideoStrmHistoryRepository;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.StringWriter;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 历史记录服务
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class HistoryService {
    
    private final SyncHistoryRepository historyRepository;
    private final DuplicateHistoryRepository duplicateHistoryRepository;
    private final VideoStrmHistoryRepository videoStrmHistoryRepository;
    private final EmbyHistoryRepository embyHistoryRepository;
    private final NovelCrawlHistoryService novelCrawlHistoryService;
    private final ReaderSyncHistoryService readerSyncHistoryService;
    private final JdbcTemplate jdbcTemplate;

    // count 查询缓存：key = "source|taskId|op|status"，TTL 60s，避免翻页时重复全表 count
    private final Cache<String, Long> countCache = Caffeine.newBuilder()
            .expireAfterWrite(60, TimeUnit.SECONDS)
            .maximumSize(200)
            .build();
    
    /**
     * 获取统一历史记录（同步+排重）
     * 当 source 非空时走单表 JDBC 查询，彻底绕过 JPA proxy 开销；count 结果缓存 60s 减少翻页开销
     */
    public Page<UnifiedHistoryView> getUnifiedHistory(String source, Long taskId, String operationType, String status, int page, int size) {
        String op = operationType;
        if ("CLOUD_DOWNLOAD".equals(op)) {
            op = "DOWNLOAD";
        }
        PageRequest pageable = PageRequest.of(page, size);
        String cacheKey = source + "|" + taskId + "|" + op + "|" + status;
        long offset = (long) page * size;
        final String fop = op;
        final String fstatus = status;

        if ("VIDEO_STRM".equals(source)) {
            return queryVideoStrmHistory(taskId, fop, fstatus, pageable, cacheKey, size, offset);
        } else if ("EMBY".equals(source)) {
            List<UnifiedHistoryView> content = embyHistoryRepository.findUnifiedHistoryPage(taskId, fop, fstatus, size, offset);
            long total = countCache.get(cacheKey, k -> embyHistoryRepository.countUnifiedHistory(taskId, fop, fstatus));
            return new PageImpl<>(content, pageable, total);
        } else if ("DUPLICATE".equals(source)) {
            List<UnifiedHistoryView> content = duplicateHistoryRepository.findUnifiedHistoryPage(taskId, fop, fstatus, size, offset);
            long total = countCache.get(cacheKey, k -> duplicateHistoryRepository.countUnifiedHistory(taskId, fop, fstatus));
            return new PageImpl<>(content, pageable, total);
        } else if ("SYNC".equals(source) || "CLOUD".equals(source) || "FILEMGMT".equals(source) || "RECYCLE_BIN".equals(source)) {
            List<UnifiedHistoryView> content = historyRepository.findSyncSourceHistoryPage(source, taskId, fop, fstatus, size, offset);
            long total = countCache.get(cacheKey, k -> historyRepository.countSyncSourceHistory(source, taskId, fop, fstatus));
            return new PageImpl<>(content, pageable, total);
        } else if ("NOVEL_CRAWL".equals(source)) {
            return queryNovelCrawlHistory(taskId, fop, fstatus, pageable, cacheKey);
        } else if ("READER_SYNC".equals(source)) {
            return queryReaderSyncHistory(fop, fstatus, pageable, cacheKey);
        }

        return historyRepository.findUnifiedHistory(source, taskId, op, status, pageable);
    }

    /**
     * 用 JdbcTemplate 查询 video_strm_history，绕过 JPA interface projection 动态代理开销
     */
    private Page<UnifiedHistoryView> queryVideoStrmHistory(Long taskId, String op, String status,
                                                            PageRequest pageable, String cacheKey, int size, long offset) {
        List<Object> params = new ArrayList<>();
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        if (taskId != null) { where.append(" AND v.task_id = ?"); params.add(taskId); }
        if (op != null && !op.isEmpty()) { where.append(" AND v.operation_type = ?"); params.add(op); }
        if (status != null && !status.isEmpty()) { where.append(" AND v.status = ?"); params.add(status); }

        String dataSql = "SELECT v.id, v.task_id, v.operation_type, v.file_name, v.local_path, v.cloud_path," +
                " v.file_size, v.status, v.error_message, v.operation_time, v.duration_ms," +
                " v.provider, v.cloud_account_id, v.sha1" +
                " FROM video_strm_history v" + where + " ORDER BY v.operation_time DESC LIMIT ? OFFSET ?";
        List<Object> dataParams = new ArrayList<>(params);
        dataParams.add(size);
        dataParams.add(offset);

        List<UnifiedHistoryView> content = jdbcTemplate.query(dataSql, dataParams.toArray(), (rs, i) -> {
            long id = rs.getLong("id");
            Long syncTaskId = rs.getLong("task_id");
            String operationType = rs.getString("operation_type");
            String fileName = rs.getString("file_name");
            String localPath = rs.getString("local_path");
            String cloudPath = rs.getString("cloud_path");
            Long fileSize = rs.getObject("file_size") != null ? rs.getLong("file_size") : null;
            String rowStatus = rs.getString("status");
            String errorMessage = rs.getString("error_message");
            Timestamp ts = rs.getTimestamp("operation_time");
            LocalDateTime operationTime = ts != null ? ts.toLocalDateTime() : null;
            Long durationMs = rs.getObject("duration_ms") != null ? rs.getLong("duration_ms") : null;
            String provider = rs.getString("provider");
            Long cloudAccountId = rs.getObject("cloud_account_id") != null ? rs.getLong("cloud_account_id") : null;
            String sha1 = rs.getString("sha1");
            return new UnifiedHistoryDTO(id, syncTaskId, operationType, fileName, localPath, cloudPath,
                    fileSize, rowStatus, errorMessage, operationTime, durationMs, provider, cloudAccountId,
                    "VIDEO_STRM", sha1);
        });

        long total = countCache.get(cacheKey, k -> {
            String countSql = "SELECT count(*) FROM video_strm_history v" + where;
            Long c = jdbcTemplate.queryForObject(countSql, params.toArray(), Long.class);
            return c != null ? c : 0L;
        });
        return new PageImpl<>(content, pageable, total);
    }

    /** JDBC 映射的 DTO，实现 UnifiedHistoryView 接口 */
    record UnifiedHistoryDTO(
            Long id, Long syncTaskId, String operationType, String fileName,
            String localPath, String cloudPath, Long fileSize, String status,
            String errorMessage, LocalDateTime operationTime, Long durationMs,
            String provider, Long cloudAccountId, String source, String sha1
    ) implements UnifiedHistoryView {
        public Long getId() { return id; }
        public Long getSyncTaskId() { return syncTaskId; }
        public String getOperationType() { return operationType; }
        public String getFileName() { return fileName; }
        public String getLocalPath() { return localPath; }
        public String getCloudPath() { return cloudPath; }
        public Long getFileSize() { return fileSize; }
        public String getStatus() { return status; }
        public String getErrorMessage() { return errorMessage; }
        public LocalDateTime getOperationTime() { return operationTime; }
        public Long getDurationMs() { return durationMs; }
        public String getProvider() { return provider; }
        public Long getCloudAccountId() { return cloudAccountId; }
        public String getSource() { return source; }
        public String getSha1() { return sha1; }
    }



































    /**
     * 获取同步历史记录（分页，支持筛选）
     */
    public Page<SyncHistory> getHistory(Long taskId, String operationType, String status, int page, int size) {
        PageRequest pageRequest = PageRequest.of(page, size);
        
        // 解析操作类型和状态
        SyncHistory.OperationType opType = null;
        SyncHistory.OperationStatus opStatus = null;
        
        if (operationType != null && !operationType.isEmpty()) {
            try {
                opType = SyncHistory.OperationType.valueOf(operationType);
            } catch (IllegalArgumentException e) {
                log.warn("无效的操作类型: {}", operationType);
            }
        }
        
        if (status != null && !status.isEmpty()) {
            try {
                opStatus = SyncHistory.OperationStatus.valueOf(status);
            } catch (IllegalArgumentException e) {
                log.warn("无效的状态: {}", status);
            }
        }
        
        // 根据不同的筛选条件调用不同的查询方法
        if (taskId != null) {
            if (opType != null && opStatus != null) {
                return historyRepository.findBySyncTaskIdAndOperationTypeAndStatusOrderByOperationTimeDesc(
                        taskId, opType, opStatus, pageRequest);
            } else if (opType != null) {
                return historyRepository.findBySyncTaskIdAndOperationTypeOrderByOperationTimeDesc(
                        taskId, opType, pageRequest);
            } else if (opStatus != null) {
                return historyRepository.findBySyncTaskIdAndStatusOrderByOperationTimeDesc(
                        taskId, opStatus, pageRequest);
            } else {
                return historyRepository.findBySyncTaskIdOrderByOperationTimeDesc(taskId, pageRequest);
            }
        } else {
            if (opType != null && opStatus != null) {
                return historyRepository.findByOperationTypeAndStatusOrderByOperationTimeDesc(
                        opType, opStatus, pageRequest);
            } else if (opType != null) {
                return historyRepository.findByOperationTypeOrderByOperationTimeDesc(opType, pageRequest);
            } else if (opStatus != null) {
                return historyRepository.findByStatusOrderByOperationTimeDesc(opStatus, pageRequest);
            } else {
                return historyRepository.findAllByOrderByOperationTimeDesc(pageRequest);
            }
        }
    }
    
    /**
     * 获取指定时间范围内的历史记录
     */
    public List<SyncHistory> getHistoryByTimeRange(LocalDateTime start, LocalDateTime end) {
        return historyRepository.findByOperationTimeBetween(start, end);
    }
    
    /**
     * 导出历史记录为CSV
     */
    public String exportToCsv(String source, Long taskId, String operationType, String status) {
        String op = operationType;
        if ("CLOUD_DOWNLOAD".equals(op)) {
            op = "DOWNLOAD";
        }

        List<UnifiedHistoryView> histories = historyRepository.findUnifiedHistoryList(source, taskId, op, status);
        
        StringWriter writer = new StringWriter();
        DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
        
        // 写入表头
        writer.write("ID,来源,任务ID,操作类型,文件名,本地路径,云端路径,文件大小,状态,错误信息,操作时间,耗时(ms),SHA1\n");
        
        // 写入数据
        for (UnifiedHistoryView h : histories) {
            writer.write(String.format("%d,%s,%d,%s,\"%s\",\"%s\",\"%s\",%d,%s,\"%s\",%s,%d,%s\n",
                    h.getId(),
                    h.getSource(),
                    h.getSyncTaskId() != null ? h.getSyncTaskId() : 0,
                    h.getOperationType(),
                    escapeCsv(h.getFileName()),
                    escapeCsv(h.getLocalPath()),
                    escapeCsv(h.getCloudPath()),
                    h.getFileSize() != null ? h.getFileSize() : 0,
                    h.getStatus(),
                    escapeCsv(h.getErrorMessage()),
                    h.getOperationTime() != null ? h.getOperationTime().format(formatter) : "",
                    h.getDurationMs() != null ? h.getDurationMs() : 0,
                    escapeCsv(h.getSha1())
            ));
        }
        
        return writer.toString();
    }
    
    private String escapeCsv(String value) {
        if (value == null) return "";
        return value.replace("\"", "\"\"");
    }
    
    /**
     * 定时清理30天前的历史记录
     */
    @Scheduled(cron = "0 0 3 * * ?") // 每天凌晨3点执行
    @Transactional
    public void cleanupOldHistory() {
        LocalDateTime thirtyDaysAgo = LocalDateTime.now().minusDays(30);
        int deleted = historyRepository.deleteOlderThan(thirtyDaysAgo);
        if (deleted > 0) {
            log.info("清理了 {} 条30天前的历史记录", deleted);
        }
    }
    
    /**
     * 获取任务统计信息
     */
    public TaskStatistics getTaskStatistics(Long taskId) {
        long successCount = historyRepository.countByTaskIdAndStatus(taskId, SyncHistory.OperationStatus.SUCCESS);
        long failedCount = historyRepository.countByTaskIdAndStatus(taskId, SyncHistory.OperationStatus.FAILED);
        long skippedCount = historyRepository.countByTaskIdAndStatus(taskId, SyncHistory.OperationStatus.SKIPPED);
        
        return new TaskStatistics(successCount, failedCount, skippedCount);
    }

    public TaskStatistics getUnifiedTaskStatistics(String source, Long taskId, String operationType) {
        String op = operationType;
        if ("CLOUD_DOWNLOAD".equals(op)) {
            op = "DOWNLOAD";
        }
        long success = 0;
        long failed = 0;
        long skipped = 0;
        List<SyncHistoryRepository.UnifiedStatusCountView> rows = historyRepository.findUnifiedStatusCounts(source, taskId, op);
        for (SyncHistoryRepository.UnifiedStatusCountView r : rows) {
            if (r == null || r.getStatus() == null) continue;
            long c = r.getCnt() == null ? 0 : r.getCnt();
            if ("SUCCESS".equalsIgnoreCase(r.getStatus())) success += c;
            else if ("FAILED".equalsIgnoreCase(r.getStatus())) failed += c;
            else if ("SKIPPED".equalsIgnoreCase(r.getStatus())) skipped += c;
        }
        return new TaskStatistics(success, failed, skipped);
    }
    
    public record TaskStatistics(long successCount, long failedCount, long skippedCount) {}

    private Page<UnifiedHistoryView> queryNovelCrawlHistory(Long taskId, String op, String status,
                                                             Pageable pageable, String cacheKey) {
        Page<NovelCrawlHistory> page = novelCrawlHistoryService.search(
                "NOVEL_CRAWL", taskId, op, status, pageable);
        List<UnifiedHistoryView> content = page.getContent().stream()
                .map(this::mapNovelCrawlToUnified)
                .toList();
        return new PageImpl<>(content, pageable, page.getTotalElements());
    }

    private Page<UnifiedHistoryView> queryReaderSyncHistory(String op, String status,
                                                             Pageable pageable, String cacheKey) {
        Page<ReaderSyncHistory> page = readerSyncHistoryService.search(
                "READER_SYNC", op, status, pageable);
        List<UnifiedHistoryView> content = page.getContent().stream()
                .map(this::mapReaderSyncToUnified)
                .toList();
        return new PageImpl<>(content, pageable, page.getTotalElements());
    }

    private UnifiedHistoryView mapNovelCrawlToUnified(NovelCrawlHistory h) {
        return new UnifiedHistoryDTO(
                h.getId(),                    // id
                h.getTaskId(),                // syncTaskId
                h.getOperationType(),         // operationType
                h.getTitle(),                 // fileName
                null,                         // localPath
                h.getSourceUrl(),             // cloudPath
                h.getWordCount(),             // fileSize
                h.getStatus(),                // status
                h.getErrorMessage(),          // errorMessage
                h.getOperationTime(),         // operationTime
                null,                         // durationMs
                h.getSiteCode(),              // provider
                null,                         // cloudAccountId
                "NOVEL_CRAWL",                // source
                h.getContentHash()            // sha1
        );
    }

    private UnifiedHistoryView mapReaderSyncToUnified(ReaderSyncHistory h) {
        return new UnifiedHistoryDTO(
                h.getId(),                    // id
                null,                         // syncTaskId
                h.getOperationType(),         // operationType
                h.getTitle(),                 // fileName
                null,                         // localPath
                h.getReaderBookUrl(),         // cloudPath
                null,                         // fileSize
                h.getStatus(),                // status
                h.getErrorMessage(),          // errorMessage
                h.getOperationTime(),         // operationTime
                null,                         // durationMs
                h.getReaderBaseUrl(),         // provider
                null,                         // cloudAccountId
                "READER_SYNC",                // source
                null                          // sha1
        );
    }

    @Transactional
    public void clearAllHistory() {
        long videoCount = videoStrmHistoryRepository.count();
        long dupCount = duplicateHistoryRepository.count();
        long embyCount = embyHistoryRepository.count();
        long syncCount = historyRepository.count();
        long novelCrawlCount = countNovelCrawl();
        long readerSyncCount = countReaderSync();
        long total = videoCount + dupCount + embyCount + syncCount + novelCrawlCount + readerSyncCount;
        log.info("开始清空历史记录：sync={}, duplicate={}, videoStrm={}, emby={}, novelCrawl={}, readerSync={}, 合计={}",
                syncCount, dupCount, videoCount, embyCount, novelCrawlCount, readerSyncCount, total);
        videoStrmHistoryRepository.deleteAllInBatch();
        duplicateHistoryRepository.deleteAllInBatch();
        embyHistoryRepository.deleteAllInBatch();
        historyRepository.deleteAllInBatch();
        novelCrawlHistoryService.cleanupBefore(LocalDateTime.now());
        readerSyncHistoryService.cleanupBefore(LocalDateTime.now());
        log.info("历史记录清空完成，共删除 {} 条记录", total);
    }

    private long countNovelCrawl() {
        return novelCrawlHistoryService.search("NOVEL_CRAWL", null, null, null,
                PageRequest.of(0, 1)).getTotalElements();
    }

    private long countReaderSync() {
        return readerSyncHistoryService.search("READER_SYNC", null, null,
                PageRequest.of(0, 1)).getTotalElements();
    }
}
