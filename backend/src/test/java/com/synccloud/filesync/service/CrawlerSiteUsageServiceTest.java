package com.synccloud.filesync.service;

import com.synccloud.filesync.dto.CrawlerUsageReportRequest;
import com.synccloud.filesync.entity.CrawlerSiteAccount;
import com.synccloud.filesync.entity.CrawlerTask;
import com.synccloud.filesync.repository.CrawlerSiteAccountRepository;
import com.synccloud.filesync.repository.CrawlerSiteDomainRepository;
import com.synccloud.filesync.repository.CrawlerSiteTypeConfigRepository;
import com.synccloud.filesync.repository.CrawlerTaskRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 自有每日额度用尽的 usage 语义：不改状态、不计失败、不刷 last_used_at。 */
@ExtendWith(MockitoExtension.class)
class CrawlerSiteUsageServiceTest {
    @Mock
    private CrawlerSiteAccountRepository accountRepository;
    @Mock
    private CrawlerSiteDomainRepository domainRepository;
    @Mock
    private CrawlerSiteTypeConfigRepository typeConfigRepository;
    @Mock
    private CrawlerTaskRepository taskRepository;
    @Mock
    private CrawlerQuotaMeterService quotaMeterService;

    private CrawlerSiteUsageService service() {
        return new CrawlerSiteUsageService(accountRepository, domainRepository, typeConfigRepository,
                taskRepository, quotaMeterService);
    }

    @Test
    void dailyQuotaOutcomeShouldNotCoolDownAccount() {
        CrawlerSiteAccount account = account();
        when(accountRepository.findById(1L)).thenReturn(Optional.of(account));

        service().report(report("DAILY_QUOTA_EXHAUSTED", "今日额度已用尽"));

        assertEquals(CrawlerSiteAccount.Status.ACTIVE, account.getStatus());
        assertEquals(0, account.getFailureCount());
        assertNull(account.getCooldownUntil());
        assertEquals("DAILY_LIMIT", account.getLastErrorCode());
        assertEquals("今日额度已用尽", account.getLastError());
    }

    @Test
    void dailyQuotaOutcomeShouldNotTouchLastUsedAt() {
        CrawlerSiteAccount account = account();
        LocalDateTime before = LocalDateTime.of(2026, 10, 24, 9, 0);
        account.setLastUsedAt(before);
        when(accountRepository.findById(1L)).thenReturn(Optional.of(account));

        service().report(report("DAILY_QUOTA_EXHAUSTED", "今日额度已用尽"));

        ArgumentCaptor<CrawlerSiteAccount> captor = ArgumentCaptor.forClass(CrawlerSiteAccount.class);
        verify(accountRepository).save(captor.capture());
        assertEquals(before, captor.getValue().getLastUsedAt());
        assertNull(captor.getValue().getCooldownUntil());
    }

    @Test
    void quotaExhaustedOutcomeStillCoolsDownAccount() {
        CrawlerSiteAccount account = account();
        when(accountRepository.findById(1L)).thenReturn(Optional.of(account));
        when(typeConfigRepository.findById("uaa")).thenReturn(Optional.empty());

        service().report(report("QUOTA_EXHAUSTED", "UAA 478"));

        assertEquals(CrawlerSiteAccount.Status.COOLING, account.getStatus());
        long minutes = java.time.Duration.between(LocalDateTime.now(), account.getCooldownUntil()).toMinutes();
        org.junit.jupiter.api.Assertions.assertTrue(minutes >= 29 && minutes <= 30,
                "默认配额冷却 30 分钟，实际 " + minutes);
    }

    @Test
    void unknownAccountShouldBeIgnored() {
        when(accountRepository.findById(9L)).thenReturn(Optional.empty());
        CrawlerUsageReportRequest request = report("DAILY_QUOTA_EXHAUSTED", "x");
        request.setAccountId(9L);

        service().report(request);

        verify(accountRepository, never()).save(any());
    }

    private CrawlerSiteAccount account() {
        return CrawlerSiteAccount.builder()
                .id(1L)
                .siteCode("uaa")
                .label("主号")
                .status(CrawlerSiteAccount.Status.ACTIVE)
                .failureCount(0)
                .build();
    }

    private CrawlerUsageReportRequest report(String outcome, String message) {
        CrawlerUsageReportRequest request = new CrawlerUsageReportRequest();
        request.setSiteCode("uaa");
        request.setAccountId(1L);
        request.setOutcome(outcome);
        request.setMessage(message);
        return request;
    }
}
