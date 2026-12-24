package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.CrawlerSiteTypeConfig;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CrawlerSiteTypeConfigRepository extends JpaRepository<CrawlerSiteTypeConfig, String> {
}
