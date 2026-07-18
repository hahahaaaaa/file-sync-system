package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.ConflictHistory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ConflictHistoryRepository extends JpaRepository<ConflictHistory, Long> {
    List<ConflictHistory> findBySyncTaskIdOrderByCreatedAtDesc(Long syncTaskId);
}

