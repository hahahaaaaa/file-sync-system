package com.synccloud.filesync.entity;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import lombok.Builder;

import java.time.LocalDateTime;

/**
 * 目录缓存实体
 */
@Data
@Entity
@Table(name = "directory_cache")
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DirectoryCache {
    
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    
    @Version
    private Long version;
    
    @Column(unique = true, nullable = false)
    private String directoryPath;
    
    @Column(nullable = false)
    private String directoryId;
    
    private String parentId;
    
    private String directoryName;
    
    private LocalDateTime cachedAt;
    
    private LocalDateTime expiresAt;
    
    @PrePersist
    protected void onCreate() {
        cachedAt = LocalDateTime.now();
        if (expiresAt == null) {
            expiresAt = LocalDateTime.now().plusHours(24);
        }
    }
    
    public boolean isExpired() {
        return expiresAt != null && LocalDateTime.now().isAfter(expiresAt);
    }
}
