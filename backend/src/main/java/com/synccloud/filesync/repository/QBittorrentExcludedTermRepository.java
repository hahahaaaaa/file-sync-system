package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.QBittorrentExcludedTerm;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface QBittorrentExcludedTermRepository extends JpaRepository<QBittorrentExcludedTerm, Long> {
    List<QBittorrentExcludedTerm> findByAccountId(Long accountId);
    List<QBittorrentExcludedTerm> findByAccountIdAndEnabledTrue(Long accountId);
}
