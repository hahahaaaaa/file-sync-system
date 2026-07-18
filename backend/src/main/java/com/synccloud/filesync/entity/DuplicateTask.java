package com.synccloud.filesync.entity;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import lombok.Builder;

import java.time.LocalDateTime;

/**
 * 排重任务实体
 */
@Data
@Entity
@Table(name = "duplicate_task")
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DuplicateTask {
    
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    
    @Column(nullable = false)
    private String taskName;
    
    private String description;
    
    // 扫描范围配置
    @Column(columnDefinition = "TEXT")
    private String cloudDirectories;  // JSON格式

    private String cloudAccountType; // CLOUD115, BAIDU_PAN
    private String cloudAccountId;   // 具体的账号ID

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, columnDefinition = "varchar(32)")
    @Builder.Default
    private ExecutionMode executionMode = ExecutionMode.SERVER;
    
    @Column(columnDefinition = "TEXT")
    private String localDirectories;  // JSON格式
    
    @Column(columnDefinition = "TEXT")
    private String includeTypes;  // JSON格式
    
    @Column(columnDefinition = "TEXT")
    private String includeSuffixes;  // JSON格式
    
    // 排重策略
    @Column(columnDefinition = "boolean default true")
    @Builder.Default
    private boolean checkByCode = true;
    @Column(columnDefinition = "boolean default true")
    @Builder.Default
    private boolean checkBySize = true;
    @Column(columnDefinition = "boolean default false")
    @Builder.Default
    private boolean checkByName = false;

    private String customRegex; // 自定义正则规则

    // 获取文件详情配置
    @Column(columnDefinition = "boolean default true")
    @Builder.Default
    private boolean fetchFileDetails = true; // 是否获取文件详情（调用API获取file_id等详细信息）

    // 定时任务配置
    @Column(columnDefinition = "boolean default false")
    @Builder.Default
    private boolean scheduleEnabled = false;
    private String cronExpression;
    
    // 任务状态
    @Enumerated(EnumType.STRING)
    @Builder.Default
    private TaskStatus status = TaskStatus.IDLE;
    
    // 统计信息
    @Builder.Default
    private Integer totalFiles = 0;
    @Builder.Default
    private Integer scannedFiles = 0;
    @Builder.Default
    private Integer duplicateGroups = 0;
    @Builder.Default
    private Integer duplicateFiles = 0;
    
    private LocalDateTime lastRunTime;
    private LocalDateTime nextRunTime;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    
    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
        updatedAt = LocalDateTime.now();
        if (executionMode == null) {
            executionMode = ExecutionMode.SERVER;
        }
    }
    
    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
    
    public enum TaskStatus {
        IDLE,       // 空闲
        SCANNING,   // 扫描中
        ANALYZING,  // 分析中
        COMPLETED,  // 已完成
        PAUSED,     // 已暂停
        ERROR       // 错误
    }

    public enum ExecutionMode {
        SERVER,
        CLIENT
    }
}
