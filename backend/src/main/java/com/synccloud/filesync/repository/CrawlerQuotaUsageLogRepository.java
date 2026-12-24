package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.CrawlerQuotaUsageLog;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;
import java.util.List;

public interface CrawlerQuotaUsageLogRepository extends JpaRepository<CrawlerQuotaUsageLog, Long> {
    List<CrawlerQuotaUsageLog> findTop50BySiteCodeOrderByIdDesc(String siteCode);

    long countBySiteCodeAndOccurredAtAfter(String siteCode, LocalDateTime after);

    /** 某账户在指定时间之后是否已有扣额流水：用于判断「今天的额度是否已经在用」。 */
    long countByAccountIdAndOccurredAtGreaterThanEqual(Long accountId, LocalDateTime start);
}
