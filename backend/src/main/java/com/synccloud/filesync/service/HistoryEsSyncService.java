package com.synccloud.filesync.service;

import co.elastic.clients.elasticsearch.core.BulkResponse;
import com.synccloud.filesync.entity.DuplicateHistory;
import com.synccloud.filesync.entity.EmbyHistory;
import com.synccloud.filesync.entity.EsHistorySyncState;
import com.synccloud.filesync.entity.SyncHistory;
import com.synccloud.filesync.entity.VideoStrmHistory;
import com.synccloud.filesync.repository.DuplicateHistoryRepository;
import com.synccloud.filesync.repository.EmbyHistoryRepository;
import com.synccloud.filesync.repository.EsHistorySyncStateRepository;
import com.synccloud.filesync.repository.SyncHistoryRepository;
import com.synccloud.filesync.repository.VideoStrmHistoryRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
@Slf4j
@RequiredArgsConstructor
public class HistoryEsSyncService {
    private static final int BATCH_SIZE = 500;
    private static final int MAX_LOOPS_PER_TICK = 20;

    private static final String SRC_SYNC_HISTORY = "SYNC_HISTORY";
    private static final String SRC_DUPLICATE_HISTORY = "DUPLICATE_HISTORY";
    private static final String SRC_VIDEO_STRM_HISTORY = "VIDEO_STRM_HISTORY";
    private static final String SRC_EMBY_HISTORY = "EMBY_HISTORY";

    private final EsHistorySyncStateRepository stateRepository;
    private final SyncHistoryRepository syncHistoryRepository;
    private final DuplicateHistoryRepository duplicateHistoryRepository;
    private final VideoStrmHistoryRepository videoStrmHistoryRepository;
    private final EmbyHistoryRepository embyHistoryRepository;
    private final ElasticsearchLogService elasticsearchLogService;

    @Scheduled(fixedDelayString = "${elasticsearch.history-sync-interval-ms:5000}")
    public void syncHistoryToEs() {
        if (!elasticsearchLogService.isEnabled()) return;
        syncLoop(SRC_SYNC_HISTORY);
        syncLoop(SRC_DUPLICATE_HISTORY);
        syncLoop(SRC_VIDEO_STRM_HISTORY);
        syncLoop(SRC_EMBY_HISTORY);
    }

    private void syncLoop(String source) {
        for (int i = 0; i < MAX_LOOPS_PER_TICK; i++) {
            long lastId = getLastId(source);
            List<ElasticsearchLogService.LogEntry> entries = new ArrayList<>();
            long maxId = lastId;

            if (SRC_SYNC_HISTORY.equals(source)) {
                List<SyncHistory> batch = syncHistoryRepository.findNextBatchById(lastId, PageRequest.of(0, BATCH_SIZE));
                for (SyncHistory h : batch) {
                    entries.add(toLogEntry(source, h));
                    if (h.getId() != null && h.getId() > maxId) maxId = h.getId();
                }
            } else if (SRC_DUPLICATE_HISTORY.equals(source)) {
                List<DuplicateHistory> batch = duplicateHistoryRepository.findNextBatchById(lastId, PageRequest.of(0, BATCH_SIZE));
                for (DuplicateHistory h : batch) {
                    entries.add(toLogEntry(source, h));
                    if (h.getId() != null && h.getId() > maxId) maxId = h.getId();
                }
            } else if (SRC_VIDEO_STRM_HISTORY.equals(source)) {
                List<VideoStrmHistory> batch = videoStrmHistoryRepository.findNextBatchById(lastId, PageRequest.of(0, BATCH_SIZE));
                for (VideoStrmHistory h : batch) {
                    entries.add(toLogEntry(source, h));
                    if (h.getId() != null && h.getId() > maxId) maxId = h.getId();
                }
            } else if (SRC_EMBY_HISTORY.equals(source)) {
                List<EmbyHistory> batch = embyHistoryRepository.findNextBatchById(lastId, PageRequest.of(0, BATCH_SIZE));
                for (EmbyHistory h : batch) {
                    entries.add(toLogEntry(source, h));
                    if (h.getId() != null && h.getId() > maxId) maxId = h.getId();
                }
            }

            if (entries.isEmpty()) return;

            boolean ok = writeEntries(entries);
            if (!ok) return;

            saveLastId(source, maxId);
            if (entries.size() < BATCH_SIZE) return;
        }
    }

