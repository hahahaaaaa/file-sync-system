package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.CrawlerProxy;
import com.synccloud.filesync.entity.CrawlerSite;
import com.synccloud.filesync.entity.CrawlerTask;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.CrawlerProxyRepository;
import com.synccloud.filesync.repository.CrawlerSiteRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.when;

/**
 * 代理优先级：任务代理 &gt; 站点代理 &gt; 直连（§A4.2）。
 * 站点没配代理时不再回退到 crawler_proxy.site_scope 的"兼容站点范围代理"。
 */
@ExtendWith(MockitoExtension.class)
class CrawlerProxyResolverTest {
    @Mock
    private CrawlerProxyRepository proxyRepository;
    @Mock
    private CrawlerSiteRepository siteRepository;

    private CrawlerProxyResolver resolver;

    @BeforeEach
    void setUp() {
        resolver = new CrawlerProxyResolver(proxyRepository, siteRepository, new CrawlerSecretService(""));
    }

    private CrawlerProxy proxy(long id, String name, String host, int port, String scope, boolean enabled) {
        return CrawlerProxy.builder()
                .id(id)
                .name(name)
                .type(CrawlerProxy.ProxyType.HTTP)
                .host(host)
                .port(port)
                .siteScope(scope)
                .enabled(enabled)
                .build();
    }

    @Test
    void resolveForCreateShouldReturnSelectedProxyUrl() {
        CrawlerProxy proxy = CrawlerProxy.builder()
                .id(3L)
                .name("proxy")
                .type(CrawlerProxy.ProxyType.SOCKS5)
                .host("proxy.example.com")
                .port(1080)
                .username("user")
                .encryptedPassword("pass")
                .siteScope("uaa")
                .enabled(true)
                .build();
        when(proxyRepository.findById(3L)).thenReturn(Optional.of(proxy));

        CrawlerProxyResolver.ResolvedProxy resolved = resolver.resolveForCreate(
                CrawlerSite.builder().code("uaa").build(), CrawlerTask.ProxyMode.SELECTED, 3L);

        assertEquals(3L, resolved.getId());
        assertEquals("socks5://user:pass@proxy.example.com:1080", resolved.getServer());
        assertEquals("SOCKS5 proxy.example.com:1080", resolved.getSummary());
        assertEquals(CrawlerProxyResolver.ProxySource.TASK, resolved.getSource());
    }

    @Test
    void resolveForCreateShouldRejectMismatchedSiteScope() {
        when(proxyRepository.findById(3L)).thenReturn(Optional.of(proxy(3L, "proxy", "p", 8080, "sis001", true)));

        assertThrows(BusinessException.class, () -> resolver.resolveForCreate(
                CrawlerSite.builder().code("uaa").build(), CrawlerTask.ProxyMode.SELECTED, 3L));
    }

    @Test
    void selectedModeShouldRejectDeletedProxyInsteadOfSilentDirect() {
        when(proxyRepository.findById(9L)).thenReturn(Optional.empty());

        assertThrows(BusinessException.class, () -> resolver.resolveForCreate(
                CrawlerSite.builder().code("uaa").build(), CrawlerTask.ProxyMode.SELECTED, 9L));
    }

    @Test
    void selectedModeShouldRejectDisabledProxy() {
        when(proxyRepository.findById(4L)).thenReturn(Optional.of(proxy(4L, "off", "p", 8080, "all", false)));

        assertThrows(BusinessException.class, () -> resolver.resolveForCreate(
                CrawlerSite.builder().code("uaa").build(), CrawlerTask.ProxyMode.SELECTED, 4L));
    }

    @Test
    void siteDefaultShouldUseSiteProxy() {
        CrawlerProxy siteProxy = proxy(2L, "site", "site.example.com", 8081, "uaa", true);
        when(proxyRepository.findById(2L)).thenReturn(Optional.of(siteProxy));
        CrawlerSite site = CrawlerSite.builder().code("uaa").proxyId(2L).build();

        CrawlerProxyResolver.ResolvedProxy resolved = resolver.resolveForCreate(
                site, CrawlerTask.ProxyMode.SITE_DEFAULT, null);

        assertEquals(2L, resolved.getId());
        assertEquals(CrawlerProxyResolver.ProxySource.SITE, resolved.getSource());
    }

    @Test
    void siteDefaultShouldBeDirectWhenSiteHasNoProxyEvenIfScopedProxyExists() {
        // 站点里取消代理后必须真直连：site_scope=all 的旧代理不得再兜底。
        assertNull(resolver.resolveForCreate(
                CrawlerSite.builder().code("uaa").build(), CrawlerTask.ProxyMode.SITE_DEFAULT, null));
        assertNull(resolver.resolveForSiteCode("uaa"));
    }

