package com.synccloud.filesync.service;

import com.synccloud.filesync.dto.NovelContentRuleResultDTO;
import com.synccloud.filesync.dto.NovelReparseRequest;
import com.synccloud.filesync.dto.NovelReparseResultDTO;
import com.synccloud.filesync.entity.NovelArticle;
import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.entity.NovelCrawlHistory;
import com.synccloud.filesync.repository.NovelArticleRepository;
import com.synccloud.filesync.repository.NovelChapterRepository;
import com.synccloud.filesync.repository.NovelContentSegmentRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NovelReparseServiceTest {
    @Test
    void reparseChapterShouldRegenerateTextAndRecordHistory() {
        NovelArticle article = article();
        NovelChapter chapter = NovelChapter.builder()
                .id(7L)
                .articleId(52L)
                .chapterNo(1)
                .title("第一章")
                .contentHtml("<p>旧词</p>")
                .contentText("错误正文")
                .contentHash("old")
                .build();
        Fixture fixture = fixture(article, chapter);
        when(fixture.ruleService.applyContentRules("uaa", "旧词")).thenReturn(NovelContentRuleResultDTO.builder()
                .content("新词")
                .ruleVersion("v1")
                .warnings(List.of())
                .build());
        NovelReparseRequest request = new NovelReparseRequest();
        request.setPublishReaderEvent(false);

        NovelReparseResultDTO result = fixture.service.reparseChapter(52L, 7L, request);

        assertEquals(true, result.isChanged());
        assertEquals(2L, result.getNewWordCount());
        ArgumentCaptor<NovelChapter> chapterCaptor = ArgumentCaptor.forClass(NovelChapter.class);
        verify(fixture.chapterRepository).save(chapterCaptor.capture());
        assertEquals("新词", chapterCaptor.getValue().getContentText());
        ArgumentCaptor<NovelCrawlHistory> historyCaptor = ArgumentCaptor.forClass(NovelCrawlHistory.class);
        verify(fixture.historyService).record(historyCaptor.capture());
        assertEquals("REPARSE_CHAPTER", historyCaptor.getValue().getOperationType());
    }

    @Test
    void reparseChapterShouldRejectMissingHtmlWithoutFallback() {
        NovelArticle article = article();
        NovelChapter chapter = NovelChapter.builder()
                .id(7L)
                .articleId(52L)
                .chapterNo(1)
                .title("第一章")
                .contentText("正文")
                .build();
        Fixture fixture = fixture(article, chapter);

        assertThrows(IllegalArgumentException.class, () -> fixture.service.reparseChapter(52L, 7L, new NovelReparseRequest()));

        verify(fixture.chapterRepository, never()).save(any());
    }

    @Test
    void previewChapterShouldNotSaveOrRecordHistory() {
        NovelArticle article = article();
        NovelChapter chapter = NovelChapter.builder()
                .id(7L)
                .articleId(52L)
                .chapterNo(1)
                .title("第一章")
                .contentHtml("<p>正文</p>")
                .contentHash("old")
                .build();
        Fixture fixture = fixture(article, chapter);
        when(fixture.ruleService.applyContentRules("uaa", "正文")).thenReturn(NovelContentRuleResultDTO.builder()
                .content("正文")
                .warnings(List.of())
                .build());

        fixture.service.previewChapter(52L, 7L, new NovelReparseRequest());

        verify(fixture.chapterRepository, never()).save(any());
        verify(fixture.historyService, never()).record(any());
    }

    @Test
    void batchReparseShouldReturnFailureItemAndContinue() {
        NovelArticle article = article();
        NovelChapter chapter = NovelChapter.builder()
                .id(7L)
                .articleId(52L)
                .chapterNo(1)
                .title("第一章")
                .contentHtml("<p>正文</p>")
                .build();
        Fixture fixture = fixture(article, chapter);
        when(fixture.ruleService.applyContentRules("uaa", "正文")).thenReturn(NovelContentRuleResultDTO.builder()
                .content("正文")
                .warnings(List.of())
                .build());
        com.synccloud.filesync.dto.NovelBatchReparseRequest request = new com.synccloud.filesync.dto.NovelBatchReparseRequest();
        request.setArticleIds(List.of(52L, 99L));

        List<NovelReparseResultDTO> results = fixture.service.batchReparse(request);

        assertEquals(2, results.size());
        assertEquals(52L, results.get(0).getArticleId());
        assertEquals(99L, results.get(1).getArticleId());
        assertEquals(1, results.get(1).getWarnings().size());
    }

    private Fixture fixture(NovelArticle article, NovelChapter chapter) {
        NovelArticleRepository articleRepository = mock(NovelArticleRepository.class);
        NovelChapterRepository chapterRepository = mock(NovelChapterRepository.class);
        NovelContentSegmentRepository segmentRepository = mock(NovelContentSegmentRepository.class);
        NovelContentRuleService ruleService = mock(NovelContentRuleService.class);
        NovelCrawlHistoryService historyService = mock(NovelCrawlHistoryService.class);
        NovelArticleService articleService = mock(NovelArticleService.class);
        when(articleRepository.findById(52L)).thenReturn(Optional.of(article));
        when(chapterRepository.findById(7L)).thenReturn(Optional.ofNullable(chapter));
        when(chapterRepository.findByArticleIdOrderByChapterNoAsc(52L)).thenReturn(chapter == null ? List.of() : List.of(chapter));
        NovelContentReadService readService = new NovelContentReadService(chapterRepository, segmentRepository);
        NovelContentWriteService writeService = new NovelContentWriteService(segmentRepository);
        NovelReparseService service = new NovelReparseService(
                articleRepository,
                chapterRepository,
                readService,
                writeService,
                new NovelHtmlReparseProcessor(),
                ruleService,
                historyService,
                articleService);
        return new Fixture(service, chapterRepository, ruleService, historyService);
    }

    private NovelArticle article() {
        return NovelArticle.builder()
                .id(52L)
                .siteCode("uaa")
                .sourceId("novel-1")
                .sourceUrl("https://example.com/novel")
                .title("小说")
                .build();
    }

    private record Fixture(NovelReparseService service,
                           NovelChapterRepository chapterRepository,
                           NovelContentRuleService ruleService,
                           NovelCrawlHistoryService historyService) {
    }
}
