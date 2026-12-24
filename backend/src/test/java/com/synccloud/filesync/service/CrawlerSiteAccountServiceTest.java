package com.synccloud.filesync.service;

import com.synccloud.filesync.dto.CrawlerSiteAccountRequest;
import com.synccloud.filesync.entity.CrawlerSite;
import com.synccloud.filesync.entity.CrawlerSiteAccount;
import com.synccloud.filesync.entity.CrawlerSiteTypeConfig;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.CrawlerSiteAccountRepository;
import com.synccloud.filesync.repository.CrawlerSiteDomainRepository;
import com.synccloud.filesync.repository.CrawlerSiteTypeConfigRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * 账户服务层行为：
 * 列表额度字段、账户池「不再按额度过滤」（需求 3.2）、免费/会员双池拆分（需求 3.1）、
 * 478 待验证标记、0=不限、负数拒绝。
 */
@ExtendWith(MockitoExtension.class)
class CrawlerSiteAccountServiceTest {
    @Mock
    private CrawlerSiteAccountRepository repository;
    @Mock
    private CrawlerSiteService siteService;
    @Mock
    private CrawlerSiteDomainRepository domainRepository;
    @Mock
    private CrawlerSiteTypeConfigRepository typeConfigRepository;
    @Mock
    private CrawlerSecretService secretService;
    @Mock
    private CrawlerSiteAccountDailyQuotaService quotaService;

    private CrawlerSiteAccountService service;

    @BeforeEach
    void setUp() {
        service = new CrawlerSiteAccountService(repository, siteService, domainRepository,
                typeConfigRepository, secretService, quotaService);
    }

    @Test
    void readingCanSelectFreeAccountWithoutChangingCrawlerPool() {
        var free = account(7L);
        free.setMemberChapters(false);
        free.setVipActive(false);
        free.setDailyChapterLimit(10);
        when(siteService.requireActiveSite("uaa")).thenReturn(site());
        when(repository.findBySiteCodeOrderByPriorityAscIdAsc("uaa")).thenReturn(List.of(free));
        when(secretService.decrypt("enc")).thenReturn("secret");
        when(quotaService.todayRemaining(free)).thenReturn(0);
        assertTrue(((List<?>) service.internal("uaa", true).get("accounts")).isEmpty());
        assertTrue(((List<?>) service.internal("uaa", true, 8L).get("accounts")).isEmpty());
        var selected = service.internal("uaa", true, 7L);
        assertEquals(1, ((List<?>) selected.get("freeAccounts")).size());
        assertFalse(free.getMemberChapters());
        free.setStatus(CrawlerSiteAccount.Status.DISABLED);
        assertTrue(((List<?>) service.internal("uaa", true, 7L).get("accounts")).isEmpty());
    }

    @Test
    void listShouldExposeDailyQuotaFields() {
        CrawlerSiteAccount account = account(null);
        account.setDailyChapterLimit(100);
        when(repository.findAllByOrderBySiteCodeAscPriorityAscIdAsc()).thenReturn(List.of(account));
        when(quotaService.todayUsed(account)).thenReturn(37);
        when(quotaService.todayRemaining(account)).thenReturn(63);

        Map<String, Object> view = service.list(null, null, null).get(0);

        assertEquals(100, view.get("dailyChapterLimit"));
        assertEquals(37, view.get("todayUsed"));
        assertEquals(63, view.get("todayRemaining"));
    }

