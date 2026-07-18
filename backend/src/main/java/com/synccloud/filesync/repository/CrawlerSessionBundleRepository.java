package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.CrawlerSessionBundle;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface CrawlerSessionBundleRepository extends JpaRepository<CrawlerSessionBundle, Long> {
    List<CrawlerSessionBundle> findBySiteCodeOrderByLastSyncedAtDesc(String siteCode);
    List<CrawlerSessionBundle> findAllByOrderByLastSyncedAtDesc();
    Optional<CrawlerSessionBundle> findFirstBySiteCodeAndProfileIdAndStatusOrderByLastSyncedAtDesc(
            String siteCode,
            String profileId,
            CrawlerSessionBundle.Status status
    );
    Optional<CrawlerSessionBundle> findFirstBySiteCodeAndStatusOrderByLastSyncedAtDesc(
            String siteCode,
            CrawlerSessionBundle.Status status
    );
}
