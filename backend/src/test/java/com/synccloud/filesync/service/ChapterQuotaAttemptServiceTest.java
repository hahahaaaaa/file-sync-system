package com.synccloud.filesync.service;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ChapterQuotaAttemptServiceTest {
    @Test
    void retriesAndLateRefundsDoNotChangeAnotherReservation() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:attempts;MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", "");
        var db = new JdbcTemplate(source);
        db.execute("create table crawler_site_account(id bigint primary key)");
        db.update("insert into crawler_site_account values(7)");
        new ResourceDatabasePopulator(new ClassPathResource(
                "db/migration/postgres/V49__uaa_chapter_attempt.sql")).execute(source);
        var quota = mock(CrawlerSiteAccountDailyQuotaService.class);
        var service = new ChapterQuotaAttemptService(db, quota);
        var day = LocalDate.of(2026, 12, 20);
        when(quota.today()).thenReturn(day);
        when(quota.reserve(7L)).thenReturn(
                new CrawlerSiteAccountDailyQuotaService.Reservation(true, 7L, day, 1, 3, 2));
        var first = service.reserve(7, 12L, "first");
        assertEquals(first, service.reserve(7, 12L, "first"));
        verify(quota).reserve(7L);
        service.release(7, "first");
        service.release(7, "first");
        assertFalse(service.reserve(7, 12L, "first").allowed());
        assertTrue(service.reserve(7, 12L, "second").allowed());
        when(quota.today()).thenReturn(day.plusDays(1));
        service.release(7, "second");
        verify(quota).release(7L);
        verify(quota, times(2)).reserve(7L);
    }
}
