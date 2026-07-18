package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.CrawlerSite;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface CrawlerSiteRepository extends JpaRepository<CrawlerSite, String> {
    List<CrawlerSite> findByEnabledTrueOrderByCodeAsc();
}
