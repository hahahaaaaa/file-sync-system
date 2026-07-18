package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.dto.CrawlerTaskRuntimeConfigDTO;
import com.synccloud.filesync.entity.CrawlerBrowserInstance;
import com.synccloud.filesync.entity.CrawlerTask;
import com.synccloud.filesync.repository.CrawlerBrowserInstanceRepository;
import com.synccloud.filesync.repository.CrawlerTaskRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CrawlerRuntimeConfigServiceTest {
    @Mock
    private CrawlerTaskRepository taskRepository;
    @Mock
    private CrawlerBrowserInstanceRepository browserInstanceRepository;
    @Mock
    private CrawlerProxyResolver proxyResolver;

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

        CrawlerRuntimeConfigService service = new CrawlerRuntimeConfigService(taskRepository, browserInstanceRepository, proxyResolver, new ObjectMapper());

        CrawlerTaskRuntimeConfigDTO config = service.getRuntimeConfig(9L);

        assertEquals("uaa-main", config.getSessionProfileId());
        assertEquals("crawler-uaa-task-9", config.getBrowserInstance().getName());
        assertEquals("CREATED", config.getBrowserInstance().getStatus());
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

        CrawlerRuntimeConfigService service = new CrawlerRuntimeConfigService(taskRepository, browserInstanceRepository, proxyResolver, new ObjectMapper());

        CrawlerTaskRuntimeConfigDTO config = service.getRuntimeConfig(9L);

        assertEquals(true, config.getOptions().get("cdpRecoveryEnabled"));
        assertEquals(2, ((Number) config.getOptions().get("cdpRecoveryMaxAttempts")).intValue());
    }
}
