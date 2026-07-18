package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.dto.CrawlerTaskCreateRequest;
import com.synccloud.filesync.entity.CrawlerSite;
import com.synccloud.filesync.entity.CrawlerTask;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.CrawlerSiteRepository;
import com.synccloud.filesync.repository.CrawlerTaskRepository;
import com.synccloud.filesync.scheduler.CrawlerSchedulerService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CrawlerTaskServiceTest {
    @Mock
    private CrawlerTaskRepository taskRepository;
    @Mock
    private CrawlerSiteRepository siteRepository;
    @Mock
    private CrawlerQueueService queueService;
    @Mock
    private CrawlerSchedulerService schedulerService;
    @Mock
    private SimpMessagingTemplate messagingTemplate;
    @Mock
    private CrawlerProxyResolver proxyResolver;
    @Mock
    private CrawlerRuntimeConfigService runtimeConfigService;
    @Mock
    private CrawlerBrowserManagerClient browserManagerClient;

    private CrawlerTaskService service;

    @BeforeEach
    void setUp() {
        service = new CrawlerTaskService(
                taskRepository,
                siteRepository,
                queueService,
                schedulerService,
                new ObjectMapper(),
                messagingTemplate,
                proxyResolver,
                runtimeConfigService,
                browserManagerClient);
    }

    @Test
    void updateTaskShouldRescheduleHourlyCron() throws Exception {
        CrawlerTask task = CrawlerTask.builder()
                .id(9L)
                .siteCode("uaa")
                .taskType(CrawlerTask.TaskType.CRAWL_LIST)
                .status(CrawlerTask.Status.SUCCESS)
                .scheduleEnabled(true)
                .cronExpression("0 0 2 * * ?")
                .build();
        when(taskRepository.findById(9L)).thenReturn(Optional.of(task));
        when(siteRepository.findById("uaa")).thenReturn(Optional.of(site("uaa")));
        when(taskRepository.save(task)).thenReturn(task);

        CrawlerTaskCreateRequest request = new CrawlerTaskCreateRequest();
        request.setSiteCode("uaa");
        request.setTaskType(CrawlerTask.TaskType.CRAWL_LIST);
        request.setMaxPages(2);
        request.setFilters(Map.of("sort", "2"));
        request.setSessionProfileId("uaa-main");
        request.setCronExpression("0 0 * * * ?");
        request.setScheduleEnabled(true);

        CrawlerTask saved = service.updateTask(9L, request);

        assertEquals("0 0 * * * ?", saved.getCronExpression());
        assertTrue(saved.getRequestJson().contains("\"maxPages\":2"));
        verify(schedulerService).unscheduleTask(9L);
        verify(schedulerService).scheduleTask(task);
        verify(queueService, never()).enqueue(task);
    }

    @Test
    void updateTaskShouldRejectQueuedTask() throws Exception {
        CrawlerTask task = CrawlerTask.builder()
                .id(9L)
                .siteCode("uaa")
                .taskType(CrawlerTask.TaskType.CRAWL_LIST)
                .status(CrawlerTask.Status.PENDING)
                .queueToken("queued-token")
                .build();
        when(taskRepository.findById(9L)).thenReturn(Optional.of(task));

        CrawlerTaskCreateRequest request = new CrawlerTaskCreateRequest();
        request.setSiteCode("uaa");

        assertThrows(BusinessException.class, () -> service.updateTask(9L, request));
        verify(schedulerService, never()).unscheduleTask(9L);
    }

    @Test
    void createTaskShouldRequireCronWhenScheduleIsEnabled() {
        when(siteRepository.findById("uaa")).thenReturn(Optional.of(site("uaa")));
        CrawlerTaskCreateRequest request = new CrawlerTaskCreateRequest();
        request.setSiteCode("uaa");
        request.setScheduleEnabled(true);

        assertThrows(BusinessException.class, () -> service.createTask(request));
    }

    @Test
    void retryShouldEnqueueAfterTransactionCommit() {
        CrawlerTask task = CrawlerTask.builder()
                .id(15L)
                .siteCode("uaa")
                .taskType(CrawlerTask.TaskType.CRAWL_LIST)
                .status(CrawlerTask.Status.FAILED)
                .phase("cancelled")
                .queueToken("old-token")
                .build();
        when(taskRepository.findById(15L)).thenReturn(Optional.of(task));
        when(taskRepository.save(task)).thenReturn(task);

        TransactionSynchronizationManager.initSynchronization();
        try {
            CrawlerTask saved = service.retry(15L);

            assertEquals(CrawlerTask.Status.PENDING, saved.getStatus());
            assertEquals("queued", saved.getPhase());
            verifyNoInteractions(queueService);

            for (TransactionSynchronization synchronization : TransactionSynchronizationManager.getSynchronizations()) {
                synchronization.afterCommit();
            }

            verify(queueService).enqueue(saved);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private CrawlerSite site(String code) {
        return CrawlerSite.builder()
                .code(code)
                .name(code)
                .baseUrl("https://example.com")
                .enabled(true)
                .build();
    }
}
