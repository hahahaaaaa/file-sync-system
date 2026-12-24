package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.dto.NovelArticleChapterSaveRequest;
import com.synccloud.filesync.dto.NovelArticleSaveRequest;
import com.synccloud.filesync.dto.NovelArticleSummaryDTO;
import com.synccloud.filesync.dto.NovelArticleSummaryRowDTO;
import com.synccloud.filesync.dto.NovelChapterSaveRequest;
import com.synccloud.filesync.dto.NovelChapterVolumeBackfillRequest;
import com.synccloud.filesync.dto.NovelChapterSummaryDTO;
import com.synccloud.filesync.dto.CrawlerArticleSummaryDTO;
import com.synccloud.filesync.entity.NovelArticle;
import com.synccloud.filesync.entity.NovelArticleFavorite;
import com.synccloud.filesync.entity.NovelArticleTag;
import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.entity.NovelContentSegment;
import com.synccloud.filesync.entity.NovelTag;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.NovelArticleRepository;
import com.synccloud.filesync.repository.NovelArticleFavoriteRepository;
import com.synccloud.filesync.repository.NovelArticleTagRepository;
import com.synccloud.filesync.repository.NovelChapterRepository;
import com.synccloud.filesync.repository.NovelContentSegmentRepository;
import com.synccloud.filesync.repository.NovelReadingProgressRepository;
import com.synccloud.filesync.repository.NovelTagRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Arrays;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NovelArticleServiceTest {
    @Mock
    private com.synccloud.filesync.media.MediaGarbageCollectService mediaCleanup;
    @Mock
    private NovelArticleRepository articleRepository;
    @Mock
    private NovelArticleFavoriteRepository favoriteRepository;
    @Mock
    private NovelTagRepository tagRepository;
    @Mock
    private NovelArticleTagRepository articleTagRepository;
    @Mock
    private NovelChapterRepository chapterRepository;
    @Mock
    private NovelReadingProgressRepository readingProgressRepository;
    @Mock
    private NovelContentSegmentRepository segmentRepository;
    @Mock
    private UaaReadService uaaReadService;
    @Mock
    private NovelDedupeService dedupeService;

    @Mock
    private com.synccloud.filesync.reader.service.ReaderChapterDispatchService readerChapterDispatch;

    @Test
    void searchShouldAttachLatestChapterToSummary() {
        PageRequest pageable = PageRequest.of(0, 20,
                Sort.by(Sort.Order.desc("lastCrawledAt"), Sort.Order.desc("id")));
        NovelArticleSummaryRowDTO row = new NovelArticleSummaryRowDTO(
                52L,
                "uaa",
                "novel-1",
                "https://www.uaa.com/novel/intro?id=novel-1",
                null,
                null,
                "title",
                "author",
                "category",
                "intro",
                null,
                null,
                1000L,
                null,
                null,
                null,
                "novel"
        );
        NovelChapterRepository.LatestChapterView latestChapter =
                mock(NovelChapterRepository.LatestChapterView.class);
        when(latestChapter.getId()).thenReturn(9L);
        when(latestChapter.getArticleId()).thenReturn(52L);
        when(latestChapter.getSourceId()).thenReturn("chapter-9");
        when(latestChapter.getChapterNo()).thenReturn(9);
        when(latestChapter.getTitle()).thenReturn("第九章");
        when(latestChapter.getContentHash()).thenReturn("hash-9");
        when(latestChapter.getSourceUrl()).thenReturn("https://www.uaa.com/novel/chapter?id=chapter-9");
        when(latestChapter.getPornRate()).thenReturn(null);

        LocalDateTime favoritedAt = LocalDateTime.of(2026, 6, 3, 10, 0);

        when(articleRepository.searchSummaries(null, null, null, null, null, null, null, 0L, null, pageable))
                .thenReturn(new PageImpl<>(List.of(row), pageable, 1));
        when(articleTagRepository.findByArticleIdIn(List.of(52L))).thenReturn(List.of());
        when(chapterRepository.findLatestSummariesByArticleIdIn(List.of(52L))).thenReturn(List.of(latestChapter));
        when(favoriteRepository.findByUserIdAndArticleIdIn(0L, List.of(52L))).thenReturn(List.of(
                NovelArticleFavorite.builder()
                        .userId(0L)
                        .articleId(52L)
                        .favoritedAt(favoritedAt)
                        .build()
        ));

        NovelArticleService service = createService();

        Page<NovelArticleSummaryDTO> result = service.search(null, null, null, null, null, null, null, null, pageable);

        NovelChapterSummaryDTO actual = result.getContent().get(0).getLatestChapter();
        assertEquals(9L, actual.getId());
        assertEquals(52L, actual.getArticleId());
        assertEquals(9, actual.getChapterNo());
        assertEquals("第九章", actual.getTitle());
        assertEquals(true, result.getContent().get(0).isFavorite());
        assertEquals(favoritedAt, result.getContent().get(0).getFavoritedAt());
        verify(chapterRepository).findLatestSummariesByArticleIdIn(List.of(52L));
    }

    @Test
    void searchShouldPassFavoriteFilterAndResolvedUserId() {
        PageRequest pageable = PageRequest.of(0, 20,
                Sort.by(Sort.Order.desc("lastCrawledAt"), Sort.Order.desc("id")));
        when(articleRepository.searchSummaries(null, null, null, null, null, null, true, 7L, null, pageable))
                .thenReturn(Page.empty(pageable));

        Page<NovelArticleSummaryDTO> result = createService().search(null, null, null, null, null, null, true, 7L, pageable);

        assertEquals(0, result.getTotalElements());
        verify(articleRepository).searchSummaries(null, null, null, null, null, null, true, 7L, null, pageable);
    }

    @Test
    void searchSummariesShouldPrepareTextPatternForKeywordSearch() {
        PageRequest pageable = PageRequest.of(0, 20);
        Page<NovelArticleSummaryRowDTO> expected = Page.empty(pageable);
        NovelArticleRepository repository = mock(NovelArticleRepository.class, CALLS_REAL_METHODS);

        when(repository.searchSummariesByPattern(true, "%title%", null, null, null, null, null, null, null, null, null, 0L, null, pageable))
                .thenReturn(expected);

        Page<NovelArticleSummaryRowDTO> actual = repository.searchSummaries(" Title ", null, null, null, null, null, null, 0L, null, pageable);

        assertSame(expected, actual);
        verify(repository).searchSummariesByPattern(true, "%title%", null, null, null, null, null, null, null, null, null, 0L, null, pageable);
    }

    @Test
    void searchSummariesShouldUseEmptyPatternWhenKeywordIsBlank() {
        PageRequest pageable = PageRequest.of(0, 20);
        Page<NovelArticleSummaryRowDTO> expected = Page.empty(pageable);
        NovelArticleRepository repository = mock(NovelArticleRepository.class, CALLS_REAL_METHODS);

        when(repository.searchSummariesByPattern(false, "", null, null, null, null, null, null, null, null, null, 0L, null, pageable))
                .thenReturn(expected);

        Page<NovelArticleSummaryRowDTO> actual = repository.searchSummaries("   ", null, null, null, null, null, null, 0L, null, pageable);

        assertSame(expected, actual);
        verify(repository).searchSummariesByPattern(false, "", null, null, null, null, null, null, null, null, null, 0L, null, pageable);
    }

    @Test
    void saveFromWorkerShouldDeduplicateNormalizedTagsBeforeInsert() {
        NovelArticle existing = NovelArticle.builder()
                .id(52L)
                .siteCode("sis001")
                .sourceId("source-1")
                .sourceUrl("https://example.com/thread/1")
                .title("title")
                .build();
        NovelTag tag = NovelTag.builder()
                .id(2L)
                .name("Tag")
                .normalizedName("tag")
                .build();

        when(articleRepository.findBySiteCodeAndSourceId("sis001", "source-1")).thenReturn(Optional.of(existing));
        when(articleRepository.save(any(NovelArticle.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(tagRepository.findByNormalizedName("tag")).thenReturn(Optional.of(tag));
        when(articleTagRepository.findByArticleIdIn(List.of(52L))).thenReturn(List.of());

        NovelArticleService service = createService();

        NovelArticleSaveRequest request = new NovelArticleSaveRequest();
        request.setSiteCode("SIS001");
        request.setSourceId("source-1");
        request.setSourceUrl("https://example.com/thread/1");
        request.setTitle("title");
        request.setTags(List.of(" Tag ", "tag", "ＴＡＧ"));

        service.saveFromWorker(request);

        ArgumentCaptor<NovelArticleTag> linkCaptor = ArgumentCaptor.forClass(NovelArticleTag.class);
        verify(articleTagRepository).save(linkCaptor.capture());
        assertEquals(52L, linkCaptor.getValue().getArticleId());
        assertEquals(2L, linkCaptor.getValue().getTagId());

        InOrder inOrder = inOrder(articleTagRepository);
        inOrder.verify(articleTagRepository).deleteByArticleId(52L);
        inOrder.verify(articleTagRepository).flush();
        inOrder.verify(articleTagRepository).save(any(NovelArticleTag.class));
    }

    @Test
    void saveFromWorkerShouldPersistFullBodyWhenChaptersListIsEmpty() {
        NovelArticle existing = NovelArticle.builder()
                .id(52L)
                .siteCode("sis001")
                .sourceId("source-1")
                .sourceUrl("https://example.com/thread/1")
                .title("title")
                .build();
        String content = "正文".repeat(3000);

        when(articleRepository.findBySiteCodeAndSourceId("sis001", "source-1")).thenReturn(Optional.of(existing));
        when(articleRepository.existsBySiteCodeAndSourceId("sis001", "source-1")).thenReturn(true);
        when(articleRepository.save(any(NovelArticle.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(chapterRepository.findByArticleIdOrderByChapterNoAsc(52L)).thenReturn(List.of());
        when(articleTagRepository.findByArticleIdIn(List.of(52L))).thenReturn(List.of());

        NovelArticleService service = createService();
        NovelArticleSaveRequest request = new NovelArticleSaveRequest();
        request.setSiteCode("SIS001");
        request.setSourceId("source-1");
        request.setSourceUrl("https://example.com/thread/1");
        request.setTitle("title");
        request.setContentText(content);
        request.setContentMarkdown(content);
        request.setChapters(List.of());

        service.saveFromWorker(request);

        ArgumentCaptor<NovelArticle> articleCaptor = ArgumentCaptor.forClass(NovelArticle.class);
        verify(articleRepository).save(articleCaptor.capture());
        assertEquals(NovelContentWriteService.PREVIEW_LENGTH, articleCaptor.getValue().getContentText().length());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<NovelContentSegment>> segmentsCaptor = ArgumentCaptor.forClass(List.class);
        verify(segmentRepository).saveAll(segmentsCaptor.capture());
        assertEquals(content, segmentsCaptor.getValue().get(0).getContentText());
        verify(chapterRepository, never()).deleteAll(any());
    }

    @Test
    void directoryReservesGapBeforeNewChapterAndKeepsReadyBody() {
        var book = NovelArticle.builder().id(47115L).siteCode("uaa").sourceId("book").build();
        var ready = NovelChapter.builder().id(19L).articleId(47115L).sourceSite("uaa").sourceId("later")
                .sourceSeq(2).sequenceNo(2).chapterNo(2).contentText("已保存的正文").build();
        var payload = new NovelChapterVolumeBackfillRequest();
        payload.setSiteCode("uaa");
        payload.setSourceId("book");
        payload.setChapters(java.util.stream.IntStream.rangeClosed(1, 3).mapToObj(index -> {
            var item = new NovelChapterVolumeBackfillRequest.Item();
            item.setSourceId(index == 3 ? "later" : "missing-" + index);
            item.setSourceSeq(index);
            item.setChapterNo(index);
            return item;
        }).toList());
        when(articleRepository.findBySiteCodeAndSourceId("uaa", "book")).thenReturn(Optional.of(book));
        when(chapterRepository.findByArticleIdForOrdering(47115L)).thenReturn(List.of(ready));
        var service = createService();
        assertEquals(1, service.backfillChapterVolumes(payload));
        assertEquals(3, ready.getSourceSeq());
        assertEquals(3, ready.getChapterNo());
        assertEquals(3, ready.getSequenceNo());
        assertEquals(19L, ready.getId());
        assertEquals("已保存的正文", ready.getContentText());
        assertEquals(0, service.backfillChapterVolumes(payload));
        verify(wordCountService, org.mockito.Mockito.times(2)).lock(47115L);
        verify(chapterRepository).flush();
    }

    @Test
    void saveChapterFromWorkerShouldUpsertSingleChapter() {
        NovelArticle existing = NovelArticle.builder()
                .id(52L)
                .siteCode("uaa")
                .sourceId("novel-1")
                .sourceUrl("https://www.uaa.com/novel/intro?id=novel-1")
                .title("title")
                .build();

        when(articleRepository.findBySiteCodeAndSourceId("uaa", "novel-1")).thenReturn(Optional.of(existing));
        when(articleRepository.save(any(NovelArticle.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(chapterRepository.findByArticleIdAndSourceId(52L, "chapter-1")).thenReturn(Optional.empty());
        when(chapterRepository.save(any(NovelChapter.class))).thenAnswer(invocation -> invocation.getArgument(0));

        NovelArticleService service = createService();
        NovelArticleSaveRequest articleRequest = new NovelArticleSaveRequest();
        articleRequest.setSiteCode("UAA");
        articleRequest.setSourceId("novel-1");
        articleRequest.setSourceUrl("https://www.uaa.com/novel/intro?id=novel-1");
        articleRequest.setTitle("title");
        NovelChapterSaveRequest chapterRequest = new NovelChapterSaveRequest();
        chapterRequest.setSourceId("chapter-1");
        chapterRequest.setChapterNo(1);
        chapterRequest.setTitle("第一章");
        chapterRequest.setContentText("正文");
        chapterRequest.setContentHtml("<p>正文</p>");
        chapterRequest.setContentHash("hash-1");
        chapterRequest.setSourceUrl("https://www.uaa.com/novel/chapter?id=chapter-1");
        NovelArticleChapterSaveRequest request = new NovelArticleChapterSaveRequest();
        request.setArticle(articleRequest);
        request.setChapter(chapterRequest);

        NovelChapter saved = service.saveChapterFromWorker(request).chapter();

        assertEquals(52L, saved.getArticleId());
        assertEquals("chapter-1", saved.getSourceId());
        assertEquals(1, saved.getChapterNo());
        assertEquals("第一章", saved.getTitle());
        assertEquals("正文", saved.getContentText());
        verify(chapterRepository).findByArticleIdAndSourceId(52L, "chapter-1");
        verify(chapterRepository).save(any(NovelChapter.class));
    }

    @Test
    void readArticleMarkdownShouldFallbackToChapterTextWhenMarkdownMissing() {
        NovelArticle article = NovelArticle.builder()
                .id(52L)
                .siteCode("sis001")
                .sourceId("source-1")
                .sourceUrl("https://example.com/thread/1")
                .title("title")
                .contentMarkdown("预览")
                .build();
        NovelChapter chapter = NovelChapter.builder()
                .id(7L)
                .articleId(52L)
                .sourceId("source-1_ch1")
                .chapterNo(1)
                .title("第一章")
                .contentText("完整正文")
                .contentMarkdown(null)
                .build();

        when(chapterRepository.findByArticleIdOrderByChapterNoAsc(52L)).thenReturn(List.of(chapter));
        when(segmentRepository.findByArticleIdOrderBySegmentNoAsc(52L)).thenReturn(List.of());

        String markdown = createService().readContentMarkdown(article);

        assertEquals("## 第一章\n\n完整正文", markdown);
    }

    @Test
    void readArticleMarkdownShouldLoadChapterSegmentsInBulk() {
        NovelArticle article = NovelArticle.builder()
                .id(52L)
                .siteCode("sis001")
                .sourceId("source-1")
                .sourceUrl("https://example.com/thread/1")
                .title("title")
                .build();
        NovelChapter first = NovelChapter.builder()
                .id(7L)
                .articleId(52L)
                .sourceId("source-1_ch1")
                .chapterNo(1)
                .title("第一章")
                .build();
        NovelChapter second = NovelChapter.builder()
                .id(8L)
                .articleId(52L)
                .sourceId("source-1_ch2")
                .chapterNo(2)
                .title("第二章")
                .build();
        NovelContentSegment firstSegment = NovelContentSegment.builder()
                .articleId(52L)
                .chapterId(7L)
                .segmentNo(1)
                .segmentType("CHAPTER")
                .contentMarkdown("正文一")
                .build();
        NovelContentSegment secondSegment = NovelContentSegment.builder()
                .articleId(52L)
                .chapterId(8L)
                .segmentNo(1)
                .segmentType("CHAPTER")
                .contentMarkdown("正文二")
                .build();

        when(chapterRepository.findByArticleIdOrderByChapterNoAsc(52L)).thenReturn(List.of(first, second));
        when(segmentRepository.findByArticleIdOrderBySegmentNoAsc(52L)).thenReturn(List.of(firstSegment, secondSegment));

        String markdown = createService().readContentMarkdown(article);

        assertEquals("## 第一章\n\n正文一\n\n## 第二章\n\n正文二", markdown);
        verify(segmentRepository).findByArticleIdOrderBySegmentNoAsc(52L);
        verify(segmentRepository, never()).findByChapterIdOrderBySegmentNoAsc(any());
    }

    @Test
    void readContentShouldStripDuplicatedLeadingChapterTitle() {
        NovelArticle article = NovelArticle.builder()
                .id(52L)
                .siteCode("sis001")
                .sourceId("source-1")
                .sourceUrl("https://example.com/thread/1")
                .title("title")
                .build();
        NovelChapter chapter = NovelChapter.builder()
                .id(7L)
                .articleId(52L)
                .sourceId("source-1_ch1")
                .chapterNo(1)
                .title("第01章")
                .contentText("第01章\n\n正文")
                .contentMarkdown("## 第01章\n\n正文")
                .contentHtml("<h2>第01章</h2><p>正文</p>")
                .build();

        when(chapterRepository.findByArticleIdOrderByChapterNoAsc(52L)).thenReturn(List.of(chapter));

        NovelArticleService service = createService();

        assertEquals("第01章\n\n正文", service.readContentText(article));
        assertEquals("## 第01章\n\n正文", service.readContentMarkdown(article));
        assertEquals("<p>正文</p>", service.readChapterHtml(chapter));
    }

    @Test
    void saveFromWorkerShouldRejectVerificationPagePayload() {
        NovelArticleService service = createService();
        NovelArticleSaveRequest request = new NovelArticleSaveRequest();
        request.setSiteCode("SIS001");
        request.setSourceId("1001");
        request.setSourceUrl("https://sis001.com/forum/thread-1001-1-1.html");
        request.setTitle("Just a moment...");
        request.setContentText("Checking your browser before accessing sis001.com");

        assertThrows(BusinessException.class, () -> service.saveFromWorker(request));

        verify(articleRepository, never()).save(any(NovelArticle.class));
    }

    @Test
    void saveFromWorkerShouldAllowLongNormalContentContainingVerificationWord() {
        NovelArticle existing = NovelArticle.builder()
                .id(52L)
                .siteCode("sis001")
                .sourceId("source-1")
                .sourceUrl("https://example.com/thread/1")
                .title("title")
                .build();
        String content = ("这里是正常小说正文，角色提到一次安全验证，但不是验证页面。\n").repeat(80);

        when(articleRepository.findBySiteCodeAndSourceId("sis001", "source-1")).thenReturn(Optional.of(existing));
        when(articleRepository.existsBySiteCodeAndSourceId("sis001", "source-1")).thenReturn(true);
        when(articleRepository.save(any(NovelArticle.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(articleTagRepository.findByArticleIdIn(List.of(52L))).thenReturn(List.of());

        NovelArticleSaveRequest request = new NovelArticleSaveRequest();
        request.setSiteCode("SIS001");
        request.setSourceId("source-1");
        request.setSourceUrl("https://example.com/thread/1");
        request.setTitle("title");
        request.setContentText(content);
        request.setContentMarkdown(content);

        createService().saveFromWorker(request);

        verify(articleRepository).save(any(NovelArticle.class));
    }

    @Test
    void crawlerSummaryShouldReturnMetadataBySourceId() {
        NovelArticle article = NovelArticle.builder()
                .id(52L)
                .siteCode("sis001")
                .sourceId("1001")
                .sourceUrl("https://sis001.com/forum/thread-1001-1-1.html")
                .title("title")
                .metadataJson("{\"sourceUpdatedAt\":\"2026-05-07T10:30:00+08:00\",\"sourceUpdatedKind\":\"lastpost\"}")
                .build();

        when(articleRepository.findBySiteCodeAndSourceId("sis001", "1001")).thenReturn(Optional.of(article));

        CrawlerArticleSummaryDTO summary = createService().getCrawlerArticleSummary("SIS001", "1001", null);

        assertEquals(true, summary.isExists());
        assertEquals("sis001", summary.getSiteCode());
        assertEquals("2026-05-07T10:30:00+08:00", summary.getMetadata().get("sourceUpdatedAt"));
    }

    @Test
    void findExistingSourceIdsShouldNormalizeSiteAndDeduplicateIds() {
        when(articleRepository.findExistingSourceIds("sis001", List.of("1001", "1002")))
                .thenReturn(List.of("1001"));

        List<String> result = createService().findExistingSourceIds(
                "SIS001",
                Arrays.asList("1001", " ", "1002", "1001", null)
        );

        assertEquals(List.of("1001"), result);
        verify(articleRepository).findExistingSourceIds("sis001", List.of("1001", "1002"));
    }

    @Test
    void deleteArticleShouldClearFavorites() {
        NovelArticle article = NovelArticle.builder()
                .id(52L)
                .siteCode("sis001")
                .sourceId("source-1")
                .sourceUrl("https://example.com/thread/1")
                .title("title")
                .build();

        when(articleRepository.findById(52L)).thenReturn(Optional.of(article));
        when(chapterRepository.findByArticleIdOrderByChapterNoAsc(52L)).thenReturn(List.of());

        createService().deleteArticle(52L);

        verify(favoriteRepository).deleteByArticleId(52L);
        verify(readingProgressRepository).deleteByArticleId(52L);
        verify(articleRepository).delete(article);
    }

    @Test
    void deleteArticleShouldAlsoDeleteCoverAndComicChapterImages() {
        NovelArticle article = NovelArticle.builder()
                .id(77L)
                .siteCode("uaa")
                .sourceId("comic-1")
                .sourceUrl("https://www.uaa.com/comic/intro?id=comic-1")
                .title("comic")
                .coverObjectKey("media/novel-cover/77/202611/aaaa.webp")
                .build();
        NovelChapter chapter = NovelChapter.builder()
                .id(900L)
                .articleId(77L)
                .chapterNo(1)
                .imageObjectKeys("[{\"objectKey\":\"media/comic-chapter/77-900/202611/bbbb.webp\"},"
                        + "{\"objectKey\":\"media/comic-chapter/77-900/202611/cccc.webp\"}]")
                .build();
        when(articleRepository.findById(77L)).thenReturn(Optional.of(article));
        when(chapterRepository.findByArticleIdOrderByChapterNoAsc(77L)).thenReturn(List.of(chapter));

        createService().deleteArticle(77L);

        var order = org.mockito.Mockito.inOrder(mediaCleanup, chapterRepository);
        order.verify(mediaCleanup).deletingArticle(77L, article.getCoverObjectKey());
        order.verify(chapterRepository).deleteAll(List.of(chapter));
    }

    @Test
    void crawlerSummaryShouldReturnLatestUaaNovelMetadataByNovelSourceId() {
        NovelArticle older = NovelArticle.builder()
                .id(51L)
                .siteCode("uaa")
                .sourceId("chapter-1")
                .sourceUrl("https://www.uaa.com/novel/chapter?id=chapter-1")
                .title("第一章")
                .metadataJson("{\"novelSourceId\":\"novel-1\",\"sourceUpdatedAt\":\"2026-05-07T09:30:00+08:00\",\"sourceLatestChapterTitle\":\"第一章\"}")
                .build();
        NovelArticle newer = NovelArticle.builder()
                .id(52L)
                .siteCode("uaa")
                .sourceId("chapter-2")
                .sourceUrl("https://www.uaa.com/novel/chapter?id=chapter-2")
                .title("第二章")
                .metadataJson("{\"novelSourceId\":\"novel-1\",\"sourceUpdatedAt\":\"2026-05-07T10:30:00+08:00\",\"sourceLatestChapterTitle\":\"第二章\"}")
                .build();

        when(articleRepository.findTop200BySiteCodeAndMetadataJsonContainingOrderByLastCrawledAtDesc("uaa", "novel-1"))
                .thenReturn(List.of(older, newer));

        CrawlerArticleSummaryDTO summary = createService().getCrawlerArticleSummary("uaa", null, "novel-1");

        assertEquals(true, summary.isExists());
        assertEquals("chapter-2", summary.getSourceId());
        assertEquals("第二章", summary.getMetadata().get("sourceLatestChapterTitle"));
    }

    @Mock
    private NovelCrawlHistoryService crawlHistoryService;
    @Mock
    private ReaderEventPublisher readerEventPublisher;
    @Mock
    private NovelContentRuleService contentRuleService;

    @Test
    void saveChapterFromWorkerShouldRejectVerificationPageChapter() {
        NovelArticleService service = createService();
        NovelArticleSaveRequest articleRequest = new NovelArticleSaveRequest();
        articleRequest.setSiteCode("UAA");
        articleRequest.setSourceId("novel-1");
        articleRequest.setSourceUrl("https://www.uaa.com/novel/intro?id=novel-1");
        articleRequest.setTitle("小说标题");
        NovelChapterSaveRequest chapterRequest = new NovelChapterSaveRequest();
        chapterRequest.setSourceId("chapter-1");
        chapterRequest.setChapterNo(1);
        chapterRequest.setTitle("第一章");
        chapterRequest.setContentText("Please verify you are human before accessing this page.");
        chapterRequest.setSourceUrl("https://www.uaa.com/novel/chapter?id=chapter-1");
        NovelArticleChapterSaveRequest request = new NovelArticleChapterSaveRequest();
        request.setArticle(articleRequest);
        request.setChapter(chapterRequest);

        assertThrows(BusinessException.class, () -> service.saveChapterFromWorker(request));

        verify(articleRepository, never()).save(any(NovelArticle.class));
    }

    private NovelArticleChapterSaveRequest pixivSupplement() {
        NovelArticleSaveRequest article = new NovelArticleSaveRequest();
        article.setSiteCode("pixiv");
        article.setSourceId("series-9");
        article.setSourceUrl("https://example.org/series/9");
        article.setTitle("《秋辞》");
        article.setAuthor("木 子");
        NovelChapterSaveRequest chapter = new NovelChapterSaveRequest();
        chapter.setSourceId("999");
        chapter.setChapterNo(14);
        chapter.setTitle("第十四章");
        chapter.setContentText("新章正文");
        chapter.setContentHash("hash14");
        NovelArticleChapterSaveRequest one = new NovelArticleChapterSaveRequest();
        one.setArticle(article);
        one.setChapter(chapter);
        return one;
    }

    @Test
    void pixivShouldAppendToUniqueUaaBookAndKeepOriginalFields() {
        String key = com.synccloud.filesync.util.NovelBookKeys.bookKey("秋辞", "木子");
        NovelArticle main = NovelArticle.builder().id(21L).siteCode("uaa").sourceId("u1")
                .title("秋辞").author("木子").bookKey(key).build();
        when(articleRepository.findByBookKeyOrderByIdAsc(key)).thenReturn(List.of(main));
        when(articleRepository.lockArticle(21L)).thenReturn(Optional.of(main));
        when(chapterRepository.save(any())).thenAnswer(i -> i.getArgument(0));

        var supplement = pixivSupplement();
        supplement.getChapter().setPornRate(100.0);
        var result = createService().saveChapterFromWorker(supplement);
        assertTrue(result.created());
        org.junit.jupiter.api.Assertions.assertNull(result.chapter().getPornRate());
        assertEquals(21L, result.chapter().getArticleId());
        assertEquals("pixiv", result.chapter().getSourceSite());
        assertEquals(14, result.chapter().getSequenceNo());
        assertEquals("u1", main.getSourceId());
        verify(articleRepository).linkSource("pixiv", "series-9", 21L);
        verify(articleRepository, never()).save(any());
        verify(articleTagRepository, never()).deleteByArticleId(any());
    }

    @Test
    void identicalSupplementShouldOnlyRememberSourceId() {
        NovelArticle main = NovelArticle.builder().id(21L).siteCode("uaa").sourceId("u1").build();
        when(articleRepository.linkedArticleId("pixiv", "series-9")).thenReturn(Optional.of(21L));
        when(articleRepository.lockArticle(21L)).thenReturn(Optional.of(main));
        NovelChapter existing = NovelChapter.builder().id(42L).articleId(21L).sourceSite("uaa")
                .contentState("READY").contentText("新章正文").contentHash("hash14").build();
        when(chapterRepository.findByArticleIdAndContentHashAndMergedIntoIdIsNull(21L, "hash14"))
                .thenReturn(List.of(existing));
        var result = createService().saveChapterFromWorker(pixivSupplement());
        assertEquals(false, result.created());
        assertSame(existing, result.chapter());
        verify(chapterRepository).linkChapter("pixiv", "series-9", "999", 42L);
        verify(chapterRepository, never()).save(any());
    }

    @Test
    void linkedSourceShouldReturnItsOwnReadyChapterIdsAndFinalizeMainBook() {
        NovelArticle main = NovelArticle.builder().id(21L).siteCode("uaa").sourceId("u1").build();
        when(articleRepository.linkedArticleId("pixiv", "series-9")).thenReturn(Optional.of(21L));
        when(articleRepository.findById(21L)).thenReturn(Optional.of(main));
        when(chapterRepository.readySourceIds("pixiv", "series-9", 21L, "uaa")).thenReturn(List.of("999"));
        NovelArticleService service = createService();
        assertTrue(service.articleExists("pixiv", "series-9"));
        assertEquals(List.of("999"), service.findChapterSourceIds("pixiv", "series-9"));
        assertEquals(21L, service.finalizeIncrementalSave("pixiv", "series-9", true).get("articleId"));
        verify(wordCountService).recalc(21L);
    }

    @Test
    void readyLookupShouldUseBookKeyAndOnlyReturnIncomingSiteIds() {
        String key = com.synccloud.filesync.util.NovelBookKeys.bookKey("秋辞", "木子");
        NovelArticle main = NovelArticle.builder().id(21L).siteCode("uaa").bookKey(key).build();
        when(articleRepository.findByBookKeyOrderByIdAsc(key)).thenReturn(List.of(main));
        when(chapterRepository.readySourceIds("pixiv", "series-9", 21L, "uaa")).thenReturn(List.of("999"));
        assertEquals(List.of("999"), createService().findChapterSourceIds("pixiv", "series-9", "《秋辞》", "木 子"));
    }

    @Test
    void ignoredOrAmbiguousBookKeyShouldNotSkipUnverifiedChapters() {
        String key = com.synccloud.filesync.util.NovelBookKeys.bookKey("秋辞", "木子");
        when(dedupeService.isIgnored(key)).thenReturn(true, false);
        when(articleRepository.findByBookKeyOrderByIdAsc(key)).thenReturn(List.of(
                NovelArticle.builder().id(21L).siteCode("uaa").build(),
                NovelArticle.builder().id(22L).siteCode("uaa").build()));
        NovelArticleService service = createService();
        assertTrue(service.findChapterSourceIds("pixiv", "series-9", "秋辞", "木子").isEmpty());
        assertTrue(service.findChapterSourceIds("pixiv", "series-9", "秋辞", "木子").isEmpty());
        verify(chapterRepository, never()).readySourceIds(any(), any(), any(), any());
    }

    @Test
    void renamedChapterWithSameTextShouldNotBeInsertedTwice() {
        NovelArticle main = NovelArticle.builder().id(21L).siteCode("uaa").sourceId("u1").build();
        when(articleRepository.linkedArticleId("pixiv", "series-9")).thenReturn(Optional.of(21L));
        when(articleRepository.lockArticle(21L)).thenReturn(Optional.of(main));
        NovelChapter existing = NovelChapter.builder().id(42L).articleId(21L).sourceSite("uaa")
                .title("第14章").contentState("READY").contentText("新章 正文").contentHash("other").build();
        when(chapterRepository.findByArticleIdAndChapterNoAndMergedIntoIdIsNull(21L, 14))
                .thenReturn(List.of(existing));
        assertSame(existing, createService().saveChapterFromWorker(pixivSupplement()).chapter());
        verify(chapterRepository).linkChapter("pixiv", "series-9", "999", 42L);
        verify(chapterRepository, never()).save(any());
    }

    private NovelArticleService createService() {
        return createService(org.mockito.Mockito.mock(com.synccloud.filesync.media.MediaObjectResolver.class));
    }

    @Test
    void pixivChapterShouldNotReplaceBookTotalWithFirstChapterEvenBeforeFinalize() {
        NovelArticle book = NovelArticle.builder().id(21L).siteCode("pixiv").sourceId("series-9")
                .title("秋辞").wordCount(800L).build();
        when(articleRepository.findBySiteCodeAndSourceId("pixiv", "series-9")).thenReturn(Optional.of(book));
        when(articleRepository.save(any())).thenAnswer(i -> i.getArgument(0));
        when(chapterRepository.save(any())).thenAnswer(i -> i.getArgument(0));
        NovelArticleChapterSaveRequest one = pixivSupplement();
        one.getArticle().setWordCount(5L);
        createService().saveChapterFromWorker(one);
        assertEquals(800L, book.getWordCount(), "模拟重算前不应写入首章字数");
        verify(wordCountService).recalc(21L);
    }

    @Test
    void incomingPixivCollectionShouldReuseIdenticalUaaChapterAndKeepOriginalOnRetry() {
        NovelArticle book = NovelArticle.builder().id(21L).siteCode("uaa").sourceId("u1").build();
        when(articleRepository.linkedArticleId("pixiv", "series-9")).thenReturn(Optional.of(21L));
        when(articleRepository.lockArticle(21L)).thenReturn(Optional.of(book));
        NovelChapter first = NovelChapter.builder().id(51L).articleId(21L).chapterNo(1)
                .sourceSite("uaa").sourceId("u-ch1").contentState("READY").title("第一章").contentText("原文一").build();
        List<NovelChapter> rows = new java.util.ArrayList<>(List.of(first));
        when(chapterRepository.findByArticleIdAndSourceId(21L, "999")).thenAnswer(i ->
                rows.stream().filter(row -> "999".equals(row.getSourceId())).findFirst());
        when(chapterRepository.findByArticleIdOrderByChapterNoAsc(21L)).thenAnswer(i ->
                rows.stream().filter(row -> row.getMergedIntoId() == null).toList());
        when(chapterRepository.maxSourceSeq(21L, "pixiv")).thenAnswer(i -> rows.stream()
                .filter(row -> "pixiv".equals(row.getSourceSite())).mapToInt(NovelChapter::getSourceSeq).max().orElse(0));
        when(chapterRepository.save(any())).thenAnswer(i -> {
            NovelChapter row = i.getArgument(0);
            if (row.getId() == null) {
                row.setId(51L + rows.size());
                rows.add(row);
            }
            return row;
        });
        NovelArticleService service = createService();
        NovelArticleChapterSaveRequest one = pixivSupplement();
        one.getChapter().setChapterNo(1);
        one.getChapter().setTitle("1-2章");
        one.getChapter().setContentText("第1章\n原文一\n第2章\n原文二");
        one.getChapter().setVolumeTitle("卷一");
        service.saveChapterFromWorker(one);
        service.saveChapterFromWorker(one);
        assertEquals(3, rows.size(), "主站单章 + 隐藏原帖 + 补齐的第二章");
        assertEquals("原文一", first.getContentText());
        NovelChapter parent = rows.get(1);
        assertEquals(51L, parent.getMergedIntoId());
        assertEquals("collection", parent.getChapterRole());
        assertEquals(one.getChapter().getContentText(), parent.getContentText());
        NovelChapter child = rows.get(2);
        assertEquals("原文二", child.getContentText());
        assertEquals("卷一", child.getVolumeTitle());
        assertEquals(2, child.getChapterNo());
        assertEquals(3L, child.getWordCount());
        assertTrue(child.getSourceSeq() > parent.getSourceSeq());
        verify(wordCountService, org.mockito.Mockito.times(2)).recalc(21L);
    }

    private final com.synccloud.filesync.service.novel.NovelWordCountService wordCountService =
            org.mockito.Mockito.mock(com.synccloud.filesync.service.novel.NovelWordCountService.class);

    private NovelArticleService createService(com.synccloud.filesync.media.MediaObjectResolver resolver) {
        NovelContentWriteService writeService = new NovelContentWriteService(segmentRepository);
        NovelContentReadService readService = new NovelContentReadService(chapterRepository, segmentRepository);
        return new NovelArticleService(
                articleRepository,
                favoriteRepository,
                tagRepository,
                articleTagRepository,
                chapterRepository,
                readingProgressRepository,
                new ObjectMapper(),
                writeService,
                readService,
                contentRuleService,
                crawlHistoryService,
                readerEventPublisher,
                wordCountService,
                uaaReadService,
                dedupeService,
                mock(com.synccloud.filesync.service.novel.ChapterDuplicateService.class),
                readerChapterDispatch,
                resolver,
                new com.synccloud.filesync.service.novel.CollectionSplitter(chapterRepository, readService, writeService, wordCountService),
                mock(NovelIllustrationService.class), mediaCleanup
        );
    }
}
