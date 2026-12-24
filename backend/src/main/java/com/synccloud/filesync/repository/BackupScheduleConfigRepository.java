package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.BackupScheduleConfig;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BackupScheduleConfigRepository extends JpaRepository<BackupScheduleConfig, Long> {
}
