package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.CrawlerSite;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface CrawlerSiteRepository extends JpaRepository<CrawlerSite, String> {
    List<CrawlerSite> findByDeletedAtIsNullOrderByCodeAsc();

    List<CrawlerSite> findByEnabledTrueAndDeletedAtIsNullOrderByCodeAsc();

    Optional<CrawlerSite> findByCodeAndDeletedAtIsNull(String code);

    boolean existsByCode(String code);

    List<CrawlerSite> findByProxyIdAndDeletedAtIsNull(Long proxyId);
}
