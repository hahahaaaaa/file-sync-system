package com.synccloud.filesync.entity;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import lombok.Builder;

import java.time.LocalDateTime;
import com.synccloud.filesync.util.OperatorContext;

/**
 * 文件排重历史记录实体
 */
@Data
@Entity
@Table(name = "duplicate_history", indexes = {
        @Index(name = "idx_dup_history_time", columnList = "operationTime DESC"),
        @Index(name = "idx_dup_history_task_time", columnList = "taskId,operationTime DESC")
})
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DuplicateHistory {
    
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    
    private Long taskId;  // 关联的排重任务ID
    
    @Enumerated(EnumType.STRING)
    private OperationType operationType;
    
    private String fileName;
    
    private String filePath;  // 文件路径（本地或云端）
    
    private String fileId;    // 云端文件ID
    
    private Long fileSize;
    
    private String sha1;      // 文件SHA1
    
    private Long groupId;     // 关联的重复组ID
    
    @Enumerated(EnumType.STRING)
    private OperationStatus status;
    
    private String errorMessage;
    
    @Column(length = 64)
    private String operator;

    private String provider;         // 云厂商 (CLOUD115, BAIDU_PAN 等)

    private Long cloudAccountId;     // 云账户ID

    private LocalDateTime operationTime;
    
    @PrePersist
    protected void onCreate() {
        operationTime = LocalDateTime.now();
        if (operator == null || operator.isBlank()) {
            operator = OperatorContext.getOrDefault("SYSTEM");
        }
    }
    
    public enum OperationType {
        DELETE_LOCAL,     // 删除本地文件
        DELETE_CLOUD,     // 删除云端文件
        WHITELIST,        // 加入白名单
        IGNORE,           // 忽略处理
        ACCOUNT_ISSUE_PAUSE // 账号异常暂停
    }
    
    public enum OperationStatus {
        SUCCESS,
        FAILED,
        SKIPPED
    }
}
