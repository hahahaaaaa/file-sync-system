package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.CrawlerProxy;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface CrawlerProxyRepository extends JpaRepository<CrawlerProxy, Long> {
    List<CrawlerProxy> findByEnabledTrueOrderByNameAsc();
    List<CrawlerProxy> findBySiteScopeInOrderByNameAsc(List<String> siteScopes);
}
