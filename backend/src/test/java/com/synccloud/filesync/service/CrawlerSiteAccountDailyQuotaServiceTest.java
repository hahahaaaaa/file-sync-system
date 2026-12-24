package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.CrawlerSiteAccount;
import com.synccloud.filesync.repository.CrawlerSiteAccountRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CrawlerSiteAccountDailyQuotaServiceTest {
    @Mock
    private CrawlerSiteAccountRepository repository;

    private CrawlerSiteAccountDailyQuotaService service;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(Instant.parse("2026-10-25T02:00:00Z"), ZoneId.of("Asia/Shanghai"));
        service = new CrawlerSiteAccountDailyQuotaService(repository, clock);
    }

    @Test
    void reserveShouldDenyWhenDailyLimitReached() {
        CrawlerSiteAccount account = CrawlerSiteAccount.builder()
                .id(2L).dailyChapterLimit(10).dailyUsedChapters(10)
                .dailyUsageDate(LocalDate.of(2026, 10, 25)).build();
        when(repository.findById(2L)).thenReturn(Optional.of(account));
        when(repository.reserveDailyUsageWithinLimit(eq(2L), eq(LocalDate.of(2026, 10, 25)), eq(10), any()))
                .thenReturn(0);

        CrawlerSiteAccountDailyQuotaService.Reservation result = service.reserve(2L);

        assertFalse(result.allowed());
        assertEquals(0, result.remaining());
        assertEquals(10, result.used());
    }

    @Test
    void reserveShouldAllowAndReturnRemaining() {
        CrawlerSiteAccount before = CrawlerSiteAccount.builder()
                .id(2L).dailyChapterLimit(10).dailyUsedChapters(3)
                .dailyUsageDate(LocalDate.of(2026, 10, 25)).build();
        CrawlerSiteAccount after = CrawlerSiteAccount.builder()
                .id(2L).dailyChapterLimit(10).dailyUsedChapters(4)
                .dailyUsageDate(LocalDate.of(2026, 10, 25)).build();
        when(repository.findById(2L)).thenReturn(Optional.of(before), Optional.of(after));
        when(repository.reserveDailyUsageWithinLimit(eq(2L), eq(LocalDate.of(2026, 10, 25)), eq(10), any()))
                .thenReturn(1);

        CrawlerSiteAccountDailyQuotaService.Reservation result = service.reserve(2L);

        assertTrue(result.allowed());
        assertEquals(4, result.used());
        assertEquals(6, result.remaining());
    }

    @Test
    void yesterdayUsageShouldBeReportedAsZeroToday() {
        CrawlerSiteAccount account = CrawlerSiteAccount.builder()
                .id(2L).dailyChapterLimit(10).dailyUsedChapters(10)
                .dailyUsageDate(LocalDate.of(2026, 10, 24)).build();

        assertEquals(0, service.todayUsed(account));
        assertEquals(10, service.todayRemaining(account));
        assertFalse(service.isExhausted(account));
    }

    @Test
    void unlimitedAccountShouldBeAllowedWithoutCounting() {
        CrawlerSiteAccount account = CrawlerSiteAccount.builder()
                .id(2L).dailyChapterLimit(null).dailyUsedChapters(999).build();
        when(repository.findById(2L)).thenReturn(Optional.of(account));

        CrawlerSiteAccountDailyQuotaService.Reservation result = service.reserve(2L);

        assertTrue(result.allowed());
        assertNull(result.limit());
        assertNull(result.remaining());
        assertFalse(service.isExhausted(account));
        assertNull(service.todayRemaining(account));
        // 不限账户不落库、不计数：没有触发条件 UPDATE
        org.mockito.Mockito.verify(repository, org.mockito.Mockito.never())
                .reserveDailyUsageWithinLimit(anyLong(), any(), anyInt(), any());
    }

    @Test
    void todayShouldUseConfiguredZone() {
        // 2026-10-25T02:00Z = 10:00 Asia/Shanghai
        assertEquals(LocalDate.of(2026, 10, 25), service.today());
        assertEquals(10, service.now().getHour());
    }
}
