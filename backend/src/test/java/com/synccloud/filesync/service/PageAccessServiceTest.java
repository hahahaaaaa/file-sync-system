package com.synccloud.filesync.service;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;

import static com.synccloud.filesync.service.PageAccessService.State.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PageAccessServiceTest {
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);

    @Test
    void disabledAndMissingPasswordShouldNeverIssueTokens() {
        assertEquals(DISABLED, new PageAccessService(redis, false, "").status(null, null));
        assertEquals(UNCONFIGURED, new PageAccessService(redis, true, " ").verify("", true, "ip").state());
        verifyNoInteractions(redis);
    }

    @Test
    void repeatedFailuresShouldBeLimited() {
        var service = new PageAccessService(redis, true, "example");
        for (int i = 0; i < 10; i++) assertEquals(INVALID, service.verify("wrong", true, "ip").state());
        assertEquals(THROTTLED, service.verify("example", true, "ip").state());
        verifyNoInteractions(redis);
    }

    @Test
    @SuppressWarnings("unchecked")
    void tokensShouldExpireWithoutRenewalAndBeBoundToPasswordAndScope() {
        for (boolean remember : new boolean[]{true, false}) {
            ValueOperations<String, String> values = mock(ValueOperations.class);
            when(redis.opsForValue()).thenReturn(values);
            var service = new PageAccessService(redis, true, "example");
            var result = service.verify("example", remember, "ip");
            assertEquals(OPEN, result.state());
            var key = ArgumentCaptor.forClass(String.class);
            verify(values).set(key.capture(), eq("1"), eq(Duration.ofDays(remember ? 30 : 1)));
            when(redis.hasKey(key.getValue())).thenReturn(true, false);
            String device = remember ? result.token() : null;
            String tab = remember ? null : result.token();
            assertEquals(LOCKED, service.status(tab, device));
            assertEquals(LOCKED, new PageAccessService(redis, true, "changed").status(device, tab));
            assertEquals(OPEN, service.status(device, tab));
            assertEquals(LOCKED, service.status(device, tab));
            verifyNoMoreInteractions(values);
        }
    }
}
