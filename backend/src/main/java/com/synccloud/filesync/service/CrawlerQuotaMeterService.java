package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.CrawlerQuotaUsageLog;
import com.synccloud.filesync.entity.CrawlerSiteAccount;
import com.synccloud.filesync.repository.CrawlerQuotaUsageLogRepository;
import com.synccloud.filesync.repository.CrawlerSiteAccountRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 额度实时计量（F6.2）：每采集完一章即时累加并主动推送。
 *
 * <p>唯一真相源是 {@code crawler_site_account.daily_used_chapters}（DB 原子累加）；
 * 追更、普通采集、手动整本重抓共用同一池，不切分（D20）。
 * 漫画和小说的正文额度统一由 worker 在请求前预留。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CrawlerQuotaMeterService {

    private final JdbcTemplate jdbcTemplate;
    private final CrawlerSiteAccountRepository accountRepository;
    private final CrawlerQuotaUsageLogRepository usageLogRepository;
    private final QuotaPushService pushService;

    /**
     * 单章完成：原子累加 + 写流水 + 推送。
     *
     * @return 最新额度快照；账户未设置上限时不计数，仅返回当前值
     */
    @Transactional
    public Map<String, Object> onChapterCompleted(String siteCode, Long accountId, Long taskId,
                                                  String taskSource, String contentType) {
        if (accountId == null) {
            return snapshot(siteCode, null, null, contentType, taskSource);
        }
        CrawlerSiteAccount account = accountRepository.findById(accountId).orElse(null);
        if (account == null) {
            return snapshot(siteCode, null, accountId, contentType, taskSource);
        }
        LocalDate today = LocalDate.now();
        // 跨天自动重置：与 CrawlerQuotaResetScheduler 的 0:05 口径保持一致
        if (account.getDailyUsageDate() == null || !today.equals(account.getDailyUsageDate())) {
            jdbcTemplate.update("UPDATE crawler_site_account SET daily_used_chapters = 0, daily_usage_date = ? "
                    + "WHERE id = ?", today, accountId);
            account.setDailyUsedChapters(0);
            account.setDailyUsageDate(today);
        }
        boolean counted = account.getDailyChapterLimit() != null && account.getDailyChapterLimit() > 0;
        if (counted) {
            jdbcTemplate.update("UPDATE crawler_site_account "
                            + "SET daily_used_chapters = daily_used_chapters + 1, daily_usage_date = ? WHERE id = ?",
                    today, accountId);
        }
        Integer used = jdbcTemplate.queryForObject(
                "SELECT daily_used_chapters FROM crawler_site_account WHERE id = ?", Integer.class, accountId);
        int safeUsed = used == null ? 0 : used;

        try {
            usageLogRepository.save(CrawlerQuotaUsageLog.builder()
                    .siteCode(siteCode)
                    .accountId(accountId)
                    .taskId(taskId)
                    .taskSource(taskSource)
                    .contentType(contentType)
                    .delta(counted ? 1 : 0)
                    .usedAfter(safeUsed)
                    .occurredAt(LocalDateTime.now())
                    .build());
        } catch (Exception e) {
            log.warn("额度流水写入失败 accountId={}: {}", accountId, e.getMessage());
        }

        Map<String, Object> snapshot = snapshot(siteCode, safeUsed, accountId, contentType, taskSource);
        snapshot.put("dailyChapterLimit", account.getDailyChapterLimit());
        snapshot.put("todayRemaining", account.getDailyChapterLimit() == null || account.getDailyChapterLimit() <= 0
                ? null : Math.max(0, account.getDailyChapterLimit() - safeUsed));
        pushService.push(siteCode, snapshot);
        return snapshot;
    }

    /** 当前额度快照（页面定时 / 切回页面重拉）。 */
    public Map<String, Object> current(String siteCode, Long accountId) {
        CrawlerSiteAccount account = accountId == null
                ? accountRepository.findBySiteCodeOrderByPriorityAscIdAsc(siteCode).stream().findFirst().orElse(null)
                : accountRepository.findById(accountId).orElse(null);
        if (account == null) {
            return snapshot(siteCode, null, accountId, null, null);
        }
        LocalDate today = LocalDate.now();
        boolean sameDay = today.equals(account.getDailyUsageDate());
        Integer used = sameDay ? (account.getDailyUsedChapters() == null ? 0 : account.getDailyUsedChapters()) : 0;
        Map<String, Object> snapshot = snapshot(siteCode, used, account.getId(), null, null);
        snapshot.put("dailyChapterLimit", account.getDailyChapterLimit());
        snapshot.put("todayRemaining", account.getDailyChapterLimit() == null || account.getDailyChapterLimit() <= 0
                ? null : Math.max(0, account.getDailyChapterLimit() - used));
        return snapshot;
    }

    private Map<String, Object> snapshot(String siteCode, Integer todayUsed, Long accountId,
                                         String contentType, String taskSource) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("siteCode", siteCode);
        snapshot.put("accountId", accountId);
        snapshot.put("todayUsed", todayUsed == null ? 0 : todayUsed);
        snapshot.put("contentType", contentType);
        snapshot.put("taskSource", taskSource);
        snapshot.put("timestamp", LocalDateTime.now().toString());
        return snapshot;
    }
}
