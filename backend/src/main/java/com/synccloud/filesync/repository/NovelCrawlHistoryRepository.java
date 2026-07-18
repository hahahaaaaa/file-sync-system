package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.NovelCrawlHistory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;

@Repository
public interface NovelCrawlHistoryRepository extends JpaRepository<NovelCrawlHistory, Long> {

    Page<NovelCrawlHistory> findBySourceAndTaskIdAndOperationTypeAndStatus(
            String source, Long taskId, String operationType, String status, Pageable pageable);

    Page<NovelCrawlHistory> findBySource(String source, Pageable pageable);

    void deleteByOperationTimeBefore(LocalDateTime before);
}