    private boolean writeEntries(List<ElasticsearchLogService.LogEntry> entries) {
        Map<String, List<ElasticsearchLogService.LogEntry>> byIndex = new HashMap<>();
        for (ElasticsearchLogService.LogEntry e : entries) {
            String indexName = elasticsearchLogService.getIndexNameFor(e.getTimestamp());
            byIndex.computeIfAbsent(indexName, k -> new ArrayList<>()).add(e);
        }

        for (Map.Entry<String, List<ElasticsearchLogService.LogEntry>> kv : byIndex.entrySet()) {
            try {
                BulkResponse response = elasticsearchLogService.bulkIndex(kv.getKey(), kv.getValue());
                if (response != null && response.errors()) {
                    log.warn("历史记录同步到ES出现错误: index={}, batchSize={}", kv.getKey(), kv.getValue().size());
                    return false;
                }
            } catch (IOException e) {
                log.warn("历史记录同步到ES失败: {}", e.getMessage());
                return false;
            }
        }
        return true;
    }

    private long getLastId(String source) {
        return stateRepository.findById(source).map(s -> s.getLastId() == null ? 0L : s.getLastId()).orElse(0L);
    }

    private void saveLastId(String source, long lastId) {
        EsHistorySyncState state = stateRepository.findById(source).orElseGet(() ->
                EsHistorySyncState.builder().source(source).lastId(0L).updatedAt(LocalDateTime.now()).build()
        );
        state.setLastId(lastId);
        state.setUpdatedAt(LocalDateTime.now());
        stateRepository.save(state);
    }

    private ElasticsearchLogService.LogEntry toLogEntry(String source, SyncHistory h) {
        ElasticsearchLogService.LogEntry e = new ElasticsearchLogService.LogEntry();
        e.setEventId(source + ":" + h.getId());
        e.setTimestamp(h.getOperationTime() != null ? h.getOperationTime() : LocalDateTime.now());
        e.setLogger("HISTORY");
        e.setThread("history-es-sync");

        String status = h.getStatus() != null ? h.getStatus().name() : "";
        boolean failed = "FAILED".equalsIgnoreCase(status);
        e.setLevel(failed ? "ERROR" : "INFO");

        String op = h.getOperationType() != null ? h.getOperationType().name() : "";
        String src = resolveSyncSource(h);
        String operator = resolveOperator(h.getOperator(), src, h.getSyncTaskId());
        e.setMessage(buildMessage(src, op, status, h.getFileName()));
        e.setExtra(buildExtra(src, h.getId(), h.getSyncTaskId(), op, status, h.getProvider() != null ? h.getProvider().name() : null, h.getCloudAccountId(), h.getFileName(), h.getLocalPath(), h.getCloudPath(), h.getFileSize(), h.getErrorMessage(), h.getDurationMs(), null, operator));
        return e;
    }

    private ElasticsearchLogService.LogEntry toLogEntry(String source, DuplicateHistory h) {
        ElasticsearchLogService.LogEntry e = new ElasticsearchLogService.LogEntry();
        e.setEventId(source + ":" + h.getId());
        e.setTimestamp(h.getOperationTime() != null ? h.getOperationTime() : LocalDateTime.now());
        e.setLogger("HISTORY");
        e.setThread("history-es-sync");

        String status = h.getStatus() != null ? h.getStatus().name() : "";
        boolean failed = "FAILED".equalsIgnoreCase(status);
        e.setLevel(failed ? "ERROR" : "INFO");

        String op = h.getOperationType() != null ? h.getOperationType().name() : "";
        e.setMessage(buildMessage("DUPLICATE", op, status, h.getFileName()));
        String operator = resolveOperator(h.getOperator(), "DUPLICATE", h.getTaskId());
        e.setExtra(buildExtra("DUPLICATE", h.getId(), h.getTaskId(), op, status, null, null, h.getFileName(), "DELETE_LOCAL".equals(op) ? h.getFilePath() : null, "DELETE_CLOUD".equals(op) || "WHITELIST".equals(op) || "IGNORE".equals(op) ? h.getFilePath() : null, h.getFileSize(), h.getErrorMessage(), null, h.getSha1(), operator));
        return e;
    }

