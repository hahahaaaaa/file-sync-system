package com.synccloud.filesync.entity;

import jakarta.persistence.*;
import lombok.Data;
import java.time.LocalDateTime;
import java.time.LocalTime;

@Entity
@Table(name = "notification_robot_config")
@Data
public class NotificationRobotConfig {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private RobotType type;

    @Column(nullable = false)
    private String webhookUrl;

    private String secret;

    @Column(nullable = false)
    private Boolean enabled = true;

    private LocalTime notifyStartTime;

    private LocalTime notifyEndTime;

    private Integer notifyIntervalMinutes = 30;

    private LocalDateTime lastNotifyTime;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    @PrePersist
    public void prePersist() {
        createdAt = LocalDateTime.now();
        updatedAt = LocalDateTime.now();
    }

    @PreUpdate
    public void preUpdate() {
        updatedAt = LocalDateTime.now();
    }

    public enum RobotType {
        FEISHU,
        DINGTALK,
        QQ
    }
}
