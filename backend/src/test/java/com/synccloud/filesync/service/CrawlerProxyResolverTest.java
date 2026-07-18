package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.CrawlerProxy;
import com.synccloud.filesync.entity.CrawlerTask;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.CrawlerProxyRepository;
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

@ExtendWith(MockitoExtension.class)
class CrawlerProxyResolverTest {
    @Mock
    private CrawlerProxyRepository proxyRepository;

    @Test
    void resolveForCreateShouldReturnSelectedProxyUrl() {
        CrawlerProxyResolver resolver = new CrawlerProxyResolver(proxyRepository, new CrawlerSecretService(""));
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

        CrawlerProxyResolver.ResolvedProxy resolved = resolver.resolveForCreate("uaa", CrawlerTask.ProxyMode.SELECTED, 3L);

        assertEquals(3L, resolved.getId());
        assertEquals("socks5://user:pass@proxy.example.com:1080", resolved.getServer());
        assertEquals("SOCKS5 proxy.example.com:1080", resolved.getSummary());
    }

    @Test
    void resolveForCreateShouldRejectMismatchedSiteScope() {
        CrawlerProxyResolver resolver = new CrawlerProxyResolver(proxyRepository, new CrawlerSecretService(""));
        CrawlerProxy proxy = CrawlerProxy.builder()
                .id(3L)
                .name("proxy")
                .type(CrawlerProxy.ProxyType.HTTP)
                .host("proxy.example.com")
                .port(8080)
                .siteScope("sis001")
                .enabled(true)
                .build();
        when(proxyRepository.findById(3L)).thenReturn(Optional.of(proxy));

        assertThrows(BusinessException.class, () -> resolver.resolveForCreate("uaa", CrawlerTask.ProxyMode.SELECTED, 3L));
    }

    @Test
    void resolveForRuntimeShouldUseSiteScopedProxyBeforeAllProxy() {
        CrawlerProxyResolver resolver = new CrawlerProxyResolver(proxyRepository, new CrawlerSecretService(""));
        CrawlerProxy allProxy = CrawlerProxy.builder()
                .id(1L)
                .name("all")
                .type(CrawlerProxy.ProxyType.HTTP)
                .host("all.example.com")
                .port(8080)
                .siteScope("all")
                .enabled(true)
                .build();
        CrawlerProxy siteProxy = CrawlerProxy.builder()
                .id(2L)
                .name("site")
                .type(CrawlerProxy.ProxyType.HTTP)
                .host("site.example.com")
                .port(8081)
                .siteScope("uaa")
                .enabled(true)
                .build();
        when(proxyRepository.findBySiteScopeInOrderByNameAsc(List.of("uaa", "all"))).thenReturn(List.of(allProxy, siteProxy));
        CrawlerTask task = CrawlerTask.builder()
                .siteCode("uaa")
                .proxyMode(CrawlerTask.ProxyMode.SITE_DEFAULT)
                .build();

        CrawlerProxyResolver.ResolvedProxy resolved = resolver.resolveForRuntime(task);

        assertEquals(2L, resolved.getId());
        assertEquals("http://site.example.com:8081", resolved.getServer());
    }

    @Test
    void resolveForRuntimeShouldReturnNullForNoProxyMode() {
        CrawlerProxyResolver resolver = new CrawlerProxyResolver(proxyRepository, new CrawlerSecretService(""));
        CrawlerTask task = CrawlerTask.builder()
                .siteCode("uaa")
                .proxyMode(CrawlerTask.ProxyMode.NONE)
                .build();

        assertNull(resolver.resolveForRuntime(task));
    }
}
