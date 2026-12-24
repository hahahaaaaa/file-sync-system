package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.dto.CrawlerTaskRuntimeConfigDTO;
import com.synccloud.filesync.entity.CrawlerBrowserInstance;
import com.synccloud.filesync.entity.CrawlerProxy;
import com.synccloud.filesync.entity.CrawlerSite;
import com.synccloud.filesync.entity.CrawlerTask;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.CrawlerBrowserInstanceRepository;
import com.synccloud.filesync.repository.CrawlerSiteAccountRepository;
import com.synccloud.filesync.repository.CrawlerSiteRepository;
import com.synccloud.filesync.repository.CrawlerSiteTypeConfigRepository;
import com.synccloud.filesync.repository.CrawlerTaskRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CrawlerRuntimeConfigServiceTest {
    @Mock
    private CrawlerTaskRepository taskRepository;
    @Mock
    private CrawlerBrowserInstanceRepository browserInstanceRepository;
    @Mock
    private CrawlerSiteRepository siteRepository;
    @Mock
    private CrawlerProxyResolver proxyResolver;
    @Mock
    private CrawlerSiteAccountRepository siteAccountRepository;
    @Mock
    private CrawlerSiteTypeConfigRepository siteTypeConfigRepository;

    private CrawlerRuntimeConfigService service;

    @BeforeEach
    void setUp() {
        service = new CrawlerRuntimeConfigService(taskRepository, browserInstanceRepository,
                siteRepository, proxyResolver, new ObjectMapper(),
                siteAccountRepository, siteTypeConfigRepository);
    }

    private void stubProxy(CrawlerProxyResolver.ResolvedProxy proxy) {
        when(proxyResolver.resolveForRuntime(any())).thenReturn(proxy);
        when(proxyResolver.resolveSource(any(), any())).thenAnswer(invocation -> {
            CrawlerProxyResolver.ResolvedProxy resolved = invocation.getArgument(1);
            return resolved == null ? CrawlerProxyResolver.ProxySource.DIRECT : resolved.getSource();
        });
    }

    @Test
    void getRuntimeConfigShouldCreateTaskScopedBrowserInstance() {
        CrawlerTask task = CrawlerTask.builder()
                .id(9L)
                .siteCode("uaa")
                .sessionProfileId("uaa-main")
                .proxyMode(CrawlerTask.ProxyMode.NONE)
                .build();
        when(taskRepository.findById(9L)).thenReturn(Optional.of(task));
        when(browserInstanceRepository.findByTaskId(9L)).thenReturn(Optional.empty());
        when(browserInstanceRepository.save(any())).thenAnswer(invocation -> {
            CrawlerBrowserInstance instance = invocation.getArgument(0);
            instance.setId(1L);
            return instance;
        });
        stubProxy(null);

        CrawlerTaskRuntimeConfigDTO config = service.getRuntimeConfig(9L);

        assertEquals("uaa-main", config.getSessionProfileId());
        assertEquals("crawler-uaa-task-9", config.getBrowserInstance().getName());
        assertEquals("CREATED", config.getBrowserInstance().getStatus());
        assertNull(config.getProxy());
        assertEquals("DIRECT", config.getProxySource());
    }

    @Test
    void getRuntimeConfigShouldExposeTaskOptions() {
        CrawlerTask task = CrawlerTask.builder()
                .id(9L)
                .siteCode("uaa")
                .requestJson("{\"options\":{\"cdpRecoveryEnabled\":true,\"cdpRecoveryMaxAttempts\":2}}")
                .build();
        when(taskRepository.findById(9L)).thenReturn(Optional.of(task));
        when(browserInstanceRepository.findByTaskId(9L)).thenReturn(Optional.of(CrawlerBrowserInstance.builder()
                .taskId(9L)
                .siteCode("uaa")
                .managerProfileName("crawler-uaa-task-9")
                .status(CrawlerBrowserInstance.Status.CREATED)
                .build()));
        stubProxy(null);

        CrawlerTaskRuntimeConfigDTO config = service.getRuntimeConfig(9L);

        assertEquals(true, config.getOptions().get("cdpRecoveryEnabled"));
        assertEquals(2, ((Number) config.getOptions().get("cdpRecoveryMaxAttempts")).intValue());
    }

    @Test
    void getRuntimeConfigShouldExposeProxyAndSource() {
        CrawlerTask task = CrawlerTask.builder()
                .id(9L)
                .siteCode("pixiv")
                .proxyMode(CrawlerTask.ProxyMode.SELECTED)
                .proxyId(2L)
                .build();
        when(taskRepository.findById(9L)).thenReturn(Optional.of(task));
        when(browserInstanceRepository.findByTaskId(9L)).thenReturn(Optional.of(CrawlerBrowserInstance.builder()
                .taskId(9L)
                .status(CrawlerBrowserInstance.Status.CREATED)
                .build()));
        stubProxy(CrawlerProxyResolver.ResolvedProxy.builder()
                .id(2L)
                .name("proxy")
                .type(CrawlerProxy.ProxyType.HTTP)
                .server("http://user:pass@proxy.example.com:10808")
                .summary("HTTP proxy.example.com:10808")
                .source(CrawlerProxyResolver.ProxySource.TASK)
                .build());

        CrawlerTaskRuntimeConfigDTO config = service.getRuntimeConfig(9L);

        assertEquals("TASK", config.getProxySource());
        assertEquals("HTTP proxy.example.com:10808", config.getProxy().getSummary());
        assertNull(config.getProxyError());
    }

    /** 历史 SELECTED 任务的代理已删除：接口必须 200 + proxyError，而不是抛 500 让 worker 反复重试。 */
    @Test
    void getRuntimeConfigShouldReportDeletedProxyWithoutThrowing() {
        CrawlerTask task = CrawlerTask.builder()
                .id(25L)
                .siteCode("pixiv")
                .proxyMode(CrawlerTask.ProxyMode.SELECTED)
                .proxyId(404L)
                .build();
        when(taskRepository.findById(25L)).thenReturn(Optional.of(task));
        when(browserInstanceRepository.findByTaskId(25L)).thenReturn(Optional.of(CrawlerBrowserInstance.builder()
                .taskId(25L)
                .status(CrawlerBrowserInstance.Status.CREATED)
                .build()));
        when(proxyResolver.resolveForRuntime(task)).thenThrow(new BusinessException("任务代理已删除，请重新选择代理"));

        CrawlerTaskRuntimeConfigDTO config = service.getRuntimeConfig(25L);

        assertEquals("TASK_PROXY_DELETED", config.getProxyError());
        assertNull(config.getProxy());
        assertEquals("DIRECT", config.getProxySource());
    }

    /** 历史浏览器实例 status 为空时不能 NPE。 */
    @Test
    void getRuntimeConfigShouldTolerateNullBrowserStatus() {
        CrawlerTask task = CrawlerTask.builder()
                .id(7L)
                .siteCode("uaa")
                .proxyMode(CrawlerTask.ProxyMode.NONE)
                .build();
        when(taskRepository.findById(7L)).thenReturn(Optional.of(task));
        CrawlerBrowserInstance legacyInstance = CrawlerBrowserInstance.builder()
                .taskId(7L)
                .managerProfileName("crawler-uaa-task-7")
                .build();
        legacyInstance.setStatus(null);
        when(browserInstanceRepository.findByTaskId(7L)).thenReturn(Optional.of(legacyInstance));
        stubProxy(null);

        CrawlerTaskRuntimeConfigDTO config = service.getRuntimeConfig(7L);

        assertNull(config.getBrowserInstance().getStatus());
    }

    @Test
    void resolveSessionProfileShouldPreferSiteProfile() {
        CrawlerTask task = CrawlerTask.builder()
                .id(7L)
                .siteCode("sis001")
                .proxyMode(CrawlerTask.ProxyMode.NONE)
                .build();
        when(taskRepository.findById(7L)).thenReturn(Optional.of(task));
        when(browserInstanceRepository.findByTaskId(7L)).thenReturn(Optional.of(CrawlerBrowserInstance.builder()
                .taskId(7L)
                .status(CrawlerBrowserInstance.Status.CREATED)
                .build()));
        when(siteRepository.findByCodeAndDeletedAtIsNull("sis001"))
                .thenReturn(Optional.of(CrawlerSite.builder().code("sis001").profileId("main").build()));
        stubProxy(null);

        assertEquals("main", service.getRuntimeConfig(7L).getSessionProfileId());
    }

    @Test
    void getRuntimeConfigShouldRejectUnknownTask() {
        when(taskRepository.findById(1L)).thenReturn(Optional.empty());

        assertThrows(BusinessException.class, () -> service.getRuntimeConfig(1L));
    }
}
