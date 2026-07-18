package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.CrawlerTask;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface CrawlerTaskRepository extends JpaRepository<CrawlerTask, Long> {

    java.util.List<CrawlerTask> findByScheduleEnabledTrue();

    @Query("""
            SELECT t FROM CrawlerTask t
            WHERE (:siteCode IS NULL OR t.siteCode = :siteCode)
              AND (:status IS NULL OR t.status = :status)
            ORDER BY t.createdAt DESC
            """)
    Page<CrawlerTask> search(@Param("siteCode") String siteCode,
                             @Param("status") CrawlerTask.Status status,
                             Pageable pageable);
}
