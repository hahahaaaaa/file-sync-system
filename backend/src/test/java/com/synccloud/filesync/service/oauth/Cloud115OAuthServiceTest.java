package com.synccloud.filesync.service.oauth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.config.Cloud115Properties;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.OAuthTokenRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ExtendWith(MockitoExtension.class)
class Cloud115OAuthServiceTest {

    @Mock
    private OAuthTokenRepository tokenRepository;
    @Mock
    private OAuthAccountIdHelper accountIdHelper;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private Cloud115OAuthService service;

    @BeforeEach
    void setUp() {
        service = new Cloud115OAuthService(new Cloud115Properties(), tokenRepository, objectMapper, accountIdHelper);
    }

    @Test
    void normalizeAuthCodeShouldExtractCodeFromCallbackUrl() {
        assertEquals("5a9bb3eb8c3aff394884e00403193276",
                Cloud115OAuthService.normalizeAuthCode(
                        "https://open.voltmonkey.com.cn/?code=5a9bb3eb8c3aff394884e00403193276&state=filesync"));
    }

    @Test
    void normalizeAuthCodeShouldExtractCodeFromQueryString() {
        assertEquals("5a9bb3eb8c3aff394884e00403193276",
                Cloud115OAuthService.normalizeAuthCode("code=5a9bb3eb8c3aff394884e00403193276&state=filesync"));
    }

    @Test
    void normalizeAuthCodeShouldTrimWhitespaceAndQuotes() {
        assertEquals("5a9bb3eb8c3aff394884e00403193276",
                Cloud115OAuthService.normalizeAuthCode("  \"5a9bb3eb8c3aff394884e00403193276\" \r\n"));
    }

    @Test
    void normalizeAuthCodeShouldReturnEmptyForNull() {
        assertEquals("", Cloud115OAuthService.normalizeAuthCode(null));
    }

    @Test
    void throwIfTokenErrorShouldExplainExpiredOrUsedCode() throws Exception {
        JsonNode response = objectMapper.readTree(
                "{\"state\":0,\"code\":40140134,\"data\":{},\"message\":\"code验证失败\",\"error\":\"code验证失败\"}");

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.throwIfTokenError(response, "10000000", "https://open.voltmonkey.com.cn"));

        assertTrue(ex.getMessage().contains("40140134"), ex.getMessage());
        assertTrue(ex.getMessage().contains("授权码无效、已过期或已被使用"), ex.getMessage());
        assertTrue(ex.getMessage().contains("redirect_uri=https://open.voltmonkey.com.cn"), ex.getMessage());
    }

    @Test
    void throwIfTokenErrorShouldAcceptNumericSuccessState() throws Exception {
        JsonNode response = objectMapper.readTree(
                "{\"state\":1,\"code\":0,\"data\":{\"access_token\":\"a\",\"refresh_token\":\"r\"}}");

        assertDoesNotThrow(() -> service.throwIfTokenError(response, "10000000", "https://open.voltmonkey.com.cn"));
    }

    @Test
    void throwIfTokenErrorShouldAcceptResponseWithoutStateAndCode() throws Exception {
        JsonNode response = objectMapper.readTree(
                "{\"data\":{\"access_token\":\"a\"}}");

        assertDoesNotThrow(() -> service.throwIfTokenError(response, "10000000", "https://open.voltmonkey.com.cn"));
    }
}
