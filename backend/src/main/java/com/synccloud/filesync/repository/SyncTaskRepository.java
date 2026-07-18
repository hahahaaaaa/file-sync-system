package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.SyncTask;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface SyncTaskRepository extends JpaRepository<SyncTask, Long> {
    
    List<SyncTask> findByEnabledTrue();
    
    List<SyncTask> findByStatus(SyncTask.TaskStatus status);
    
    List<SyncTask> findByLocalPathContaining(String path);
    
    List<SyncTask> findByCloudPathContaining(String path);
}
