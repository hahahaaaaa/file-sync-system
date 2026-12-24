package com.synccloud.filesync.service;

import com.synccloud.filesync.client.UaaReadWorkerClient;
import com.synccloud.filesync.entity.CrawlerSite;
import com.synccloud.filesync.entity.CrawlerSiteAccount;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.CrawlerSiteAccountRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 账号运维：478 待人工处理（需求 3.1 注，2026-12-02 改为人工）与改密（需求 3.3）。
 * <p>
 * 478 的核心口径：系统不自动取图/提交验证码，只「停止调度 + 展示凭据 + 人工恢复」。
 */
@ExtendWith(MockitoExtension.class)
class UaaAccountOpsServiceTest {
    @Mock
    private CrawlerSiteAccountRepository accountRepository;
    @Mock
    private CrawlerSiteAccountService accountService;
    @Mock
    private CrawlerSecretService secretService;
    @Mock
    private UaaReadWorkerClient workerClient;

    @InjectMocks
    private UaaAccountOpsService service;

    private CrawlerSiteAccount account() {
        return CrawlerSiteAccount.builder()
                .id(5L)
                .siteCode("uaa")
                .label("主号")
                .loginName("a@b.com")
                .encryptedPassword("enc")
                .status(CrawlerSiteAccount.Status.ACTIVE)
                .captchaRequired(Boolean.TRUE)
                .captchaRequiredAt(LocalDateTime.now().minusMinutes(5))
                .build();
    }

    private void stubUaaSite(CrawlerSiteAccount account) {
        when(accountService.require(5L)).thenReturn(account);
        when(accountService.requireSite("uaa"))
                .thenReturn(CrawlerSite.builder().code("uaa").adapter("uaa").build());
    }

    /** 待人工处理时应能拿到账号 + 密码明文，供人手动登录 UAA 提交验证码。 */
    @Test
    void loginCredentialShouldExposePasswordWhenPendingManualCaptcha() {
        stubUaaSite(account());
        when(secretService.decrypt("enc")).thenReturn("PlainPass!2026");

        Map<String, Object> result = service.loginCredential(5L);

        assertEquals("a@b.com", result.get("loginName"));
        assertEquals("PlainPass!2026", result.get("password"));
        assertEquals(true, result.get("captchaRequired"));
        assertNotNull(result.get("note"));
    }

    /** 不在待处理状态时绝不返回密码，避免密码被随手查看。 */
    @Test
    void loginCredentialShouldHidePasswordWhenNotPending() {
        CrawlerSiteAccount account = account();
        account.setCaptchaRequired(Boolean.FALSE);
        stubUaaSite(account);

        Map<String, Object> result = service.loginCredential(5L);

        assertEquals("a@b.com", result.get("loginName"));
        assertNull(result.get("password"));
        assertEquals(false, result.get("captchaRequired"));
    }

    /** 人工处理完点「恢复调度」：清标记、解除冷却，账户重新参与采集。 */
    @Test
    void resumeShouldClearPendingFlagAndCooling() {
        CrawlerSiteAccount account = account();
        account.setStatus(CrawlerSiteAccount.Status.COOLING);
        account.setFailureCount(3);
        stubUaaSite(account);
        when(accountRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        Map<String, Object> result = service.resume(5L);

        assertFalse(Boolean.TRUE.equals(account.getCaptchaRequired()));
        assertNull(account.getCaptchaRequiredAt());
        assertNotNull(account.getCaptchaVerifiedAt());
        assertEquals(CrawlerSiteAccount.Status.ACTIVE, account.getStatus());
        assertEquals(0, account.getFailureCount());
        assertEquals(false, result.get("captchaRequired"));
        // UAA 仍可能返回 478：文案要说明会再次进入待处理，不能承诺「已彻底解决」
        assertTrue(String.valueOf(result.get("note")).contains("478"));
    }

    @Test
    void changePasswordShouldPersistNewPassword() {
        CrawlerSiteAccount account = account();
        stubUaaSite(account);
        when(workerClient.changePassword(5L, "old-pass", "NewPass!2026")).thenReturn(Map.of("ok", true));
        when(secretService.encrypt("NewPass!2026")).thenReturn("new-enc");
        when(accountRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        service.changePassword(5L, "old-pass", "NewPass!2026");

        assertEquals("new-enc", account.getEncryptedPassword());
        assertEquals(CrawlerSiteAccount.Status.ACTIVE, account.getStatus());
    }

    @Test
    void changePasswordShouldFallBackToStoredPasswordWhenOldBlank() {
        CrawlerSiteAccount account = account();
        stubUaaSite(account);
        when(secretService.decrypt("enc")).thenReturn("stored-pass");
        when(workerClient.changePassword(5L, "stored-pass", "NewPass!2026")).thenReturn(Map.of("ok", true));
        when(secretService.encrypt("NewPass!2026")).thenReturn("new-enc");
        when(accountRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        service.changePassword(5L, null, "NewPass!2026");

        verify(workerClient).changePassword(5L, "stored-pass", "NewPass!2026");
    }

    @Test
    void changePasswordShouldEnforceUaaLengthRule() {
        stubUaaSite(account());
        assertThrows(BusinessException.class, () -> service.changePassword(5L, "old", "12345"));
        assertThrows(BusinessException.class, () -> service.changePassword(5L, "old", "a".repeat(19)));
        assertThrows(BusinessException.class, () -> service.changePassword(5L, "old", ""));
        verify(workerClient, never()).changePassword(anyLong(), any(), any());
    }
}
