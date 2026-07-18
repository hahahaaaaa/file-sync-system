package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.CrawlerBrowserInstance;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface CrawlerBrowserInstanceRepository extends JpaRepository<CrawlerBrowserInstance, Long> {
    Optional<CrawlerBrowserInstance> findByTaskId(Long taskId);
}
