package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.CrawlerTask;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface CrawlerTaskRepository extends JpaRepository<CrawlerTask, Long> {
    java.util.Optional<CrawlerTask> findFirstBySiteCodeAndRequestJsonContainingOrderByIdDesc(
            String siteCode, String requestJson);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from CrawlerTask t where t.id = :id")
    java.util.Optional<CrawlerTask> findForUpdate(@Param("id") Long id);

    java.util.List<CrawlerTask> findByScheduleEnabledTrue();

    boolean existsBySiteCodeAndScheduleEnabledTrue(String siteCode);

    long countBySiteCodeAndStatusIn(String siteCode, java.util.Collection<CrawlerTask.Status> statuses);

    /** 仍在使用某代理的未结束任务（用于代理删除拦截）。 */
    java.util.List<CrawlerTask> findByProxyIdAndStatusIn(Long proxyId, java.util.Collection<CrawlerTask.Status> statuses);

    java.util.List<CrawlerTask> findByProxyIdAndScheduleEnabledTrue(Long proxyId);

    java.util.List<CrawlerTask> findBySiteCodeAndScheduleEnabledTrue(String siteCode);

    java.util.List<CrawlerTask> findByStatusAndPauseReason(CrawlerTask.Status status, String pauseReason);

    /** 同一本书是否已有未结束的追更/补齐任务（避免追更每次检查都重复建整本重抓）。 */
    long countByTaskSourceAndStatusInAndRequestJsonContaining(
            String taskSource,
            java.util.Collection<CrawlerTask.Status> statuses,
            String requestJsonFragment);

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
