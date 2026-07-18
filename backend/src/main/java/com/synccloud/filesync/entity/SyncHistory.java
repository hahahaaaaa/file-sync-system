package com.synccloud.filesync.entity;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import lombok.Builder;

import java.time.LocalDateTime;
import com.synccloud.filesync.storage.StorageProvider;
import com.synccloud.filesync.util.OperatorContext;

/**
 * 同步历史记录实体
 */
@Data
@Entity
@Table(name = "sync_history", indexes = {
        @Index(name = "idx_sync_history_time", columnList = "operationTime DESC"),
        @Index(name = "idx_sync_history_task_type_status", columnList = "syncTaskId,operationType,status,operationTime DESC")
})
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SyncHistory {
    
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    
    private Long syncTaskId;

    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "varchar(32)")
    private StorageProvider provider;

    private Long cloudAccountId;
    
    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "varchar(32)")
    private OperationType operationType;
    
    private String fileName;
    
    private String localPath;
    
    private String cloudPath;
    
    private Long fileSize;
    
    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "varchar(32)")
    private OperationStatus status;
    
    @Column(length = 2048)
    private String errorMessage;
    
    @Column(length = 64)
    private String operator;

    private LocalDateTime operationTime;
    
    private Long durationMs;
    
    @PrePersist
    protected void onCreate() {
        operationTime = LocalDateTime.now();
        if (operator == null || operator.isBlank()) {
            operator = OperatorContext.getOrDefault("SYSTEM");
        }
    }
    
    public enum OperationType {
        SCHEDULE,      // 定时调度
        UNSCHEDULE,    // 取消调度
        TRIGGER,       // 定时触发
        ACCOUNT_ISSUE_PAUSE, // 账号异常暂停
        UPLOAD,        // 上传
        DOWNLOAD,      // 下载
        DELETE_LOCAL,  // 删除本地
        DELETE_CLOUD,  // 删除云端
        SKIP,          // 跳过
        CLOUD_DOWNLOAD, // 云下载
        RENAME,         // 重命名
        MOVE,           // 移动
        COPY,           // 复制
        MKDIR,          // 创建目录
        SEARCH,         // 搜索
        CONFLICT_AUTO_RENAME,   // 冲突处理：自动重命名
        CONFLICT_OVERWRITE_CLOUD, // 冲突处理：覆盖远程
        CONFLICT_KEEP_CLOUD,      // 冲突处理：保留远程
        RECYCLE_BIN_REVERT,       // 回收站：还原
        RECYCLE_BIN_DELETE        // 回收站：删除/清空
    }
    
    public enum OperationStatus {
        SUCCESS,  // 成功
        FAILED,   // 失败
        SKIPPED   // 跳过
    }
}
