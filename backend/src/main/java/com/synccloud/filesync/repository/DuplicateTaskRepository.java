package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.DuplicateTask;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface DuplicateTaskRepository extends JpaRepository<DuplicateTask, Long> {
    
    List<DuplicateTask> findByScheduleEnabledTrue();
    
    List<DuplicateTask> findByStatus(DuplicateTask.TaskStatus status);
    
    List<DuplicateTask> findAllByOrderByCreatedAtDesc();
}
