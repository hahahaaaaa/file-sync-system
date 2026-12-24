package com.synccloud.filesync.scheduler;

import com.synccloud.filesync.entity.CrawlerSiteAccount;
import com.synccloud.filesync.entity.CrawlerTask;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.CrawlerQuotaUsageLogRepository;
import com.synccloud.filesync.repository.CrawlerSiteAccountRepository;
import com.synccloud.filesync.repository.CrawlerTaskRepository;
import com.synccloud.filesync.service.CrawlerTaskService;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CrawlerQuotaResetSchedulerTest {
    private static final LocalDate TODAY = LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"));

    @Mock
    private CrawlerTaskRepository taskRepository;
    @Mock
    private CrawlerTaskService taskService;
    @Mock
    private CrawlerSiteAccountRepository accountRepository;
    @Mock
    private CrawlerQuotaUsageLogRepository usageLogRepository;
    @InjectMocks
    private CrawlerQuotaResetScheduler scheduler;

    @Test
    void shouldResumeOnlyDailyQuotaPausedTasks() {
        when(accountRepository.findAll()).thenReturn(List.of());
        when(taskRepository.findByStatusAndPauseReason(
                CrawlerTask.Status.PAUSED, CrawlerTaskService.PAUSE_REASON_DAILY_QUOTA))
                .thenReturn(List.of(task(7L)));

        scheduler.resumeDailyQuotaPausedTasks();

        verify(taskService).resume(7L);
    }

    @Test
    void shouldContinueWhenOneResumeFails() {
        when(accountRepository.findAll()).thenReturn(List.of());
        when(taskRepository.findByStatusAndPauseReason(
                CrawlerTask.Status.PAUSED, CrawlerTaskService.PAUSE_REASON_DAILY_QUOTA))
                .thenReturn(List.of(task(7L), task(8L)));
        doThrow(new BusinessException("任务不是暂停状态")).when(taskService).resume(7L);

        scheduler.resumeDailyQuotaPausedTasks();

        verify(taskService).resume(7L);
        verify(taskService).resume(8L);
    }

    /**
     * 2026-11-29 事故回归：跨天残留（用量日期是昨天）必须清零。
     */
    @Test
    void staleUsageFromYesterdayShouldBeReset() {
        CrawlerSiteAccount account = account(5L, 78, "DAILY_LIMIT", TODAY.minusDays(1));
        when(accountRepository.findAll()).thenReturn(List.of(account));
        when(taskRepository.findByStatusAndPauseReason(
                CrawlerTask.Status.PAUSED, CrawlerTaskService.PAUSE_REASON_DAILY_QUOTA))
                .thenReturn(List.of(task(26L)));

        scheduler.ensureDailyReset();

        verify(accountRepository).save(account);
        verify(taskService).resume(26L);
        Assertions.assertEquals(0, account.getDailyUsedChapters());
        Assertions.assertNull(account.getLastErrorCode());
        Assertions.assertEquals(TODAY, account.getDailyUsageDate());
    }

    /**
     * 2026-11-29 事故回归（核心）：当天已经用掉的额度，重启后巡检**绝不能**清零。
     */
    @Test
    void todayUsageMustNotBeResetAfterRestart() {
        CrawlerSiteAccount account = account(5L, 78, null, TODAY);
        when(accountRepository.findAll()).thenReturn(List.of(account));

        scheduler.ensureDailyReset();

        verify(accountRepository, never()).save(any());
        verify(taskService, never()).resume(anyLong());
        Assertions.assertEquals(78, account.getDailyUsedChapters());
    }

    /** 定时任务在 00:05 先跑过（今天日期），巡检不能再清一遍。 */
    @Test
    void patrolShouldNotResetTwiceWithinSameDay() {
        CrawlerSiteAccount account = account(7L, 351, "DAILY_LIMIT", TODAY);
        when(accountRepository.findAll()).thenReturn(List.of(account));

        scheduler.resumeDailyQuotaPausedTasks();
        scheduler.ensureDailyReset();

        verify(accountRepository, never()).save(any());
        Assertions.assertEquals(351, account.getDailyUsedChapters());
    }

    /** 用量日期为空但今天已有扣额流水：视作“今天在用”，不清零。 */
    @Test
    void nullUsageDateWithTodayUsageShouldNotBeReset() {
        CrawlerSiteAccount account = account(8L, 651, "DAILY_LIMIT", null);
        when(accountRepository.findAll()).thenReturn(List.of(account));
        when(usageLogRepository.countByAccountIdAndOccurredAtGreaterThanEqual(eq(8L), any(LocalDateTime.class)))
                .thenReturn(3L);

        scheduler.ensureDailyReset();

        verify(accountRepository, never()).save(any());
        Assertions.assertEquals(651, account.getDailyUsedChapters());
    }

    /** 用量日期为空、今天也没有流水：按跨天残留处理。 */
    @Test
    void nullUsageDateWithoutTodayUsageShouldBeReset() {
        CrawlerSiteAccount account = account(8L, 20, null, null);
        when(accountRepository.findAll()).thenReturn(List.of(account));
        when(usageLogRepository.countByAccountIdAndOccurredAtGreaterThanEqual(eq(8L), any(LocalDateTime.class)))
                .thenReturn(0L);
        when(taskRepository.findByStatusAndPauseReason(
                CrawlerTask.Status.PAUSED, CrawlerTaskService.PAUSE_REASON_DAILY_QUOTA))
                .thenReturn(List.of());

        scheduler.ensureDailyReset();

        verify(accountRepository).save(account);
        Assertions.assertEquals(0, account.getDailyUsedChapters());
    }

    /** 流水查询失败时保守处理：不清零，避免误删当天额度。 */
    @Test
    void usageLookupFailureShouldNotResetTodayQuota() {
        CrawlerSiteAccount account = account(8L, 100, null, null);
        when(accountRepository.findAll()).thenReturn(List.of(account));
        when(usageLogRepository.countByAccountIdAndOccurredAtGreaterThanEqual(eq(8L), any(LocalDateTime.class)))
                .thenThrow(new RuntimeException("db down"));

        scheduler.ensureDailyReset();

        verify(accountRepository, never()).save(any());
        Assertions.assertEquals(100, account.getDailyUsedChapters());
    }

    /** 同一天多次巡检最多只恢复一次任务。 */
    @Test
    void resumeShouldHappenOnlyOncePerPatrol() {
        CrawlerSiteAccount account = account(5L, 10, null, TODAY.minusDays(1));
        // 第一次巡检把日期推进到今天，第二次就不再有残留
        when(accountRepository.findAll()).thenReturn(List.of(account));
        when(taskRepository.findByStatusAndPauseReason(
                CrawlerTask.Status.PAUSED, CrawlerTaskService.PAUSE_REASON_DAILY_QUOTA))
                .thenReturn(List.of(task(26L)));

        scheduler.ensureDailyReset();
        scheduler.ensureDailyReset();

        verify(taskService, times(1)).resume(26L);
    }

    private CrawlerTask task(Long id) {
        CrawlerTask task = new CrawlerTask();
        task.setId(id);
        return task;
    }

    private CrawlerSiteAccount account(Long id, int used, String errorCode, LocalDate usageDate) {
        CrawlerSiteAccount account = new CrawlerSiteAccount();
        account.setId(id);
        account.setSiteCode("uaa");
        account.setLabel("小号" + id);
        account.setDailyChapterLimit(650);
        account.setDailyUsedChapters(used);
        account.setDailyUsageDate(usageDate);
        account.setLastErrorCode(errorCode);
        account.setLastError(errorCode == null ? null : "UAA account daily chapter quota exhausted");
        account.setStatus(CrawlerSiteAccount.Status.ACTIVE);
        return account;
    }
}
