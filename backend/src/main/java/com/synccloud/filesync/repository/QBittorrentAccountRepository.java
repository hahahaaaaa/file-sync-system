package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.QBittorrentAccount;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface QBittorrentAccountRepository extends JpaRepository<QBittorrentAccount, Long> {
    List<QBittorrentAccount> findByEnabledTrue();
    Optional<QBittorrentAccount> findByServerUrl(String serverUrl);
}
