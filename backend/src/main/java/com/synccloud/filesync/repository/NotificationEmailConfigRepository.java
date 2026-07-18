package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.NotificationEmailConfig;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface NotificationEmailConfigRepository extends JpaRepository<NotificationEmailConfig, Long> {
}

