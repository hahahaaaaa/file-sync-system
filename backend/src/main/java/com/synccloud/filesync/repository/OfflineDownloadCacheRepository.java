package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.OfflineDownloadCache;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface OfflineDownloadCacheRepository extends JpaRepository<OfflineDownloadCache, Long> {

    Page<OfflineDownloadCache> findByStatusIn(Collection<OfflineDownloadCache.CacheStatus> statuses, Pageable pageable);

    List<OfflineDownloadCache> findByStatusInOrderByCreatedTimeAsc(Collection<OfflineDownloadCache.CacheStatus> statuses);

    long countByStatusIn(Collection<OfflineDownloadCache.CacheStatus> statuses);
}
