package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.CrawlerSiteDomain;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface CrawlerSiteDomainRepository extends JpaRepository<CrawlerSiteDomain, Long> {
    List<CrawlerSiteDomain> findBySiteCodeOrderByPurposeAscKindAscPriorityAscIdAsc(String siteCode);

    List<CrawlerSiteDomain> findBySiteCodeAndPurposeAndEnabledTrueOrderByKindAscPriorityAscIdAsc(
            String siteCode, CrawlerSiteDomain.Purpose purpose);

    boolean existsBySiteCodeAndPurposeAndUrl(String siteCode, CrawlerSiteDomain.Purpose purpose, String url);

    java.util.Optional<CrawlerSiteDomain> findBySiteCodeAndUrl(String siteCode, String url);

    void deleteBySiteCode(String siteCode);
}
