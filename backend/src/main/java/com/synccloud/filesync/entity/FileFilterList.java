package com.synccloud.filesync.entity;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import lombok.Builder;

import java.time.LocalDateTime;

/**
 * 黑白名单实体
 */
@Data
@Entity
@Table(name = "file_filter_list")
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class FileFilterList {
    
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    
    @Column(nullable = false)
    private String fileId;
    
    private String pickCode;  // 文件提取码，下载时需要
    
    private String fileName;
    
    private String filePath;
    
    private String baseCode;
    
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ListType listType;
    
    private Long syncTaskId;
    
    private String reason;
    
    private LocalDateTime createdAt;
    
    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
    }
    
    public enum ListType {
        WHITELIST,  // 白名单 - 跳过排重检查
        BLACKLIST   // 黑名单 - 排除在同步范围外
    }
}
