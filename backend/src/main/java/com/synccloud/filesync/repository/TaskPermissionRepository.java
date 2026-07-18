package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.TaskPermission;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface TaskPermissionRepository extends JpaRepository<TaskPermission, Long> {
    List<TaskPermission> findByUserIdAndTaskId(Long userId, Long taskId);
    List<TaskPermission> findByUserId(Long userId);
    List<TaskPermission> findByTaskId(Long taskId);
    boolean existsByUserIdAndTaskIdAndPermission(Long userId, Long taskId, TaskPermission.Permission permission);
    void deleteByUserIdAndTaskId(Long userId, Long taskId);
}
