package com.synccloud.filesync.entity;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import lombok.Builder;

import java.time.LocalDateTime;

/**
 * 离线操作日志实体
 * 用于记录离线时的所有文件操作，待联网后重放
 */
@Data
@Entity
@Table(name = "offline_operation_log", indexes = {
    @Index(name = "idx_offline_op_status", columnList = "status"),
    @Index(name = "idx_offline_op_created_time", columnList = "createdTime"),
    @Index(name = "idx_offline_op_task_id", columnList = "syncTaskId"),
    @Index(name = "idx_offline_op_scheduled_time", columnList = "scheduledTime")
})
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class OfflineOperation {
    
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    
    /**
     * 关联的同步任务ID
     */
    private Long syncTaskId;
    
    /**
     * 操作类型
     */
    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "varchar(32)")
    private OperationType operationType;
    
    /**
     * 文件本地路径
     */
    @Column(length = 1024)
    private String localPath;
    
    /**
     * 文件云端路径
     */
    @Column(length = 1024)
    private String cloudPath;
    
    /**
     * 文件名
     */
    @Column(length = 512)
    private String fileName;
    
    /**
     * 文件大小（字节）
     */
    private Long fileSize;
    
    /**
     * 文件SHA1（用于秒传和冲突检测）
     */
    @Column(length = 64)
    private String fileSha1;
    
    /**
     * 目标目录ID（云端）
     */
    @Column(length = 128)
    private String targetDirectoryId;
    
    /**
     * 重命名操作的旧文件名
     */
    @Column(length = 512)
    private String oldFileName;
    
    /**
     * 操作状态
     */
    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "varchar(32)")
    private OperationStatus status;
    
    /**
     * 重试次数
     */
    private Integer retryCount;
    
    /**
     * 最大重试次数
     */
    private Integer maxRetries;
    
    /**
     * 优先级（数字越小优先级越高）
     */
    private Integer priority;
    
    /**
     * 错误信息
     */
    @Column(length = 2048)
    private String errorMessage;
    
    /**
     * 操作元数据（JSON格式，存储额外信息）
     */
    @Column(length = 4096)
    private String metadata;
    
    /**
     * 创建时间
     */
    private LocalDateTime createdTime;
    
    /**
     * 更新时间
     */
    private LocalDateTime updatedTime;
    
    /**
     * 计划执行时间（用于延迟重试）
     */
    private LocalDateTime scheduledTime;
    
    /**
     * 完成时间
     */
    private LocalDateTime completedTime;
    
    @PrePersist
    protected void onCreate() {
        createdTime = LocalDateTime.now();
        updatedTime = LocalDateTime.now();
        if (status == null) {
            status = OperationStatus.PENDING;
        }
        if (retryCount == null) {
            retryCount = 0;
        }
        if (maxRetries == null) {
            maxRetries = 3;
        }
        if (priority == null) {
            priority = 5; // 默认中等优先级
        }
    }
    
    @PreUpdate
    protected void onUpdate() {
        updatedTime = LocalDateTime.now();
    }
    
    /**
     * 操作类型枚举
     */
    public enum OperationType {
        UPLOAD,          // 上传文件
        DOWNLOAD,        // 下载文件
        DELETE_LOCAL,    // 删除本地文件
        DELETE_CLOUD,    // 删除云端文件
        RENAME,          // 重命名文件
        MOVE,            // 移动文件
        UPDATE           // 更新文件（覆盖）
    }
    
    /**
     * 操作状态枚举
     */
    public enum OperationStatus {
        PENDING,         // 待执行
        PROCESSING,      // 执行中
        COMPLETED,       // 已完成
        FAILED,          // 失败
        CANCELLED,       // 已取消
        CONFLICTED       // 冲突（需要用户决策）
    }
    
    /**
     * 增加重试次数
     */
    public void incrementRetry() {
        this.retryCount = (this.retryCount == null ? 0 : this.retryCount) + 1;
    }
    
    /**
     * 是否可以重试
     */
    public boolean canRetry() {
        return retryCount < maxRetries;
    }
    
    /**
     * 是否已完成（成功或最终失败）
     */
    public boolean isFinished() {
        return status == OperationStatus.COMPLETED || 
               status == OperationStatus.CANCELLED ||
               (status == OperationStatus.FAILED && !canRetry());
    }
}
