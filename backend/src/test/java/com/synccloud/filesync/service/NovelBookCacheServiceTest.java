package com.synccloud.filesync.service;

import com.synccloud.filesync.dto.CrawlerTaskCreateRequest;
import com.synccloud.filesync.dto.NovelChapterStateDTO;
import com.synccloud.filesync.entity.CrawlerTask;
import com.synccloud.filesync.entity.NovelArticle;
import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.reader.service.ReaderChapterDispatchService;
import com.synccloud.filesync.reader.service.ReaderEngineOnlineReadService;
import com.synccloud.filesync.repository.CrawlerTaskRepository;
import com.synccloud.filesync.repository.NovelArticleRepository;
import com.synccloud.filesync.repository.NovelChapterRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class NovelBookCacheServiceTest {
    private final NovelArticleRepository articles = mock(NovelArticleRepository.class);
    private final CrawlerTaskRepository tasks = mock(CrawlerTaskRepository.class);
    private final CrawlerTaskService dispatcher = mock(CrawlerTaskService.class);
    private final CrawlerQueueService queue = mock(CrawlerQueueService.class);
    private final ReaderEngineOnlineReadService engine = mock(ReaderEngineOnlineReadService.class);
    private final NovelChapterRepository chapters = mock(NovelChapterRepository.class);
    private final ReaderChapterDispatchService reader = mock(ReaderChapterDispatchService.class);
    private final NovelBookCacheService service = new NovelBookCacheService(articles, tasks, dispatcher, engine, queue, chapters, reader);
    private final NovelArticle book = new NovelArticle();
    private final NovelBookCacheService.Batch batch = new NovelBookCacheService.Batch(1L, "current");
    private final CrawlerTask task = CrawlerTask.builder().id(9L).status(CrawlerTask.Status.RUNNING)
            .siteCode("rule").taskSource("READER_CACHE").queueToken("current")
            .requestJson("{\"options\":{\"cacheBookId\":\"1\"}}").build();

    @BeforeEach
    void setup() {
        book.setId(1L);
        book.setSiteCode("rule");
        when(articles.lockArticle(1L)).thenReturn(Optional.of(book));
        when(articles.findById(1L)).thenReturn(Optional.of(book));
        when(engine.supports(book)).thenReturn(true);
        when(tasks.findById(9L)).thenReturn(Optional.of(task));
        when(queue.isEnabled()).thenReturn(true);
    }

    @Test
    void submitsReaderTaskWithoutAccountOrRules() {
        when(dispatcher.createTask(any())).thenReturn(task);
        service.start(1L);
        var capture = ArgumentCaptor.forClass(CrawlerTaskCreateRequest.class);
        verify(dispatcher).createTask(capture.capture());
        var request = capture.getValue();
        assertEquals("READER_CACHE", request.getTaskSource());
        assertEquals("rule", request.getSiteCode());
        assertEquals(java.util.Map.of("cacheBookId", "1"), request.getOptions());
    }

    @Test
    void duplicateReusesTaskAndStopCancelsIt() {
        when(tasks.findFirstBySiteCodeAndRequestJsonContainingOrderByIdDesc("rule", "\"cacheBookId\":\"1\""))
                .thenReturn(Optional.of(task));
        assertEquals(9L, service.start(1L).taskId());
        verify(dispatcher, never()).createTask(any());
        when(dispatcher.cancel(9L)).thenReturn(CrawlerTask.builder().status(CrawlerTask.Status.CANCELLED).build());
        assertEquals("CANCELLED", service.stop(1L).state());
    }

    @Test
    void onlyMissingChaptersReachReaderAndRetryIsIdempotent() {
        when(chapters.findStatesByArticleId(1L)).thenReturn(List.of(
                new NovelChapterStateDTO(11L, 1, "READY", 10L),
                new NovelChapterStateDTO(12L, 2, "PENDING", 0L)));
        assertEquals(new NovelBookCacheService.Plan(2, List.of(12L)), service.plan(9L, batch));
        var pending = NovelChapter.builder().id(12L).articleId(1L).contentState("PENDING").build();
        when(chapters.findById(12L)).thenReturn(Optional.of(pending));
        when(reader.fillChapter(book, pending)).thenAnswer(call -> {
            pending.setContentState("READY");
            return pending;
        });
        service.cacheChapter(9L, batch, 12L);
        service.cacheChapter(9L, batch, 12L);
        verify(reader, times(1)).fillChapter(book, pending);
    }

    @Test
    void rejectsStaleAndCancelledWorkAndWrongBook() {
        assertThrows(BusinessException.class, () -> service.plan(9L, new NovelBookCacheService.Batch(1L, "old")));
        when(chapters.findById(8L)).thenReturn(Optional.of(NovelChapter.builder().articleId(2L).build()));
        assertThrows(BusinessException.class, () -> service.cacheChapter(9L, batch, 8L));
        task.setStatus(CrawlerTask.Status.CANCELLED);
        assertThrows(BusinessException.class, () -> service.plan(9L, batch));
        verifyNoInteractions(reader);
    }

    @Test
    void rejectsUaaAndDisabledQueue() {
        book.setSiteCode("uaa");
        assertThrows(BusinessException.class, () -> service.start(1L));
        book.setSiteCode("rule");
        when(queue.isEnabled()).thenReturn(false);
        assertThrows(BusinessException.class, () -> service.start(1L));
        verifyNoInteractions(dispatcher);
    }
}
