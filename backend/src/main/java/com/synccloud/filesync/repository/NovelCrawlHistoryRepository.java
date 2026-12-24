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

    /**
     * 阅读记录节流：同一本书 10 分钟内只写一条历史，
     * 否则阅读器每 5 秒保存一次进度会把历史记录刷满。
     */
    boolean existsBySourceAndArticleIdAndOperationTimeAfter(
            String source, Long articleId, LocalDateTime after);

    void deleteByOperationTimeBefore(LocalDateTime before);
}
