package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.CrawlerSiteAccount;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public interface CrawlerSiteAccountRepository extends JpaRepository<CrawlerSiteAccount, Long> {
    List<CrawlerSiteAccount> findAllByOrderBySiteCodeAscPriorityAscIdAsc();

    List<CrawlerSiteAccount> findBySiteCodeOrderByPriorityAscIdAsc(String siteCode);

    List<CrawlerSiteAccount> findBySiteCodeAndMemberChaptersAndStatusOrderByPriorityAscIdAsc(
            String siteCode, Boolean memberChapters, CrawlerSiteAccount.Status status);

    List<CrawlerSiteAccount> findBySiteCodeAndStatusOrderByPriorityAscIdAsc(
            String siteCode, CrawlerSiteAccount.Status status);

    void deleteBySiteCode(String siteCode);

    /**
     * 在额度内预留 1 次（跨天自动重置为 1）。返回 0 表示当天已达上限。
     * 上限判断与 +1 在同一条 SQL 里，多任务/多实例并发不会超发。
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE crawler_site_account
               SET daily_used_chapters = CASE WHEN daily_usage_date = :today
                                              THEN daily_used_chapters + 1 ELSE 1 END,
                   daily_usage_date   = :today,
                   last_used_at       = :now,
                   updated_at         = :now
             WHERE id = :accountId
               AND (daily_usage_date IS NULL
                    OR daily_usage_date <> :today
                    OR daily_used_chapters < :limit)
            """, nativeQuery = true)
    int reserveDailyUsageWithinLimit(@Param("accountId") Long accountId,
                                     @Param("today") LocalDate today,
                                     @Param("limit") int limit,
                                     @Param("now") LocalDateTime now);

    /** 退回 1 次（只有当天计数才退），不会减到负数。 */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE crawler_site_account
               SET daily_used_chapters = CASE WHEN daily_used_chapters > 0
                                              THEN daily_used_chapters - 1 ELSE 0 END,
                   updated_at = :now
             WHERE id = :accountId
               AND daily_usage_date = :today
            """, nativeQuery = true)
    int releaseDailyUsage(@Param("accountId") Long accountId,
                          @Param("today") LocalDate today,
                          @Param("now") LocalDateTime now);
}
