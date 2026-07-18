package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.SyncTaskPauseState;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface SyncTaskPauseStateRepository extends JpaRepository<SyncTaskPauseState, Long> {
}
