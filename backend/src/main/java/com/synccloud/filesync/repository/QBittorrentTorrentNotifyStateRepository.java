package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.QBittorrentTorrentNotifyState;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface QBittorrentTorrentNotifyStateRepository extends JpaRepository<QBittorrentTorrentNotifyState, Long> {
    Optional<QBittorrentTorrentNotifyState> findByAccountIdAndTorrentHash(Long accountId, String torrentHash);
    void deleteByAccountIdAndTorrentHash(Long accountId, String torrentHash);
}
