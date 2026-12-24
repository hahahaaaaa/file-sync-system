package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.dto.CrawlerTaskCreateRequest;
import com.synccloud.filesync.dto.CrawlerTaskLogEntry;
import com.synccloud.filesync.dto.CrawlerTaskProgressRequest;
import com.synccloud.filesync.entity.CrawlerSite;
import com.synccloud.filesync.entity.CrawlerSiteAccount;
import com.synccloud.filesync.entity.CrawlerSiteDomain;
import com.synccloud.filesync.entity.CrawlerTask;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.CrawlerSiteAccountRepository;
import com.synccloud.filesync.repository.CrawlerSiteDomainRepository;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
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
    private CrawlerSiteDomainRepository siteDomainRepository;
    @Mock
    private CrawlerSiteAccountRepository siteAccountRepository;
    @Mock
    private com.synccloud.filesync.repository.CrawlerBrowserInstanceRepository browserInstanceRepository;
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
    @Mock
    private NetworkStatusService networkStatusService;

    private CrawlerTaskService service;

    @Test
    void resumeUaaQuotaPauseShouldPassRecoveryFlagOnlyForQuota() {
        CrawlerTask task = new CrawlerTask();
        task.setId(39L);
        task.setSiteCode("uaa");
        task.setStatus(CrawlerTask.Status.PAUSED);
        task.setPauseReason(CrawlerTaskService.PAUSE_REASON_DAILY_QUOTA);
        when(taskRepository.findById(39L)).thenReturn(Optional.of(task));
        when(taskRepository.save(task)).thenReturn(task);
        service.resume(39L);
        verify(queueService).enqueue(task, true);
        task.setStatus(CrawlerTask.Status.PAUSED);
        task.setPauseReason("MANUAL");
        service.resume(39L);
        verify(queueService).enqueue(task);
    }

    @BeforeEach
    void setUp() {
        // 默认按在线处理：离线分支由 enqueue 相关用例单独覆盖
        lenient().when(networkStatusService.isOnline(false)).thenReturn(true);
        service = new CrawlerTaskService(
                taskRepository,
                siteRepository,
                siteDomainRepository,
                siteAccountRepository,
                browserInstanceRepository,
                queueService,
                schedulerService,
                new ObjectMapper(),
                messagingTemplate,
                proxyResolver,
                runtimeConfigService,
                browserManagerClient,
                networkStatusService);
    }

    @BeforeEach
    void stubUaaAccounts() {
        // 需求 3.1：UAA 任务创建前要求站点至少有可用账户（免费或会员）。
        // 这里给所有用例一个默认的会员账户；个别用例需要别的组合时自行覆盖。
        org.mockito.Mockito.lenient().when(siteAccountRepository.findBySiteCodeOrderByPriorityAscIdAsc(any()))
                .thenReturn(java.util.List.of(CrawlerSiteAccount.builder()
                        .id(1L)
                        .siteCode("uaa")
                        .label("主号")
                        .status(CrawlerSiteAccount.Status.ACTIVE)
                        .vipActive(true)
                        .build()));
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
        when(siteRepository.findByCodeAndDeletedAtIsNull("uaa")).thenReturn(Optional.of(site("uaa")));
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
        when(siteRepository.findByCodeAndDeletedAtIsNull("uaa")).thenReturn(Optional.of(site("uaa")));
        CrawlerTaskCreateRequest request = new CrawlerTaskCreateRequest();
        request.setSiteCode("uaa");
        request.setScheduleEnabled(true);

        assertThrows(BusinessException.class, () -> service.createTask(request));
    }

    // ---- SIS001 详情页「纯评论页提前收工」阈值：站点参数 → 任务 options 快照 ----

    // ---- 漫画：与小说同一套任务语义，只是 contentType=comic ----

    @Test
    void createComicDetailTaskShouldDeriveComicIdFromIntroUrl() {
        CrawlerSite site = site("uaa");
        site.setAdapter("uaa");
        when(siteRepository.findByCodeAndDeletedAtIsNull("uaa")).thenReturn(Optional.of(site));
        when(siteDomainRepository.findBySiteCodeAndPurposeAndEnabledTrueOrderByKindAscPriorityAscIdAsc(
                eq("uaa"), eq(CrawlerSiteDomain.Purpose.API)))
                .thenReturn(java.util.List.of(CrawlerSiteDomain.builder()
                        .siteCode("uaa")
                        .url("https://api.uaa.com")
                        .purpose(CrawlerSiteDomain.Purpose.API)
                        .build()));
        when(taskRepository.save(any(CrawlerTask.class))).thenAnswer(invocation -> {
            CrawlerTask task = invocation.getArgument(0);
            task.setId(31L);
            return task;
        });

        CrawlerTaskCreateRequest request = new CrawlerTaskCreateRequest();
        request.setSiteCode("uaa");
        request.setContentType("comic");
        request.setTaskType(CrawlerTask.TaskType.CRAWL_DETAIL);
        request.setStartUrl("https://www.uaa.com/comic/intro.htm?id=1126286141063041024");
        request.setMaxPages(0);

        CrawlerTask saved = service.createTask(request);

        assertEquals(CrawlerTask.TaskType.CRAWL_DETAIL, saved.getTaskType());
        assertTrue(saved.getRequestJson().contains("\"contentType\":\"comic\""),
                "payload 需要带上 contentType 让 worker 判定漫画，实际: " + saved.getRequestJson());
        assertTrue(saved.getRequestJson().contains("\"comicId\":\"1126286141063041024\""),
                "intro.htm?id= 形式需要解析出 comicId，实际: " + saved.getRequestJson());
        assertTrue(saved.getRequestJson().contains("\"taskType\":\"crawl_detail\""),
                "详情采集任务类型要原样下发，实际: " + saved.getRequestJson());
    }

    @Test
    void createComicListTaskShouldNotRequireComicId() {
        CrawlerSite site = site("uaa");
        site.setAdapter("uaa");
        when(siteRepository.findByCodeAndDeletedAtIsNull("uaa")).thenReturn(Optional.of(site));
        when(siteDomainRepository.findBySiteCodeAndPurposeAndEnabledTrueOrderByKindAscPriorityAscIdAsc(
                eq("uaa"), eq(CrawlerSiteDomain.Purpose.API)))
                .thenReturn(java.util.List.of(CrawlerSiteDomain.builder()
                        .siteCode("uaa")
                        .url("https://api.uaa.com")
                        .purpose(CrawlerSiteDomain.Purpose.API)
                        .build()));
        when(taskRepository.save(any(CrawlerTask.class))).thenAnswer(invocation -> {
            CrawlerTask task = invocation.getArgument(0);
            task.setId(33L);
            return task;
        });

        CrawlerTaskCreateRequest request = new CrawlerTaskCreateRequest();
        request.setSiteCode("uaa");
        request.setContentType("comic");
        request.setTaskType(CrawlerTask.TaskType.CRAWL_LIST);
        request.setMaxPages(2);

        CrawlerTask saved = service.createTask(request);

        assertEquals(CrawlerTask.TaskType.CRAWL_LIST, saved.getTaskType());
        assertTrue(saved.getRequestJson().contains("\"taskType\":\"crawl_list\""),
                "列表采集任务类型不能被改写，实际: " + saved.getRequestJson());
        assertTrue(saved.getRequestJson().contains("\"maxPages\":2"),
                "页数上限原样下发（漫画=列表页数上限），实际: " + saved.getRequestJson());
        assertTrue(!saved.getRequestJson().contains("comicId"),
                "列表采集不需要作品 ID，实际: " + saved.getRequestJson());
    }

    @Test
    void createNovelTaskShouldKeepNovelContentTypeAndListType() {
        CrawlerSite site = site("uaa");
        site.setAdapter("uaa");
        when(siteRepository.findByCodeAndDeletedAtIsNull("uaa")).thenReturn(Optional.of(site));
        when(siteDomainRepository.findBySiteCodeAndPurposeAndEnabledTrueOrderByKindAscPriorityAscIdAsc(
                eq("uaa"), eq(CrawlerSiteDomain.Purpose.API)))
                .thenReturn(java.util.List.of(CrawlerSiteDomain.builder()
                        .siteCode("uaa")
                        .url("https://api.uaa.com")
                        .purpose(CrawlerSiteDomain.Purpose.API)
                        .build()));
        when(taskRepository.save(any(CrawlerTask.class))).thenAnswer(invocation -> {
            CrawlerTask task = invocation.getArgument(0);
            task.setId(32L);
            return task;
        });

        CrawlerTaskCreateRequest request = new CrawlerTaskCreateRequest();
        request.setSiteCode("uaa");
        request.setTaskType(CrawlerTask.TaskType.CRAWL_LIST);
        request.setMaxPages(3);

        CrawlerTask saved = service.createTask(request);

        assertEquals(CrawlerTask.TaskType.CRAWL_LIST, saved.getTaskType());
        assertTrue(saved.getRequestJson().contains("\"contentType\":\"novel\""),
                "小说任务应显式标记 novel，实际: " + saved.getRequestJson());
        assertTrue(!saved.getRequestJson().contains("comicId"),
                "小说任务不应写入 comicId，实际: " + saved.getRequestJson());
    }

    @Test
    void createTaskShouldInheritSiteDetailCommentPageLimit() throws Exception {
        CrawlerSite site = site("sis001");
        site.setAdapter("sis001");
        site.setOptions("{\"useBrowser\":false,\"detailCommentPageLimit\":0}");
        when(siteRepository.findByCodeAndDeletedAtIsNull("sis001")).thenReturn(Optional.of(site));
        when(taskRepository.save(any(CrawlerTask.class))).thenAnswer(invocation -> {
            CrawlerTask task = invocation.getArgument(0);
            task.setId(21L);
            return task;
        });

        CrawlerTaskCreateRequest request = new CrawlerTaskCreateRequest();
        request.setSiteCode("sis001");
        request.setTaskType(CrawlerTask.TaskType.CRAWL_LIST);
        request.setOptions(Map.of("retryMax", 5));

        CrawlerTask saved = service.createTask(request);

        assertTrue(saved.getRequestJson().contains("\"detailCommentPageLimit\":0"),
                "站点参数应快照进任务 options，实际: " + saved.getRequestJson());
    }

    @Test
    void createTaskShouldKeepTaskLevelDetailCommentPageLimitOverSite() throws Exception {
        CrawlerSite site = site("sis001");
        site.setAdapter("sis001");
        site.setOptions("{\"detailCommentPageLimit\":0}");
        when(siteRepository.findByCodeAndDeletedAtIsNull("sis001")).thenReturn(Optional.of(site));
        when(taskRepository.save(any(CrawlerTask.class))).thenAnswer(invocation -> {
            CrawlerTask task = invocation.getArgument(0);
            task.setId(22L);
            return task;
        });

        CrawlerTaskCreateRequest request = new CrawlerTaskCreateRequest();
        request.setSiteCode("sis001");
        request.setTaskType(CrawlerTask.TaskType.CRAWL_LIST);
        request.setOptions(Map.of("detailCommentPageLimit", 3));

        CrawlerTask saved = service.createTask(request);

        assertTrue(saved.getRequestJson().contains("\"detailCommentPageLimit\":3"),
                "任务级参数不能被子站点参数覆盖，实际: " + saved.getRequestJson());
    }

    @Test
    void createTaskShouldNotWriteDefaultWhenSiteHasNoDetailCommentPageLimit() throws Exception {
        CrawlerSite site = site("sis001");
        site.setAdapter("sis001");
        site.setOptions("{\"useBrowser\":false}");
        when(siteRepository.findByCodeAndDeletedAtIsNull("sis001")).thenReturn(Optional.of(site));
        when(taskRepository.save(any(CrawlerTask.class))).thenAnswer(invocation -> {
            CrawlerTask task = invocation.getArgument(0);
            task.setId(23L);
            return task;
        });

        CrawlerTaskCreateRequest request = new CrawlerTaskCreateRequest();
        request.setSiteCode("sis001");
        request.setTaskType(CrawlerTask.TaskType.CRAWL_LIST);

        CrawlerTask saved = service.createTask(request);

        // 默认值只应由 worker 一个地方定义，避免两处漂移
        assertTrue(!saved.getRequestJson().contains("detailCommentPageLimit"),
                "站点未配置时不应写死默认值，实际: " + saved.getRequestJson());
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
            // 重试会先释放上一次运行残留的 Redis 锁（避免等 TTL），但投递必须等事务提交后
            verify(queueService).releaseTaskLock(15L);
            verify(queueService, never()).enqueue(any());

            for (TransactionSynchronization synchronization : TransactionSynchronizationManager.getSynchronizations()) {
                synchronization.afterCommit();
            }

            verify(queueService).enqueue(saved);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    // ---- 采集作品的黑/白名单已统一到全局名单（CrawlerFilterServiceTest），任务级不再有 skipSourceIds ----

    @Test
    void updateTaskShouldNotCarryTaskLevelSkipSourceIds() {
        CrawlerTask task = CrawlerTask.builder()
                .id(26L)
                .siteCode("uaa")
                .taskType(CrawlerTask.TaskType.CRAWL_LIST)
                .status(CrawlerTask.Status.SUCCESS)
                .scheduleEnabled(false)
                .requestJson("{\"options\":{\"retryMax\":5}}")
                .build();
        when(taskRepository.findById(26L)).thenReturn(Optional.of(task));
        when(siteRepository.findByCodeAndDeletedAtIsNull("uaa")).thenReturn(Optional.of(site("uaa")));
        when(taskRepository.save(task)).thenReturn(task);

        CrawlerTaskCreateRequest request = new CrawlerTaskCreateRequest();
        request.setSiteCode("uaa");
        request.setTaskType(CrawlerTask.TaskType.CRAWL_LIST);
        // 旧前端/旧调用方仍可能传该字段：不应再被写进 request_json，名单只认全局一份
        request.setOptions(Map.of("skipSourceIds", java.util.List.of("1329267420749238272")));

        CrawlerTask saved = service.updateTask(26L, request);

        assertFalse(saved.getRequestJson().contains("skipSourceIds"),
                "任务级白名单已废弃，request_json 不应再出现该字段: " + saved.getRequestJson());
        verify(queueService, never()).deleteCheckpoint(26L);
    }


    @Test
    void cancellationShouldRemainTerminalAfterLateWorkerReports() {
        CrawlerTask task = CrawlerTask.builder().id(99L).status(CrawlerTask.Status.RUNNING)
                .errorMessage("old").build();
        when(taskRepository.findForUpdate(99L)).thenReturn(Optional.of(task));
        when(taskRepository.save(task)).thenReturn(task);
        service.cancel(99L);
        service.cancel(99L);
        service.heartbeat(99L, null);
        service.progress(99L, new CrawlerTaskProgressRequest());
        service.complete(99L);
        service.fail(99L, "late");
        assertEquals(CrawlerTask.Status.CANCELLED, task.getStatus());
        assertEquals("cancelled", task.getPhase());
        assertEquals("任务已取消", task.getMessage());
        org.junit.jupiter.api.Assertions.assertNull(task.getErrorMessage());
        verify(taskRepository).save(task);
        verify(messagingTemplate).convertAndSend("/topic/crawler-overview", task);
    }

    @Test
    void progressShouldPersistChapterFieldsAndPublishLog() {
        CrawlerTask task = CrawlerTask.builder()
                .id(9L)
                .siteCode("uaa")
                .taskType(CrawlerTask.TaskType.CRAWL_DETAIL)
                .status(CrawlerTask.Status.RUNNING)
                .phase("fetching_detail")
                .build();
        when(taskRepository.findForUpdate(9L)).thenReturn(Optional.of(task));
        when(taskRepository.save(task)).thenReturn(task);

        CrawlerTaskProgressRequest request = new CrawlerTaskProgressRequest();
        request.setPhase("fetching_chapter");
        request.setProgressPercent(62);
        request.setCurrentUrl("https://www.uaa.com/novel/chapter?id=100");
        request.setCurrentArticleTitle("长夜将明");
        request.setCurrentArticleChapterNo(134);
        request.setCurrentArticleChapterTitle("第 134 章 旧城来客");
        request.setCurrentArticleChapterTotal(214);
        request.setCurrentArticleChapterSaved(133);
        request.setSavedChapterCount(612);
        request.setEstimatedRemainingSeconds(2670);
        request.setChapterRatePerMinute(1.82);
        request.setMessage("已保存 第 134 章");

        CrawlerTask saved = service.progress(9L, request);

        assertEquals("长夜将明", saved.getCurrentArticleTitle());
        assertEquals(134, saved.getCurrentArticleChapterNo());
        assertEquals("第 134 章 旧城来客", saved.getCurrentArticleChapterTitle());
        assertEquals(214, saved.getCurrentArticleChapterTotal());
        assertEquals(133, saved.getCurrentArticleChapterSaved());
        assertEquals(612, saved.getSavedChapterCount());
        assertEquals(2670, saved.getEstimatedRemainingSeconds());
        assertEquals(1.82, saved.getChapterRatePerMinute());
        verify(messagingTemplate).convertAndSend(eq("/topic/crawler-logs/9"), any(CrawlerTaskLogEntry.class));
        verify(messagingTemplate).convertAndSend(eq("/topic/crawler-progress/9"), any(CrawlerTask.class));
    }

    @Test
    void completeFollowTaskShouldDeleteItAfterSuccess() {
        CrawlerTask task = CrawlerTask.builder()
                .id(41L)
                .siteCode("uaa")
                .taskType(CrawlerTask.TaskType.CRAWL_DETAIL)
                .status(CrawlerTask.Status.RUNNING)
                .taskSource("FOLLOW")
                .scheduleEnabled(false)
                .build();
        when(taskRepository.findById(41L)).thenReturn(Optional.of(task));
        when(taskRepository.findForUpdate(41L)).thenReturn(Optional.of(task));
        when(taskRepository.save(task)).thenReturn(task);

        service.complete(41L);

        verify(taskRepository).delete(task);
    }

    @Test
    void completeManualTaskShouldKeepIt() {
        CrawlerTask task = CrawlerTask.builder()
                .id(42L)
                .siteCode("uaa")
                .taskType(CrawlerTask.TaskType.CRAWL_LIST)
                .status(CrawlerTask.Status.RUNNING)
                .scheduleEnabled(false)
                .build();
        when(taskRepository.findForUpdate(42L)).thenReturn(Optional.of(task));
        when(taskRepository.save(task)).thenReturn(task);

        service.complete(42L);

        verify(taskRepository, never()).delete(any());
        assertEquals(CrawlerTask.Status.SUCCESS, task.getStatus());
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
