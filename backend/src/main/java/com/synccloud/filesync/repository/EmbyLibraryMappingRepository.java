package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.EmbyLibraryMapping;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface EmbyLibraryMappingRepository extends JpaRepository<EmbyLibraryMapping, Long> {
    List<EmbyLibraryMapping> findByEmbyAccountId(Long embyAccountId);
    List<EmbyLibraryMapping> findByQbittorrentAccountId(Long qbittorrentAccountId);
    List<EmbyLibraryMapping> findByAutoRefreshTrue();
    List<EmbyLibraryMapping> findBySyncDeleteTrue();
    List<EmbyLibraryMapping> findByQbittorrentAccountIdAndAutoRefreshTrue(Long qbittorrentAccountId);
    List<EmbyLibraryMapping> findByQbittorrentAccountIdAndSyncDeleteTrue(Long qbittorrentAccountId);
}
