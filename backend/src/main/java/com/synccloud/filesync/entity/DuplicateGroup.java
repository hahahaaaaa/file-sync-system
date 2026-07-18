package com.synccloud.filesync.entity;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import lombok.Builder;

import java.time.LocalDateTime;

/**
 * 重复文件组实体
 */
@Data
@Entity
@Table(name = "duplicate_group")
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DuplicateGroup {
    
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    
    private Long taskId;  // 关联的排重任务ID
    
    private String groupKey;
    
    @Enumerated(EnumType.STRING)
    private DuplicateType duplicateType;
    
    private String baseCode;
    
    private Long fileSize;
    
    private int fileCount;
    
    @Enumerated(EnumType.STRING)
    private ProcessStatus status;
    
    private String recommendedKeepFileId;
    
    private LocalDateTime detectedAt;
    
    private LocalDateTime processedAt;
    
    @PrePersist
    protected void onCreate() {
        detectedAt = LocalDateTime.now();
        if (status == null) {
            status = ProcessStatus.PENDING;
        }
    }
    
    public enum DuplicateType {
        BY_NAME,   // 按名称
        BY_SIZE,   // 按大小
        BY_CODE,   // 按番号基础码
        BY_SHA1,   // 按SHA1
        BY_REGEX   // 按自定义正则
    }
    
    public enum ProcessStatus {
        PENDING,     // 待处理
        PROCESSING,  // 处理中
        RESOLVED,    // 已处理
        IGNORED      // 已忽略
    }
}
