package com.synccloud.filesync.entity;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import lombok.Builder;

import java.time.LocalDateTime;

/**
 * 重复文件项实体
 */
@Data
@Entity
@Table(name = "duplicate_file")
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DuplicateFile {
    
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    
    private Long groupId;
    
    @Column(nullable = false)
    private String fileId;
    
    private String pickCode;  // 文件提取码
    
    @Column(nullable = false)
    private String fileName;
    
    private String filePath;
    
    private Long fileSize;
    
    private String baseCode;
    
    @Enumerated(EnumType.STRING)
    private FileSource source;
    
    private String localPath;
    
    private LocalDateTime uploadTime;
    
    private boolean recommended;
    
    private boolean selected;

    /** 文件命中黑名单时仍保留在重复组中，供前端默认选择整组。 */
    private boolean blacklisted;
    
    @Enumerated(EnumType.STRING)
    private FileAction action;
    
    private LocalDateTime createdAt;
    
    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
        if (action == null) {
            action = FileAction.PENDING;
        }
    }
    
    public enum FileAction {
        PENDING,  // 待决定
        KEEP,     // 保留
        DELETE    // 删除
    }
    
    public enum FileSource {
        CLOUD,   // 云端文件
        LOCAL    // 本地文件
    }
}
