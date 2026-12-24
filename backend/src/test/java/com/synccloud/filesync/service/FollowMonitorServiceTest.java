package com.synccloud.filesync.service;

import com.synccloud.filesync.client.UaaReadWorkerClient;
import com.synccloud.filesync.dto.CrawlerTaskCreateRequest;
import com.synccloud.filesync.entity.CrawlerTask;
import com.synccloud.filesync.entity.FollowSubscription;
import com.synccloud.filesync.entity.NovelArticle;
import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.repository.CrawlerTaskRepository;
import com.synccloud.filesync.repository.FollowCheckLogRepository;
import com.synccloud.filesync.repository.FollowSubscriptionRepository;
import com.synccloud.filesync.repository.NovelArticleRepository;
import com.synccloud.filesync.repository.NovelChapterRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FollowMonitorServiceTest {

    @Mock
    private FollowSubscriptionRepository subscriptionRepository;
    @Mock
    private FollowCheckLogRepository checkLogRepository;
    @Mock
    private NovelArticleRepository articleRepository;
    @Mock
    private NovelChapterRepository chapterRepository;
    @Mock
    private CrawlerTaskRepository taskRepository;
    @Mock
    private CrawlerTaskService taskService;
    @Mock
    private FollowConfigService configService;
    @Mock
    private FollowSubscriptionService subscriptionService;
    @Mock
    private FollowBarrier barrier;
    @Mock
    private UaaReadWorkerClient workerClient;

    private FollowMonitorService service;
    private FollowSubscription subscription;
    private NovelArticle article;

    @BeforeEach
    void setUp() {
        service = new FollowMonitorService(subscriptionRepository, checkLogRepository, articleRepository,
                chapterRepository, taskRepository, taskService, configService, subscriptionService, barrier,
                workerClient);
        article = NovelArticle.builder()
                .id(7L)
                .siteCode("uaa")
                .sourceId("1126286141063041024")
                .sourceUrl("https://www.uaa.com/comic/1126286141063041024")
                .contentType(NovelArticle.CONTENT_COMIC)
                .build();
        subscription = FollowSubscription.builder()
                .id(3L)
                .articleId(7L)
                .contentType(FollowSubscription.CONTENT_COMIC)
                .lastCatalogHash("stale-hash")
                .build();
    }

    @Test
    void comicFollowShouldOnlyFetchNewChapters() {
        when(articleRepository.findById(7L)).thenReturn(Optional.of(article));
        when(workerClient.comicCatalog(eq("1126286141063041024"), any()))
                .thenReturn(comicCatalog("1001", "1002"));
        // 本地已有 1001，只有 1002 是新增
        NovelChapter existing = NovelChapter.builder().id(11L).articleId(7L).sourceId("1001").build();
        when(chapterRepository.findByArticleIdOrderByChapterNoAsc(7L)).thenReturn(List.of(existing));
        CrawlerTask task = CrawlerTask.builder().id(88L).build();
        when(taskService.createTask(any(CrawlerTaskCreateRequest.class))).thenReturn(task);

        Map<String, Object> result = service.check(subscription, "follow-test", null);

        ArgumentCaptor<CrawlerTaskCreateRequest> captor = ArgumentCaptor.forClass(CrawlerTaskCreateRequest.class);
        verify(taskService).createTask(captor.capture());
        CrawlerTaskCreateRequest request = captor.getValue();
        assertEquals("comic", request.getContentType());
        assertEquals(CrawlerTask.TaskType.CRAWL_DETAIL, request.getTaskType());
        assertEquals(List.of("1002"), request.getOptions().get("comicChapterIds"),
                "漫画追更只能把新增话下发给 worker，否则整本重抓会重复上传图片");
        assertEquals(1, result.get("newItems"));
    }

    @Test
    void novelFollowShouldNotSendComicChapterIds() {
        article.setContentType(NovelArticle.CONTENT_NOVEL);
        subscription.setContentType(FollowSubscription.CONTENT_NOVEL);
        when(articleRepository.findById(7L)).thenReturn(Optional.of(article));
        when(workerClient.catalog(eq("1126286141063041024"), any()))
                .thenReturn(novelCatalog("c1", "c2"));
        when(chapterRepository.findByArticleIdOrderByChapterNoAsc(7L)).thenReturn(List.of());
        when(taskService.createTask(any(CrawlerTaskCreateRequest.class)))
                .thenReturn(CrawlerTask.builder().id(89L).build());

        service.check(subscription, "follow-test", null);

        ArgumentCaptor<CrawlerTaskCreateRequest> captor = ArgumentCaptor.forClass(CrawlerTaskCreateRequest.class);
        verify(taskService).createTask(captor.capture());
        assertNull(captor.getValue().getOptions().get("comicChapterIds"),
                "小说追更不应带漫画话白名单");
    }

    private static Map<String, Object> comicCatalog(String... chapterIds) {
        Map<String, Object> catalog = new LinkedHashMap<>();
        catalog.put("comicId", "1126286141063041024");
        catalog.put("title", "测试漫画");
        catalog.put("chapters", chapterList(chapterIds));
        return catalog;
    }

    private static com.synccloud.filesync.dto.UaaWorkerCatalog novelCatalog(String... chapterIds) {
        com.synccloud.filesync.dto.UaaWorkerCatalog catalog = new com.synccloud.filesync.dto.UaaWorkerCatalog();
        catalog.setNovelId("1126286141063041024");
        catalog.setTitle("测试小说");
        List<com.synccloud.filesync.dto.UaaWorkerCatalog.Chapter> chapters = new java.util.ArrayList<>();
        int no = 0;
        for (String id : chapterIds) {
            no++;
            com.synccloud.filesync.dto.UaaWorkerCatalog.Chapter chapter = new com.synccloud.filesync.dto.UaaWorkerCatalog.Chapter();
            chapter.setChapterId(id);
            chapter.setChapterNo(no);
            chapters.add(chapter);
        }
        catalog.setChapters(chapters);
        return catalog;
    }

    private static List<Map<String, Object>> chapterList(String... chapterIds) {
        List<Map<String, Object>> chapters = new java.util.ArrayList<>();
        int no = 0;
        for (String id : chapterIds) {
            no++;
            Map<String, Object> chapter = new LinkedHashMap<>();
            chapter.put("chapterId", id);
            chapter.put("chapterNo", no);
            chapter.put("title", "第 " + no + " 话");
            chapters.add(chapter);
        }
        return chapters;
    }
}
