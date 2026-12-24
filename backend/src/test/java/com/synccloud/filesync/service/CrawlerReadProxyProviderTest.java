package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.CrawlerProxy;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.CrawlerProxyRepository;
import com.synccloud.filesync.repository.CrawlerSiteRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/**
 * 在线阅读代理下发（§A7.5）：场景 K（书源 rule）、L（UAA 在线阅读）。
 * 在线阅读没有任务，走「站点代理 > 兼容站点范围 > 直连」。
 */
@ExtendWith(MockitoExtension.class)
class CrawlerReadProxyProviderTest {
    @Mock
    private CrawlerProxyRepository proxyRepository;
    @Mock
    private CrawlerSiteRepository siteRepository;

    private CrawlerProxyResolver resolver;
    private CrawlerReadProxyProvider provider;

    @BeforeEach
    void setUp() {
        resolver = new CrawlerProxyResolver(proxyRepository, siteRepository, new CrawlerSecretService(""));
        provider = new CrawlerReadProxyProvider(resolver);
    }

    private CrawlerProxy proxy(long id, String host, String scope) {
        return CrawlerProxy.builder()
                .id(id)
                .name("p" + id)
                .type(CrawlerProxy.ProxyType.HTTP)
                .host(host)
                .port(10808)
                .siteScope(scope)
                .enabled(true)
                .build();
    }

    @Test
    void uaaOnlineReadingShouldUseUaaSiteProxy() {
        // L 场景：uaa 站点代理 B 生效，即使环境里曾有 CRAWLER_UAA_PROXY 也不参与
        when(siteRepository.findByCodeAndDeletedAtIsNull("uaa"))
                .thenReturn(Optional.of(com.synccloud.filesync.entity.CrawlerSite.builder()
                        .code("uaa").proxyId(2L).build()));
        when(proxyRepository.findById(2L)).thenReturn(Optional.of(proxy(2L, "uaa-proxy", "uaa")));

        CrawlerReadProxyProvider.ReadProxy resolved = provider.resolve(CrawlerReadProxyProvider.UAA_SITE);

        assertEquals("http://uaa-proxy:10808", resolved.server());
        assertEquals("SITE", resolved.source());
        assertEquals("HTTP uaa-proxy:10808", resolved.summary());
    }

    @Test
    void ruleSiteShouldUseRuleSiteProxy() {
        // K 场景：书源引擎伪站点 rule 的站点代理生效
        when(siteRepository.findByCodeAndDeletedAtIsNull("rule"))
                .thenReturn(Optional.of(com.synccloud.filesync.entity.CrawlerSite.builder()
                        .code("rule").proxyId(5L).build()));
        when(proxyRepository.findById(5L)).thenReturn(Optional.of(proxy(5L, "rule-proxy", "rule")));

        Map<String, Object> fields = provider.requestFields(CrawlerReadProxyProvider.RULE_SITE);

        assertEquals("http://rule-proxy:10808", fields.get("proxy"));
        assertEquals("SITE", fields.get("proxySource"));
        assertEquals("HTTP rule-proxy:10808", fields.get("proxySummary"));
    }

    @Test
    void onlineReadingShouldBeDirectWhenSiteHasNoProxy() {
        // 只认「站点设置 → 站点代理」：站点没配代理就是直连，不看 crawler_proxy.site_scope。
        when(siteRepository.findByCodeAndDeletedAtIsNull("uaa"))
                .thenReturn(Optional.of(com.synccloud.filesync.entity.CrawlerSite.builder()
                        .code("uaa").build()));

        assertNull(provider.resolve("uaa"));

        Map<String, Object> fields = provider.requestFields("rule");
        assertFalse(fields.containsKey("proxy"), "没有代理时不应下发 proxy 字段");
        assertEquals("DIRECT", fields.get("proxySource"));
        assertNull(provider.resolve("rule"));
    }

    @Test
    void disabledSiteProxyShouldBeDirect() {
        when(siteRepository.findByCodeAndDeletedAtIsNull("uaa"))
                .thenReturn(Optional.of(com.synccloud.filesync.entity.CrawlerSite.builder()
                        .code("uaa").proxyId(7L).build()));
        when(proxyRepository.findById(7L)).thenReturn(Optional.of(CrawlerProxy.builder()
                .id(7L).name("off").type(CrawlerProxy.ProxyType.HTTP)
                .host("off").port(10808).siteScope("all").enabled(false).build()));

        assertNull(provider.resolve("uaa"), "站点代理被停用时应直连，而不是抛错或换一个代理");
    }

    @Test
    void resolverShouldStillRejectSelectedProxyForTasks() {
        assertTrue(org.junit.jupiter.api.Assertions.assertThrows(BusinessException.class,
                () -> resolver.resolveForCreate(null, com.synccloud.filesync.entity.CrawlerTask.ProxyMode.SELECTED, null))
                .getMessage().contains("代理"));
    }
}
