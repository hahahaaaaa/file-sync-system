package com.synccloud.filesync.service.oauth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.config.Cloud115Properties;
import com.synccloud.filesync.entity.OAuthToken;
import com.synccloud.filesync.repository.OAuthTokenRepository;
import com.synccloud.filesync.storage.StorageProvider;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AccountActivationServiceTest {
    private final OAuthTokenRepository repository = mock(OAuthTokenRepository.class);
    private final Cloud115Properties properties = new Cloud115Properties();
    private final Cloud115OAuthService cloud = new Cloud115OAuthService(properties, repository, new ObjectMapper(), null);
    private final OAuthBaseService base = mock(OAuthBaseService.class);
    private final AccountActivationService service = new AccountActivationService(
            repository, cloud, null, base, null, properties, null);
    private final OAuthToken token = OAuthToken.builder().provider(StorageProvider.CLOUD115)
            .accountId("a").active(true).refreshToken("old").expiresAt(LocalDateTime.now().minusHours(1)).build();

    AccountActivationServiceTest() {
        when(repository.findByAccountId("a")).thenReturn(Optional.of(token));
        when(repository.findAll()).thenReturn(List.of(token));
        when(repository.findAllByProvider(StorageProvider.CLOUD115)).thenReturn(List.of(token));
    }

    @SuppressWarnings("unchecked")
    private HttpClient respond(String body) throws Exception {
        properties.setAuthBaseUrl("https://example.invalid");
        HttpClient client = mock(HttpClient.class);
        ReflectionTestUtils.setField(cloud, "httpClient", client);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn(body);
        when(client.<String>send(any(), any())).thenReturn(response);
        return client;
    }

    @Test
    void rejectedRefreshShouldStayInactiveEvenBeforeLocalExpiry() throws Exception {
        token.setExpiresAt(LocalDateTime.now().plusHours(1));
        HttpClient client = respond("{\"state\":0,\"code\":40140120}");
        assertFalse(cloud.refreshToken(token));
        service.reconcileAllTokens();
        service.autoActivateAllAccounts();
        service.ensureAccountsActivated();
        var result = service.reactivateAccount("a");
        assertEquals(false, result.get("success"));
        assertEquals(true, result.get("requiresReauth"));
        assertFalse(token.isActive());
        verify(client).send(any(), any());
        verifyNoInteractions(base);
    }

    @Test
    void expiredWithoutRefreshTokenShouldRequestAuthorization() {
        token.setRefreshToken(null);
        assertEquals(true, service.reactivateAccount("a").get("requiresReauth"));
        assertFalse(token.isActive());
        assertTrue(token.getRequiresReauth());
    }

    @Test
    void temporaryFailureShouldAllowRetryAndRotateCredentials() throws Exception {
        respond("{\"state\":0,\"code\":500}");
        var failed = service.reactivateAccount("a");
        assertEquals(false, failed.get("success"));
        assertEquals(false, failed.get("requiresReauth"));
        verifyNoInteractions(base);
        respond("""
                {"state":1,"data":{"access_token":"fresh","refresh_token":"new","expires_in":3600}}
                """);
        assertEquals(true, service.reactivateAccount("a").get("success"));
        assertFalse(token.isExpired());
        assertEquals("new", token.getRefreshToken());
        verify(base).setActiveAccount("a");
    }
}
