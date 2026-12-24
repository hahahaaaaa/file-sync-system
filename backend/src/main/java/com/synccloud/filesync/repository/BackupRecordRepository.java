package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.BackupRecord;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BackupRecordRepository extends JpaRepository<BackupRecord, Long> {
    Page<BackupRecord> findAllByOrderByCreatedAtDesc(Pageable pageable);

    Page<BackupRecord> findByTriggerTypeOrderByCreatedAtDesc(String triggerType, Pageable pageable);
}
