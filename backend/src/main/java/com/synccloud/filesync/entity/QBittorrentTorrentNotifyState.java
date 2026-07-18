package com.synccloud.filesync.entity;

import jakarta.persistence.*;
import lombok.Data;

import java.time.LocalDateTime;

@Entity
@Table(
        name = "qbittorrent_torrent_notify_state",
        uniqueConstraints = @UniqueConstraint(columnNames = {"account_id", "torrent_hash"})
)
@Data
public class QBittorrentTorrentNotifyState {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "account_id", nullable = false)
    private Long accountId;

    @Column(name = "torrent_hash", nullable = false, length = 64)
    private String torrentHash;

    @Column(name = "last_completed_on")
    private Long lastCompletedOn;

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
}
