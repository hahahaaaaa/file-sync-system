package com.synccloud.filesync.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Entity
@Table(name = "client_device")
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ClientDevice {

    @Id
    @Column(length = 64)
    private String clientId;

    private String name;

    private String hostname;

    private String os;

    private String arch;

    private String version;

    @Column(length = 1024)
    private String backendUrl;

    @Column(length = 2048)
    private String metadataJson;

    private LocalDateTime registeredAt;

    private LocalDateTime lastHeartbeatAt;

    private LocalDateTime updatedAt;

    @PrePersist
    public void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        registeredAt = now;
        updatedAt = now;
        if (lastHeartbeatAt == null) {
            lastHeartbeatAt = now;
        }
    }

    @PreUpdate
    public void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