    /**
     * 需求 3.2（2026-12-01）：额度只在取正文时校验，账户池不再按「今日额度用尽」过滤账号。
     * 额度用尽的会员账户仍然在池子里，只是额度字段显示为 0 剩余。
     */
    @Test
    void internalShouldKeepAccountEvenWhenDailyQuotaExhausted() {
        CrawlerSiteAccount account = account(null);
        account.setDailyChapterLimit(10);
        account.setVipActive(true);
        when(siteService.requireActiveSite("uaa")).thenReturn(site());
        when(repository.findBySiteCodeOrderByPriorityAscIdAsc("uaa")).thenReturn(List.of(account));
        when(secretService.decrypt(any())).thenReturn("secret");
        when(quotaService.todayUsed(account)).thenReturn(10);
        when(quotaService.todayRemaining(account)).thenReturn(0);
        when(domainRepository.findBySiteCodeAndPurposeAndEnabledTrueOrderByKindAscPriorityAscIdAsc(any(), any()))
                .thenReturn(List.of());
        when(typeConfigRepository.findById(any())).thenReturn(Optional.empty());

        Map<String, Object> result = service.internal("uaa", true);

        List<?> accounts = (List<?>) result.get("accounts");
        assertEquals(1, accounts.size(), "额度用尽不应把账号从池里剔除");
        Map<?, ?> item = (Map<?, ?>) accounts.get(0);
        assertEquals(0, item.get("todayRemaining"));
        assertTrue(((List<?>) result.get("unavailable")).isEmpty());
        // 额度用尽的会员账户仍然进会员账户池，由 worker 在取正文时才知道被限流
        assertEquals(1, ((List<?>) result.get("memberAccounts")).size());
    }

    /**
     * 需求 3.1：单一任务同时拿免费账户池与会员账户池，
     * 账户是否会员按 UAA user/info 的 isVip（vipActive）自动判定，不再看任务上的会员采集开关。
     */
    @Test
    void internalShouldSplitFreeAndMemberAccountsByVipState() {
        CrawlerSiteAccount free = account(null);
        free.setLabel("免费号");
        free.setVipActive(false);
        CrawlerSiteAccount member = account(null);
        member.setLabel("会员号");
        member.setVipActive(true);
        when(siteService.requireActiveSite("uaa")).thenReturn(site());
        when(repository.findBySiteCodeOrderByPriorityAscIdAsc("uaa")).thenReturn(List.of(free, member));
        when(secretService.decrypt(any())).thenReturn("secret");
        when(quotaService.todayUsed(any())).thenReturn(0);
        when(quotaService.todayRemaining(any())).thenReturn(null);
        when(domainRepository.findBySiteCodeAndPurposeAndEnabledTrueOrderByKindAscPriorityAscIdAsc(any(), any()))
                .thenReturn(List.of());
        when(typeConfigRepository.findById(any())).thenReturn(Optional.empty());

        Map<String, Object> result = service.internal("uaa", true);

        assertEquals(2, ((List<?>) result.get("accounts")).size());
        List<?> freeAccounts = (List<?>) result.get("freeAccounts");
        List<?> memberAccounts = (List<?>) result.get("memberAccounts");
        assertEquals(1, freeAccounts.size());
        assertEquals(1, memberAccounts.size());
        assertEquals("免费号", ((Map<?, ?>) freeAccounts.get(0)).get("label"));
        assertEquals("会员号", ((Map<?, ?>) memberAccounts.get(0)).get("label"));
        assertFalse(Boolean.TRUE.equals(((Map<?, ?>) freeAccounts.get(0)).get("member")));
        assertTrue(Boolean.TRUE.equals(((Map<?, ?>) memberAccounts.get(0)).get("member")));
    }

    /** 待提交图形验证码（478）的账户要带 captchaRequired 标记，worker 据此先跳过它。 */
    @Test
    void internalShouldExposeCaptchaRequiredFlag() {
        CrawlerSiteAccount account = account(null);
        account.setVipActive(true);
        account.setCaptchaRequired(true);
        when(siteService.requireActiveSite("uaa")).thenReturn(site());
        when(repository.findBySiteCodeOrderByPriorityAscIdAsc("uaa")).thenReturn(List.of(account));
        when(secretService.decrypt(any())).thenReturn("secret");
        when(quotaService.todayUsed(account)).thenReturn(0);
        when(quotaService.todayRemaining(account)).thenReturn(null);
        when(domainRepository.findBySiteCodeAndPurposeAndEnabledTrueOrderByKindAscPriorityAscIdAsc(any(), any()))
                .thenReturn(List.of());
        when(typeConfigRepository.findById(any())).thenReturn(Optional.empty());

        Map<String, Object> result = service.internal("uaa", true);

        Map<?, ?> item = (Map<?, ?>) ((List<?>) result.get("accounts")).get(0);
        assertTrue(Boolean.TRUE.equals(item.get("captchaRequired")));
    }

