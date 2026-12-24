package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.entity.CrawlerSiteAccount;
import com.synccloud.filesync.repository.CrawlerSiteAccountRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class UaaAccountScheduleServiceTest {
    @Test
    @SuppressWarnings("unchecked")
    void resolvesOnlyLiveAccountAndOmitsInternalOwner() throws Exception {
        ObjectProvider<StringRedisTemplate> provider = mock(ObjectProvider.class);
        var redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(provider.getIfAvailable()).thenReturn(redis);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.multiGet(anyList())).thenReturn(Arrays.asList(null, "bad", """
                {"accountId":8,"state":"WAITING","tasks":2,"position":1,"owner":"internal"}
                """));
        var repo = mock(CrawlerSiteAccountRepository.class);
        var account = mock(CrawlerSiteAccount.class);
        when(account.getId()).thenReturn(8L);
        when(account.getSiteCode()).thenReturn("uaa");
        when(account.getLabel()).thenReturn("会员");
        when(account.getDailyChapterLimit()).thenReturn(100);
        when(repo.findAllById(List.of(8L))).thenReturn(List.of(account));
        var quota = mock(CrawlerSiteAccountDailyQuotaService.class);
        when(quota.todayRemaining(account)).thenReturn(20);
        var mapper = new ObjectMapper();
        var result = new UaaAccountScheduleService(provider, mapper, repo, quota).list(List.of(1L, 2L, 3L));
        assertEquals(1, result.size());
        assertEquals(new UaaAccountScheduleService.Snapshot("会员", 100, 20, "WAITING", 1, 2), result.get(3L));
        assertFalse(mapper.writeValueAsString(result).contains("owner"));
    }
}
