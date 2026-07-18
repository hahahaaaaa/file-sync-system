package com.synccloud.filesync.entity;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import lombok.Builder;

import java.time.LocalDateTime;

/**
 * 重命名规则实体 - 用于保存用户自定义的重命名规则
 */
@Data
@Entity
@Table(name = "rename_rule")
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RenameRule {
    
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    
    @Column(nullable = false, length = 100)
    private String name;
    
    @Column(nullable = false, length = 50)
    private String mode;
    
    @Column(nullable = false)
    private Boolean ignoreExtension;
    
    // 查找替换配置 (JSON格式存储)
    @Column(name = "replace_config", length = 1000)
    private String replaceConfig;
    
    // 增删补配置 (JSON格式存储)
    @Column(name = "add_delete_config", length = 1000)
    private String addDeleteConfig;
    
    // 编号规则配置 (JSON格式存储)
    @Column(name = "numbering_config", length = 1000)
    private String numberingConfig;
    
    // 大小写配置 (JSON格式存储)
    @Column(name = "case_config", length = 500)
    private String caseConfig;
    
    @Column(name = "created_at")
    private LocalDateTime createdAt;
    
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
    
    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
        updatedAt = LocalDateTime.now();
        if (ignoreExtension == null) {
            ignoreExtension = true;
        }
    }
    
    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
