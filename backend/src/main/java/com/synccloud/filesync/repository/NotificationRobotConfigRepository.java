package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.NotificationRobotConfig;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface NotificationRobotConfigRepository extends JpaRepository<NotificationRobotConfig, Long> {
    List<NotificationRobotConfig> findByEnabledTrue();
    List<NotificationRobotConfig> findByType(NotificationRobotConfig.RobotType type);
}
