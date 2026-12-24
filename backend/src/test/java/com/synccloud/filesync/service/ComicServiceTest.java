package com.synccloud.filesync.service;

import com.synccloud.filesync.client.UaaReadWorkerClient;
import com.synccloud.filesync.entity.NovelArticle;
import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.repository.NovelArticleRepository;
import com.synccloud.filesync.repository.NovelChapterRepository;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ComicServiceTest {
    @Test
    void catalogOnlyAddsMissingChaptersWithoutFetchingImages() {
        var worker = mock(UaaReadWorkerClient.class);
        var books = mock(NovelArticleRepository.class);
        var chapters = mock(NovelChapterRepository.class);
        var service = new ComicService(worker, books, chapters, null, null, null);
        var book = NovelArticle.builder().id(5L).contentType("comic").build();
        when(books.findBySiteCodeAndSourceId("uaa", "12")).thenReturn(Optional.of(book));
        when(books.save(book)).thenReturn(book);
        when(worker.comicCatalog("12", 7L)).thenReturn(Map.of("title", "测试", "chapters",
                List.of(Map.of("chapterId", "1"), Map.of("chapterId", "2"))));
        when(chapters.findByArticleIdAndSourceId(5L, "1")).thenReturn(Optional.of(
                NovelChapter.builder().contentState("READY").build()));
        var result = service.saveCatalog("12", 7L);
        assertEquals(5L, result.get("articleId"));
        assertEquals(1, result.get("savedChapters"));
        verify(chapters).save(argThat(c -> "PENDING".equals(c.getContentState()) && "2".equals(c.getSourceId())));
        verify(worker).comicCatalog("12", 7L);
        verifyNoMoreInteractions(worker);
    }
}