    private ElasticsearchLogService.LogEntry toLogEntry(String source, VideoStrmHistory h) {
        ElasticsearchLogService.LogEntry e = new ElasticsearchLogService.LogEntry();
        e.setEventId(source + ":" + h.getId());
        e.setTimestamp(h.getOperationTime() != null ? h.getOperationTime() : LocalDateTime.now());
        e.setLogger("HISTORY");
        e.setThread("history-es-sync");

        String status = h.getStatus() != null ? h.getStatus().name() : "";
        boolean failed = "FAILED".equalsIgnoreCase(status);
        e.setLevel(failed ? "ERROR" : "INFO");

        String op = h.getOperationType() != null ? h.getOperationType().name() : "";
        e.setMessage(buildMessage("VIDEO_STRM", op, status, h.getFileName()));
        String operator = resolveOperator(h.getOperator(), "VIDEO_STRM", h.getTaskId());
        e.setExtra(buildExtra("VIDEO_STRM", h.getId(), h.getTaskId(), op, status, h.getProvider(), h.getCloudAccountId(), h.getFileName(), h.getLocalPath(), h.getCloudPath(), h.getFileSize(), h.getErrorMessage(), h.getDurationMs(), h.getSha1(), operator));
        return e;
    }

    private ElasticsearchLogService.LogEntry toLogEntry(String source, EmbyHistory h) {
        ElasticsearchLogService.LogEntry e = new ElasticsearchLogService.LogEntry();
        e.setEventId(source + ":" + h.getId());
        e.setTimestamp(h.getOperationTime() != null ? h.getOperationTime() : LocalDateTime.now());
        e.setLogger("HISTORY");
        e.setThread("history-es-sync");

        String status = h.getStatus() != null ? h.getStatus().name() : "";
        boolean failed = "FAILED".equalsIgnoreCase(status);
        e.setLevel(failed ? "ERROR" : "INFO");

        String op = h.getOperationType() != null ? h.getOperationType().name() : "";
        e.setMessage(buildMessage("EMBY", op, status, h.getFileName()));
        String operator = resolveOperator(h.getOperator(), "EMBY", h.getEmbyAccountId());
        e.setExtra(buildExtra("EMBY", h.getId(), h.getEmbyAccountId(), op, status, h.getProvider(), h.getCloudAccountId(), h.getFileName(), h.getLocalPath(), null, null, h.getErrorMessage(), h.getDurationMs(), null, operator));
        return e;
    }

    private String resolveSyncSource(SyncHistory h) {
        Long taskId = h.getSyncTaskId();
        String op = h.getOperationType() != null ? h.getOperationType().name() : "";
        if (taskId != null && taskId == 0L) {
            if ("RENAME".equals(op) || "MOVE".equals(op) || "COPY".equals(op) || "DELETE_CLOUD".equals(op) || "DELETE_LOCAL".equals(op)) {
                return "FILEMGMT";
            }
            if ("DOWNLOAD".equals(op)) {
                return "CLOUD_DOWNLOAD";
            }
            return "CLOUD";
        }
        return "SYNC";
    }

    private String buildMessage(String src, String op, String status, String fileName) {
        String fn = fileName != null && !fileName.isBlank() ? fileName : "-";
        return "历史记录 " + src + " " + op + " " + status + " " + fn;
    }

    private String resolveOperator(String operator, String source, Long taskId) {
        if (operator != null && !operator.isBlank()) return operator;
        if ("SYNC".equals(source)) return "SYSTEM";
        if ("FILEMGMT".equals(source) || "CLOUD_DOWNLOAD".equals(source) || "CLOUD".equals(source)) return "MANUAL";
        if ("DUPLICATE".equals(source) || "VIDEO_STRM".equals(source) || "EMBY".equals(source)) return "SYSTEM";
        if (taskId != null && taskId == 0L) return "MANUAL";
        return "SYSTEM";
    }

    private Map<String, Object> buildExtra(
            String src,
            Long id,
            Long taskId,
            String op,
            String status,
            String provider,
            Long cloudAccountId,
            String fileName,
            String localPath,
            String cloudPath,
            Long fileSize,
            String errorMessage,
            Long durationMs,
            String sha1,
            String operator
    ) {
        Map<String, Object> extra = new HashMap<>();
        extra.put("category", "HISTORY");
        extra.put("source", src);
        extra.put("historyId", id);
        extra.put("taskId", taskId);
        extra.put("operationType", op);
        extra.put("status", status);
        extra.put("provider", provider);
        extra.put("cloudAccountId", cloudAccountId);
        extra.put("fileName", fileName);
        extra.put("localPath", localPath);
        extra.put("cloudPath", cloudPath);
        extra.put("fileSize", fileSize);
        extra.put("errorMessage", errorMessage);
        extra.put("durationMs", durationMs);
        extra.put("sha1", sha1);
        extra.put("operator", operator);
        extra.put("actorType", "MANUAL".equalsIgnoreCase(operator) ? "MANUAL" : "SYSTEM");
        return extra;
    }
}
