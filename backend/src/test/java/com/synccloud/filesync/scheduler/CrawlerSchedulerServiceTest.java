package com.synccloud.filesync.scheduler;

import com.synccloud.filesync.entity.CrawlerTask;
import com.synccloud.filesync.repository.CrawlerTaskRepository;
import com.synccloud.filesync.service.CrawlerQueueService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.quartz.JobDataMap;
import org.quartz.JobDetail;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;
import org.quartz.Scheduler;
import org.quartz.SchedulerContext;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CrawlerSchedulerServiceTest {

    @Mock
    private CrawlerTaskRepository taskRepository;

    @Mock
    private CrawlerQueueService queueService;

    @Mock
    private Scheduler scheduler;

    @Mock
    private SimpMessagingTemplate messaging;

    @Test
    void registerSchedulerContextShouldExposeCrawlerBeansToQuartzJobs() throws Exception {
        SchedulerContext schedulerContext = new SchedulerContext();
        when(scheduler.getContext()).thenReturn(schedulerContext);

        CrawlerSchedulerService service = new CrawlerSchedulerService(taskRepository, queueService, scheduler, messaging);

        service.registerSchedulerContext();

        assertSame(taskRepository, schedulerContext.get("crawlerTaskRepository"));
        assertSame(queueService, schedulerContext.get("crawlerQueueService"));
        assertSame(messaging, schedulerContext.get("crawlerMessaging"));
    }

    @Test
    void crawlerScheduleJobShouldFailClearlyWhenSchedulerContextIsMissing() throws Exception {
        SchedulerContext schedulerContext = new SchedulerContext();
        JobExecutionContext context = jobContext(13L, schedulerContext);

        JobExecutionException exception = assertThrows(
                JobExecutionException.class,
                () -> new CrawlerSchedulerService.CrawlerScheduleJob().execute(context));

        assertInstanceOf(IllegalStateException.class, exception.getCause());
        assertTrue(exception.getCause().getMessage().contains("Scheduler Context"));
    }

    @Test
    void crawlerScheduleJobShouldEnqueueEnabledTaskFromSchedulerContext() throws Exception {
        SchedulerContext schedulerContext = new SchedulerContext();
        schedulerContext.put("crawlerMessaging", messaging);
        schedulerContext.put("crawlerTaskRepository", taskRepository);
        schedulerContext.put("crawlerQueueService", queueService);
        CrawlerTask task = CrawlerTask.builder()
                .id(13L)
                .siteCode("uaa")
                .taskType(CrawlerTask.TaskType.CRAWL_LIST)
                .scheduleEnabled(true)
                .status(CrawlerTask.Status.SUCCESS)
                .build();
        when(taskRepository.findById(13L)).thenReturn(Optional.of(task));
        when(taskRepository.save(task)).thenReturn(task);

        new CrawlerSchedulerService.CrawlerScheduleJob().execute(jobContext(13L, schedulerContext));

        assertSame(CrawlerTask.Status.PENDING, task.getStatus());
        assertTrue(task.getQueueToken() != null && !task.getQueueToken().isBlank());
        verify(taskRepository).save(task);
        verify(queueService).enqueue(task);
        verify(messaging).convertAndSend("/topic/crawler-overview", task);
    }

    @Test
    void crawlerScheduleJobShouldSkipAlreadyQueuedTask() throws Exception {
        SchedulerContext schedulerContext = new SchedulerContext();
        schedulerContext.put("crawlerTaskRepository", taskRepository);
        schedulerContext.put("crawlerQueueService", queueService);
        CrawlerTask task = CrawlerTask.builder()
                .id(13L)
                .siteCode("uaa")
                .taskType(CrawlerTask.TaskType.CRAWL_LIST)
                .scheduleEnabled(true)
                .status(CrawlerTask.Status.PENDING)
                .queueToken("queued-token")
                .build();
        when(taskRepository.findById(13L)).thenReturn(Optional.of(task));

        new CrawlerSchedulerService.CrawlerScheduleJob().execute(jobContext(13L, schedulerContext));

        verify(taskRepository, never()).save(task);
        verify(queueService, never()).enqueue(task);
    }

    private JobExecutionContext jobContext(Long taskId, SchedulerContext schedulerContext) throws Exception {
        Scheduler scheduler = mock(Scheduler.class);
        when(scheduler.getContext()).thenReturn(schedulerContext);
        JobDataMap jobDataMap = new JobDataMap();
        jobDataMap.put("taskId", taskId);
        JobDetail jobDetail = mock(JobDetail.class);
        when(jobDetail.getJobDataMap()).thenReturn(jobDataMap);
        JobExecutionContext context = mock(JobExecutionContext.class);
        when(context.getJobDetail()).thenReturn(jobDetail);
        when(context.getScheduler()).thenReturn(scheduler);
        return context;
    }
}
