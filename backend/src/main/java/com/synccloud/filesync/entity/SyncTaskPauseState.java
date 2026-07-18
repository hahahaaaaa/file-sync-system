package com.synccloud.filesync.entity;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import lombok.Builder;

import java.time.LocalDateTime;

/**
 * 同步任务暂停状态持久化实体
 * 用于应用重启后从断点恢复同步任务
 */
@Entity
@Table(name = "sync_task_pause_state")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SyncTaskPauseState {

    @Id
    @Column(name = "task_id")
    private Long taskId;

    @Column(name = "download_ops_json", columnDefinition = "TEXT")
    private String downloadOpsJson;

    @Column(name = "upload_ops_json", columnDefinition = "TEXT")
    private String uploadOpsJson;

    @Column(name = "total_bytes")
    private Long totalBytes;

    @Column(name = "processed_count")
    private Integer processedCount;

    @Column(name = "transferred_bytes")
    private Long transferredBytes;

    @Column(name = "phase", length = 32)
    private String phase;

    @Column(name = "progress_json", columnDefinition = "TEXT")
    private String progressJson;

    @Column(name = "scan_state_json", columnDefinition = "TEXT")
    private String scanStateJson;

    @Column(name = "paused_at")
    private LocalDateTime pausedAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
}
