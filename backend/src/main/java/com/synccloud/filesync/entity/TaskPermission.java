package com.synccloud.filesync.entity;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import lombok.Builder;

import java.time.LocalDateTime;

/**
 * 任务权限实体
 */
@Data
@Entity
@Table(name = "task_permission", uniqueConstraints = {
    @UniqueConstraint(columnNames = {"userId", "taskId"})
})
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class TaskPermission {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long userId;

    @Column(nullable = false)
    private Long taskId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Permission permission;

    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
    }

    public enum Permission {
        READ, WRITE, EXECUTE
    }
}