    /** 未查询过会员信息的账户，按 vip_expire_at 是否未过期兜底判定是否会员。 */
    @Test
    void isMemberAccountShouldFallBackToVipExpireAt() {
        CrawlerSiteAccount account = account(1L);
        account.setVipActive(null);
        account.setVipExpireAt(java.time.LocalDateTime.now().plusDays(3));
        assertTrue(CrawlerSiteAccountService.isMemberAccount(account));

        account.setVipExpireAt(java.time.LocalDateTime.now().minusDays(1));
        assertFalse(CrawlerSiteAccountService.isMemberAccount(account));
    }

    @Test
    void internalShouldKeepAccountWhenQuotaAvailable() {
        CrawlerSiteAccount account = account(null);
        account.setDailyChapterLimit(10);
        when(siteService.requireActiveSite("uaa")).thenReturn(site());
        when(repository.findBySiteCodeOrderByPriorityAscIdAsc("uaa")).thenReturn(List.of(account));
        when(secretService.decrypt(any())).thenReturn("secret");
        when(quotaService.todayUsed(account)).thenReturn(3);
        when(quotaService.todayRemaining(account)).thenReturn(7);
        when(domainRepository.findBySiteCodeAndPurposeAndEnabledTrueOrderByKindAscPriorityAscIdAsc(any(), any()))
                .thenReturn(List.of());
        when(typeConfigRepository.findById(any())).thenReturn(Optional.empty());

        Map<String, Object> result = service.internal("uaa", true);

        List<?> accounts = (List<?>) result.get("accounts");
        assertEquals(1, accounts.size());
        Map<?, ?> item = (Map<?, ?>) accounts.get(0);
        assertEquals(10, item.get("dailyChapterLimit"));
        assertEquals(7, item.get("todayRemaining"));
    }

    @Test
    void updateShouldTreatZeroAsUnlimited() {
        CrawlerSiteAccount account = account(2L);
        when(repository.findById(2L)).thenReturn(Optional.of(account));
        when(repository.save(account)).thenReturn(account);
        when(quotaService.todayUsed(account)).thenReturn(0);
        when(quotaService.todayRemaining(account)).thenReturn(null);

        service.update(2L, request(0));

        assertNull(account.getDailyChapterLimit());
    }

    @Test
    void updateShouldRejectNegativeDailyLimit() {
        CrawlerSiteAccount account = account(2L);
        when(repository.findById(2L)).thenReturn(Optional.of(account));

        assertThrows(BusinessException.class, () -> service.update(2L, request(-1)));
    }

    private CrawlerSite site() {
        CrawlerSite site = new CrawlerSite();
        site.setCode("uaa");
        site.setAdapter("uaa");
        return site;
    }

    private CrawlerSiteAccount account(Long id) {
        return CrawlerSiteAccount.builder()
                .id(id)
                .siteCode("uaa")
                .label("主号")
                .loginName("login")
                .encryptedPassword("enc")
                .memberChapters(true)
                .priority(100)
                .status(CrawlerSiteAccount.Status.ACTIVE)
                .failureCount(0)
                .dailyUsedChapters(0)
                .build();
    }

    private CrawlerSiteAccountRequest request(Integer dailyChapterLimit) {
        CrawlerSiteAccountRequest request = new CrawlerSiteAccountRequest();
        request.setSiteCode("uaa");
        request.setLabel("主号");
        request.setLoginName("login");
        request.setDailyChapterLimit(dailyChapterLimit);
        return request;
    }
}
