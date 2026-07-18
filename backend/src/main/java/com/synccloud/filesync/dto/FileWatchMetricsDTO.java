package com.synccloud.filesync.dto;

import lombok.Builder;
import lombok.Data;

import java.util.Map;

/**
 * 文件监控指标DTO
 * 用于实时监控系统的性能和效果
 */
@Data
@Builder
public class FileWatchMetricsDTO {
    
    /**
     * 监控中的任务数量
     */
    private int watchingTaskCount;
    
    /**
     * 待处理的文件变化数量
     */
    private int pendingChangesCount;
    
    /**
     * 重命名候选数量
     */
    private int renameCandidatesCount;
    
    /**
     * 当前防抖延迟（秒）
     */
    private int debounceSeconds;
    
    /**
     * 忽略模式列表
     */
    private java.util.List<String> ignorePatterns;
    
    /**
     * 各任务的监控状态
     */
    private java.util.List<TaskWatchStatus> taskStatuses;
    
    /**
     * 事件统计
     */
    private EventStatistics eventStats;
    
    /**
     * 任务监控状态
     */
    @Data
    @Builder
    public static class TaskWatchStatus {
        private Long taskId;
        private String taskName;
        private String watchPath;
        private boolean isRunning;
        private int pendingFileCount;
        private long watchStartTime;
        private String watchDuration;
    }
    
    /**
     * 事件统计
     */
    @Data
    @Builder
    public static class EventStatistics {
        /**
         * 最近1小时的事件数量
         */
        private long eventsLastHour;
        
        /**
         * 最近24小时的事件数量
         */
        private long eventsLast24Hours;
        
        /**
         * 各类型事件数量
         */
        private Map<String, Long> eventTypeCount;
        
        /**
         * 被防抖合并的事件数量
         */
        private long debouncedEventsCount;
        
        /**
         * 平均防抖窗口大小
         */
        private double averageWindowSize;
    }
}
