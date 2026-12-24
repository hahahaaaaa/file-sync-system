package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.CrawlerAdapter;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CrawlerAdapterRepository extends JpaRepository<CrawlerAdapter, String> {
}
