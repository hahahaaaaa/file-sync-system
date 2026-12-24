package com.synccloud.filesync.scheduler;

import com.synccloud.filesync.entity.CrawlerTask;
import com.synccloud.filesync.repository.CrawlerSiteAccountRepository;
import com.synccloud.filesync.repository.CrawlerQuotaUsageLogRepository;
import com.synccloud.filesync.repository.CrawlerTaskRepository;
import com.synccloud.filesync.service.CrawlerTaskService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

/**
 * 每日章节额度用尽的采集任务次日自动恢复（见 md/UAA单账户每日抓取额度方案.md §7.6）。
 * 只恢复 pauseReason 精确等于 DAILY_QUOTA_EXHAUSTED 的任务；人工暂停、验证暂停等都不动。
 *
 * <p>2026-11-29 修复一：原实现只有一条 {@code 0 5 0 * * ?} 的 cron，而 {@code @Scheduled}
 * 默认单线程串行，任一前置定时任务卡住（断网探测、追更检查等）就会让这次触发整体顺延
 * —— 线上出现过 00:05 的重置拖到 08:23 才执行，期间所有额度暂停任务都没恢复。</p>
 *
 * <p>2026-11-29 修复二：补跑巡检不能只看「进程内是否重置过」。第一版用内存字段做标记，
 * 后端一重启该标记就为空，导致 10:31 重启后把当天已经用掉的额度（78 / 351 / 651）全部清零。
 * 现在改为从数据库推导「今天的额度是否已经被用掉」，只有确属跨天残留才清零。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CrawlerQuotaResetScheduler {
    private final CrawlerTaskRepository taskRepository;
    private final CrawlerTaskService taskService;
    private final CrawlerSiteAccountRepository accountRepository;
    private final CrawlerQuotaUsageLogRepository usageLogRepository;

    @Value("${crawler.quota.zone:Asia/Shanghai}")
    private String quotaZone = "Asia/Shanghai";

    /** 定时触发点：每天 00:05（Asia/Shanghai）。 */
    @Scheduled(cron = "0 5 0 * * ?", zone = "${crawler.quota.zone:Asia/Shanghai}")
    public void resumeDailyQuotaPausedTasks() {
        runDailyReset("定时");
    }

    /**
     * 兜底巡检：每 10 分钟检查一次，发现「今天还有跨天残留的用量」就补跑一次。
     * 覆盖「cron 被阻塞/断网/重启导致 00:05 没跑到」的所有情况。
     *
     * <p>是否该重置完全由数据库状态决定（不依赖进程内存），因此重启后不会误把当天
     * 已经产生的用量清零：只要今天的流水里已经有扣额记录，就说明今天的额度已经在用，
     * 不再做清零。</p>
     */
    @Scheduled(fixedDelay = 600_000L, initialDelay = 60_000L)
    public void ensureDailyReset() {
        LocalDate today = today();
        if (!hasStaleUsage(today)) {
            return;
        }
        log.info("每日额度重置巡检：发现跨天残留用量，补跑一次（today={}）", today);
        runDailyReset("巡检补跑");
    }

    /**
     * 幂等的每日重置：把「上一天及更早」的用量归零并清除 DAILY_LIMIT 错误码，
     * 然后恢复因额度暂停的任务。
     *
     * <p>只处理 {@code dailyUsageDate} 早于今天的账户，**今天已经用掉的额度一律不动**，
     * 因此重复调用、重启后调用都不会丢失当天用量。</p>
     *
     * @param trigger 触发来源，仅用于日志
     */
    synchronized void runDailyReset(String trigger) {
        LocalDate today = today();

        int resetAccounts = 0;
        for (com.synccloud.filesync.entity.CrawlerSiteAccount account : accountRepository.findAll()) {
            if (!isStaleUsage(account, today)) {
                continue;
            }
            boolean changed = false;
            if (account.getDailyUsedChapters() != null && account.getDailyUsedChapters() > 0) {
                account.setDailyUsedChapters(0);
                changed = true;
            }
            if ("DAILY_LIMIT".equals(account.getLastErrorCode())) {
                account.setLastErrorCode(null);
                account.setLastError(null);
                if (account.getStatus() == com.synccloud.filesync.entity.CrawlerSiteAccount.Status.COOLING) {
                    account.setStatus(com.synccloud.filesync.entity.CrawlerSiteAccount.Status.ACTIVE);
                    account.setCooldownUntil(null);
                }
                changed = true;
            }
            // 日期推进到今天，否则下一轮巡检仍会把它当成跨天残留
            account.setDailyUsageDate(today);
            changed = true;
            if (changed) {
                accountRepository.save(account);
                resetAccounts++;
            }
        }
        if (resetAccounts > 0) {
            log.info("每日额度已重置（{}）：清理账户 {} 个", trigger, resetAccounts);
        }

        List<CrawlerTask> tasks = taskRepository.findByStatusAndPauseReason(
                CrawlerTask.Status.PAUSED, CrawlerTaskService.PAUSE_REASON_DAILY_QUOTA);
        for (CrawlerTask task : tasks) {
            try {
                taskService.resume(task.getId());
                log.info("每日额度已重置（{}），已恢复采集任务 taskId={}", trigger, task.getId());
            } catch (Exception e) {
                log.warn("恢复每日额度暂停任务失败 taskId={}: {}", trigger, task.getId(), e.getMessage());
            }
        }
    }

    /**
     * 今天是否还存在「跨天残留」需要清理的账户。
     * 只要有一个账户的用量日期早于今天，就值得补跑一次。
     */
    boolean hasStaleUsage(LocalDate today) {
        for (com.synccloud.filesync.entity.CrawlerSiteAccount account : accountRepository.findAll()) {
            if (isStaleUsage(account, today)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 判断某账户的「今日已用」是否属于跨天残留（应当清零）。
     *
     * <p>判定顺序：</p>
     * <ol>
     *   <li>用量日期为今天 → 不是残留（今天的额度已经算过了，绝不能清）；</li>
     *   <li>用量日期早于今天 → 是残留；</li>
     *   <li>用量日期为空但今天已有扣额流水 → 不是残留（说明已经在用今天的额度）；</li>
     *   <li>用量日期为空且今天没有流水但有历史用量 → 按残留处理。</li>
     * </ol>
     */
    boolean isStaleUsage(com.synccloud.filesync.entity.CrawlerSiteAccount account, LocalDate today) {
        LocalDate usageDate = account.getDailyUsageDate();
        if (usageDate != null) {
            return usageDate.isBefore(today);
        }
        Integer used = account.getDailyUsedChapters();
        if (used == null || used <= 0) {
            return false;
        }
        // 日期为空：用今天的流水判断这笔用量是不是今天的
        return !hasUsageToday(account.getId(), today);
    }

    boolean hasUsageToday(Long accountId, LocalDate today) {
        if (accountId == null) {
            return false;
        }
        try {
            LocalDateTime start = today.atStartOfDay();
            return usageLogRepository.countByAccountIdAndOccurredAtGreaterThanEqual(accountId, start) > 0;
        } catch (Exception e) {
            // 查询失败时保守处理：当作「今天在用」，不清理，避免误删当天额度
            log.warn("查询今日额度流水失败 accountId={}: {}", accountId, e.getMessage());
            return true;
        }
    }

    private LocalDate today() {
        return LocalDate.now(ZoneId.of(quotaZone));
    }
}
