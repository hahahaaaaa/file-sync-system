package com.synccloud.filesync.entity;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import lombok.Builder;

import java.time.LocalDateTime;

/**
 * 文件元数据缓存实体
 * 用于冲突检测和离线访问
 */
@Data
@Entity
@Table(name = "file_metadata_cache", indexes = {
    @Index(name = "idx_metadata_task_path", columnList = "syncTaskId,localPath", unique = true),
    @Index(name = "idx_metadata_sha1", columnList = "fileSha1"),
    @Index(name = "idx_metadata_cloud_id", columnList = "cloudFileId")
})
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class FileMetadataCache {
    
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    
    /**
     * 关联的同步任务ID
     */
    private Long syncTaskId;
    
    /**
     * 本地文件路径
     */
    @Column(length = 1024)
    private String localPath;
    
    /**
     * 云端文件路径
     */
    @Column(length = 1024)
    private String cloudPath;
    
    /**
     * 云端文件ID
     */
    @Column(length = 128)
    private String cloudFileId;
    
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
     * 文件SHA1
     */
    @Column(length = 64)
    private String fileSha1;
    
    /**
     * 云端ETag（用于冲突检测）
     */
    @Column(length = 128)
    private String cloudETag;
    
    /**
     * 本地文件最后修改时间
     */
    private LocalDateTime localModifiedTime;
    
    /**
     * 云端文件最后修改时间
     */
    private LocalDateTime cloudModifiedTime;
    
    /**
     * 上次同步时间
     */
    private LocalDateTime lastSyncTime;
    
    /**
     * 同步方向
     */
    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "varchar(32)")
    private SyncDirection lastSyncDirection;
    
    /**
     * 文件状态
     */
    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "varchar(32)")
    private FileStatus status;
    
    /**
     * 是否存在冲突
     */
    private Boolean hasConflict;
    
    /**
     * 冲突类型
     */
    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "varchar(32)")
    private ConflictType conflictType;
    
    /**
     * 冲突检测时间
     */
    private LocalDateTime conflictDetectedTime;
    
    /**
     * 创建时间
     */
    private LocalDateTime createdTime;
    
    /**
     * 更新时间
     */
    private LocalDateTime updatedTime;
    
    @PrePersist
    protected void onCreate() {
        createdTime = LocalDateTime.now();
        updatedTime = LocalDateTime.now();
        if (status == null) {
            status = FileStatus.SYNCED;
        }
        if (hasConflict == null) {
            hasConflict = false;
        }
    }
    
    @PreUpdate
    protected void onUpdate() {
        updatedTime = LocalDateTime.now();
    }
    
    /**
     * 同步方向枚举
     */
    public enum SyncDirection {
        UPLOAD,      // 上传到云端
        DOWNLOAD     // 从云端下载
    }
    
    /**
     * 文件状态枚举
     */
    public enum FileStatus {
        SYNCED,          // 已同步
        LOCAL_MODIFIED,  // 本地已修改
        CLOUD_MODIFIED,  // 云端已修改
        BOTH_MODIFIED,   // 双向修改（冲突）
        LOCAL_ONLY,      // 仅本地存在
        CLOUD_ONLY,      // 仅云端存在
        DELETED          // 已删除
    }
    
    /**
     * 冲突类型枚举
     */
    public enum ConflictType {
        MODIFY_MODIFY,   // 双向修改冲突
        DELETE_MODIFY,   // 删除-修改冲突
        MODIFY_DELETE,   // 修改-删除冲突
        RENAME_RENAME    // 双向重命名冲突
    }
    
    /**
     * 标记为冲突
     */
    public void markAsConflict(ConflictType type) {
        this.hasConflict = true;
        this.conflictType = type;
        this.conflictDetectedTime = LocalDateTime.now();
        this.status = FileStatus.BOTH_MODIFIED;
    }
    
    /**
     * 解决冲突
     */
    public void resolveConflict() {
        this.hasConflict = false;
        this.conflictType = null;
        this.status = FileStatus.SYNCED;
        this.lastSyncTime = LocalDateTime.now();
    }
    
    /**
     * 检查本地文件是否被修改
     */
    public boolean isLocalModified(LocalDateTime currentLocalModifiedTime) {
        return lastSyncTime != null &&
               currentLocalModifiedTime != null &&
               currentLocalModifiedTime.isAfter(lastSyncTime);
    }
    
    /**
     * 检查云端文件是否被修改（通过ETag）
     */
    public boolean isCloudModified(String newETag) {
        return cloudETag != null && 
               newETag != null && 
               !cloudETag.equals(newETag);
    }
}
