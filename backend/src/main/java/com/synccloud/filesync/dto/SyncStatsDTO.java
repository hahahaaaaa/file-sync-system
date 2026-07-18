package com.synccloud.filesync.dto;

import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import lombok.Builder;

import java.util.List;
import java.util.Map;

/**
 * 同步统计DTO
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SyncStatsDTO {
    private Long taskId;
    private String granularity; // day/week/month/overall
    private List<TimeSeriesPoint> timeSeries;
    private OverallSummary summary;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class TimeSeriesPoint {
        private String period; // 日期或周标识
        private long fileCount;
        private long uploadCount;
        private long downloadCount;
        private long uploadBytes;
        private long downloadBytes;
        private long successCount;
        private long failCount;
        private double successRate;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class OverallSummary {
        private long totalFiles;
        private long totalUploads;
        private long totalDownloads;
        private long totalUploadBytes;
        private long totalDownloadBytes;
        private long totalSuccess;
        private long totalFail;
        private double overallSuccessRate;
        private long totalTasks;
        private long activeTasks;
    }

    /**
     * 便捷方法：从Map列表构建timeSeries
     */
    public static SyncStatsDTO fromRawData(Long taskId, String granularity, List<Map<String, Object>> rawData, OverallSummary summary) {
        List<TimeSeriesPoint> points = rawData.stream().map(row -> {
            String period = String.valueOf(row.get("period"));
            long uploadCount = toLong(row.get("upload_count"));
            long downloadCount = toLong(row.get("download_count"));
            long successCount = toLong(row.get("success_count"));
            long failCount = toLong(row.get("fail_count"));
            long total = successCount + failCount;
            return TimeSeriesPoint.builder()
                    .period(period)
                    .fileCount(uploadCount + downloadCount)
                    .uploadCount(uploadCount)
                    .downloadCount(downloadCount)
                    .uploadBytes(toLong(row.get("upload_bytes")))
                    .downloadBytes(toLong(row.get("download_bytes")))
                    .successCount(successCount)
                    .failCount(failCount)
                    .successRate(total > 0 ? (double) successCount / total * 100 : 0)
                    .build();
        }).toList();

        return SyncStatsDTO.builder()
                .taskId(taskId)
                .granularity(granularity)
                .timeSeries(points)
                .summary(summary)
                .build();
    }

    private static long toLong(Object val) {
        if (val == null) return 0;
        if (val instanceof Number) return ((Number) val).longValue();
        try { return Long.parseLong(String.valueOf(val)); } catch (NumberFormatException e) { return 0; }
    }
}
