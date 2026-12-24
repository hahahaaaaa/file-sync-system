package com.synccloud.filesync.service;

import com.synccloud.filesync.dto.NovelReadingProgressDTO;
import com.synccloud.filesync.dto.NovelReadingProgressUpdateRequest;
import com.synccloud.filesync.entity.NovelArticle;
import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.entity.NovelReadingProgress;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.NovelArticleRepository;
import com.synccloud.filesync.repository.NovelChapterRepository;
import com.synccloud.filesync.repository.NovelReadingProgressRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NovelReadingProgressServiceTest {
    @Mock
    private NovelReadingProgressRepository progressRepository;
    @Mock
    private NovelArticleRepository articleRepository;
    @Mock
    private NovelChapterRepository chapterRepository;

    @Test
    void saveProgressShouldPersistByUserAndArticle() {
        NovelArticle article = NovelArticle.builder()
                .id(10L)
                .title("小说")
                .author("作者")
                .build();
        NovelChapter chapter = NovelChapter.builder()
                .id(21L)
                .articleId(10L)
                .chapterNo(3)
                .title("第三章")
                .contentHash("server-hash")
                .build();
        NovelReadingProgress saved = NovelReadingProgress.builder()
                .userId(7L)
                .articleId(10L)
                .chapterId(21L)
                .chapterNo(3)
                .progressPercent(new BigDecimal("42.35"))
                .paragraphIndex(8)
                .paragraphOffset(0)
                .contentHash("client-hash")
                .build();

        when(articleRepository.findById(10L)).thenReturn(Optional.of(article));
        when(chapterRepository.findById(21L)).thenReturn(Optional.of(chapter));
        when(progressRepository.findByUserIdAndArticleId(7L, 10L)).thenReturn(Optional.empty());
        when(progressRepository.save(any(NovelReadingProgress.class))).thenReturn(saved);

        NovelReadingProgressUpdateRequest request = new NovelReadingProgressUpdateRequest();
        request.setChapterId(21L);
        request.setProgressPercent(new BigDecimal("42.345"));
        request.setParagraphIndex(8);
        request.setContentHash("client-hash");

        NovelReadingProgressDTO result = createService().saveProgress(7L, 10L, request);

        ArgumentCaptor<NovelReadingProgress> captor = ArgumentCaptor.forClass(NovelReadingProgress.class);
        verify(progressRepository).save(captor.capture());
        assertEquals(7L, captor.getValue().getUserId());
        assertEquals(10L, captor.getValue().getArticleId());
        assertEquals(21L, captor.getValue().getChapterId());
        assertEquals(3, captor.getValue().getChapterNo());
        assertEquals(new BigDecimal("42.35"), captor.getValue().getProgressPercent());
        assertEquals("client-hash", captor.getValue().getContentHash());
        assertEquals(21L, result.getChapterId());
    }

    @Test
    void saveProgressShouldRejectChapterFromAnotherArticle() {
        NovelArticle article = NovelArticle.builder().id(10L).title("小说").build();
        NovelChapter chapter = NovelChapter.builder()
                .id(21L)
                .articleId(99L)
                .chapterNo(1)
                .title("第一章")
                .build();

        when(articleRepository.findById(10L)).thenReturn(Optional.of(article));
        when(chapterRepository.findById(21L)).thenReturn(Optional.of(chapter));

        NovelReadingProgressUpdateRequest request = new NovelReadingProgressUpdateRequest();
        request.setChapterId(21L);

        assertThrows(BusinessException.class, () -> createService().saveProgress(7L, 10L, request));
    }

    private NovelReadingProgressService createService() {
        return new NovelReadingProgressService(progressRepository, articleRepository, chapterRepository,
                new com.synccloud.filesync.service.NovelCrawlHistoryService(
                        org.mockito.Mockito.mock(com.synccloud.filesync.repository.NovelCrawlHistoryRepository.class)));
    }
}
