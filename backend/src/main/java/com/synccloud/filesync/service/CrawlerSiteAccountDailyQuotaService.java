package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.CrawlerSiteAccount;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.CrawlerSiteAccountRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * UAA 站点账户「每日章节正文额度」。
 * <p>
 * 计量单位是成功读取的章节正文数（见 md/UAA单账户每日抓取额度方案.md）：
 * 采集与在线阅读共用同一份计数；未设置上限（NULL/0）的账户不计数、不产生额外请求。
 */
@Slf4j
@Service
public class CrawlerSiteAccountDailyQuotaService {
    /** 每日上限的合法区间上界。 */
    public static final int MAX_DAILY_CHAPTER_LIMIT = 100_000;

    private final CrawlerSiteAccountRepository accountRepository;
    private final Clock clock;

    @Autowired
    public CrawlerSiteAccountDailyQuotaService(
            CrawlerSiteAccountRepository accountRepository,
            @Value("${crawler.quota.zone:Asia/Shanghai}") String zone) {
        this(accountRepository, Clock.system(ZoneId.of(zone)));
    }

    /** 只给单测用，避免依赖系统时间。 */
    CrawlerSiteAccountDailyQuotaService(CrawlerSiteAccountRepository accountRepository, Clock clock) {
        this.accountRepository = accountRepository;
        this.clock = clock;
    }

    public LocalDate today() {
        return LocalDate.now(clock);
    }

    public LocalDateTime now() {
        return LocalDateTime.now(clock);
    }

    /** 当日已用；跨天或未计数时返回 0。 */
    public int todayUsed(CrawlerSiteAccount account) {
        if (account == null || !today().equals(account.getDailyUsageDate())) {
            return 0;
        }
        return Math.max(0, account.getDailyUsedChapters() == null ? 0 : account.getDailyUsedChapters());
    }

    /** 当日剩余；不限账户返回 null。 */
    public Integer todayRemaining(CrawlerSiteAccount account) {
        Integer limit = account == null ? null : account.getDailyChapterLimit();
        if (limit == null || limit <= 0) {
            return null;
        }
        return Math.max(0, limit - todayUsed(account));
    }

    public boolean isExhausted(CrawlerSiteAccount account) {
        Integer remaining = todayRemaining(account);
        return remaining != null && remaining <= 0;
    }

    /**
     * 预留 1 次章节正文额度。
     * 上限判断与 +1 在同一条条件 UPDATE 里完成，多任务/多实例并发不会超发；
     * 不限账户直接放行且不计数。
     */
    @Transactional
    public Reservation reserve(Long accountId) {
        CrawlerSiteAccount account = accountRepository.findById(accountId)
                .orElseThrow(() -> new BusinessException("站点账户不存在: " + accountId));
        LocalDate date = today();
        Integer limit = account.getDailyChapterLimit();
        if (limit == null || limit <= 0) {
            return new Reservation(true, accountId, date, 0, null, null);
        }
        int updated = accountRepository.reserveDailyUsageWithinLimit(accountId, date, limit, now());
        CrawlerSiteAccount fresh = accountRepository.findById(accountId).orElse(account);
        int used = todayUsed(fresh);
        Integer remaining = Math.max(0, limit - used);
        return new Reservation(updated > 0, accountId, date, used, limit, remaining);
    }

    /** 退回 1 次（失败/未拿到正文时调用），不会减到负数。 */
    @Transactional
    public void release(Long accountId) {
        if (accountId == null) {
            return;
        }
        accountRepository.releaseDailyUsage(accountId, today(), now());
    }

    /** 人工「重置今日用量」。 */
    @Transactional
    public void resetToday(Long accountId) {
        CrawlerSiteAccount account = accountRepository.findById(accountId)
                .orElseThrow(() -> new BusinessException("站点账户不存在: " + accountId));
        account.setDailyUsedChapters(0);
        account.setDailyUsageDate(today());
        accountRepository.save(account);
    }

    public record Reservation(boolean allowed, Long accountId, LocalDate usageDate,
                              int used, Integer limit, Integer remaining) {
        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("allowed", allowed);
            map.put("accountId", accountId);
            map.put("usageDate", usageDate == null ? null : usageDate.toString());
            map.put("used", used);
            map.put("limit", limit == null ? 0 : limit);
            map.put("remaining", remaining == null ? -1 : remaining);
            return map;
        }
    }
}