    @Test
    void siteDefaultShouldReturnDirectWhenNothingConfigured() {
        assertNull(resolver.resolveForCreate(
                CrawlerSite.builder().code("uaa").build(), CrawlerTask.ProxyMode.SITE_DEFAULT, null));
    }

    @Test
    void noneModeShouldAlwaysBeDirect() {
        CrawlerSite site = CrawlerSite.builder().code("uaa").proxyId(2L).build();

        assertNull(resolver.resolveForCreate(site, CrawlerTask.ProxyMode.NONE, 3L));
    }

    @Test
    void resolveForRuntimeShouldFollowCurrentSiteProxyForSiteDefault() {
        // 快照写着代理 5，但站点现在绑定的是代理 2 -> 运行期必须用 2（页面为准）。
        CrawlerProxy siteProxy = proxy(2L, "site", "site.example.com", 8081, "uaa", true);
        when(siteRepository.findByCodeAndDeletedAtIsNull("uaa"))
                .thenReturn(Optional.of(CrawlerSite.builder().code("uaa").proxyId(2L).build()));
        when(proxyRepository.findById(2L)).thenReturn(Optional.of(siteProxy));
        CrawlerTask task = CrawlerTask.builder()
                .id(1L)
                .siteCode("uaa")
                .proxyMode(CrawlerTask.ProxyMode.SITE_DEFAULT)
                .proxyId(5L)
                .proxySource("SITE")
                .proxySummary("HTTP snap.example.com:9000")
                .build();

        CrawlerProxyResolver.ResolvedProxy resolved = resolver.resolveForRuntime(task);

        assertEquals(2L, resolved.getId());
        assertEquals(CrawlerProxyResolver.ProxySource.SITE, resolved.getSource());
    }

    @Test
    void resolveForRuntimeShouldBeDirectWhenSiteProxyWasCleared() {
        // 站点里取消代理后，即使任务快照还留着旧代理，也必须直连（任务 26 的 bug 场景）。
        when(siteRepository.findByCodeAndDeletedAtIsNull("uaa"))
                .thenReturn(Optional.of(CrawlerSite.builder().code("uaa").build()));
        CrawlerTask task = CrawlerTask.builder()
                .id(26L)
                .siteCode("uaa")
                .proxyMode(CrawlerTask.ProxyMode.SITE_DEFAULT)
                .proxyId(5L)
                .proxySource("LEGACY_SITE")
                .proxySummary("HTTP snap.example.com:9000")
                .build();

        assertNull(resolver.resolveForRuntime(task));
    }

    @Test
    void resolveForRuntimeShouldIgnoreDeletedSnapshotForSiteDefault() {
        CrawlerProxy siteProxy = proxy(2L, "site", "site.example.com", 8081, "uaa", true);
        when(siteRepository.findByCodeAndDeletedAtIsNull("uaa"))
                .thenReturn(Optional.of(CrawlerSite.builder().code("uaa").proxyId(2L).build()));
        when(proxyRepository.findById(2L)).thenReturn(Optional.of(siteProxy));
        CrawlerTask task = CrawlerTask.builder()
                .id(1L)
                .siteCode("uaa")
                .proxyMode(CrawlerTask.ProxyMode.SITE_DEFAULT)
                .proxyId(5L)
                .build();

        CrawlerProxyResolver.ResolvedProxy resolved = resolver.resolveForRuntime(task);

        assertEquals(2L, resolved.getId());
        assertEquals(CrawlerProxyResolver.ProxySource.SITE, resolved.getSource());
    }

    @Test
    void resolveForRuntimeShouldFailWhenSelectedSnapshotDeleted() {
        when(proxyRepository.findById(5L)).thenReturn(Optional.empty());
        CrawlerTask task = CrawlerTask.builder()
                .id(1L)
                .siteCode("uaa")
                .proxyMode(CrawlerTask.ProxyMode.SELECTED)
                .proxyId(5L)
                .build();

        assertThrows(BusinessException.class, () -> resolver.resolveForRuntime(task));
    }

    @Test
    void resolveForRuntimeShouldFailWhenSelectedHasNoProxyId() {
        CrawlerTask task = CrawlerTask.builder()
                .id(1L)
                .siteCode("uaa")
                .proxyMode(CrawlerTask.ProxyMode.SELECTED)
                .build();

        assertThrows(BusinessException.class, () -> resolver.resolveForRuntime(task));
    }

    @Test
    void resolveForRuntimeShouldReturnNullForNoProxyMode() {
        CrawlerTask task = CrawlerTask.builder()
                .siteCode("uaa")
                .proxyMode(CrawlerTask.ProxyMode.NONE)
                .build();

        assertNull(resolver.resolveForRuntime(task));
    }

    @Test
    void resolveSourceShouldBeDirectWhenNoProxy() {
        assertEquals(CrawlerProxyResolver.ProxySource.DIRECT,
                resolver.resolveSource(CrawlerTask.ProxyMode.SITE_DEFAULT, null));
    }
}
