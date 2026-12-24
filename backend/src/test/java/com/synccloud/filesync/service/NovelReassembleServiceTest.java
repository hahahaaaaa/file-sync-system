package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.entity.NovelArticle;
import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.*;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class NovelReassembleServiceTest {
    @Test
    void requireCurrentPreviewAndKeepAtLeastOneChapter() {
        var articles = mock(NovelArticleRepository.class);
        var chapters = mock(NovelChapterRepository.class);
        var reads = mock(NovelContentReadService.class);
        var progress = mock(NovelReadingProgressRepository.class);
        var service = new NovelReassembleService(articles, chapters, mock(NovelContentSegmentRepository.class),
                progress, mock(NovelMergeLogRepository.class), reads, mock(NovelDedupeService.class), new ObjectMapper());
        when(articles.findById(1L)).thenReturn(Optional.of(NovelArticle.builder().id(1L).build()));
        var rows = new ArrayList<NovelChapter>();
        for (int i = 1; i <= 20; i++) {
            rows.add(NovelChapter.builder().id((long)i).sourceId("123_c" + i).chapterNo(i)
                    .wordCount(2L).contentText("简介").build());
        }
        when(chapters.findByArticleIdOrderByChapterNoAsc(1L)).thenReturn(rows);
        when(reads.fillChapterContent(any())).thenAnswer(inv -> inv.getArgument(0));
        assertEquals(true, service.preview(1L).get("blocked"));
        assertThrows(BusinessException.class, () -> service.reassemble(1L, "invalid"));
        var last = NovelChapter.builder().id(21L).chapterNo(21).contentText("保留正文").build();
        rows.add(last);
        var preview = service.preview(1L);
        assertEquals(false, preview.get("blocked"));
        rows.get(0).setContentText("变更");
        assertThrows(BusinessException.class, () -> service.reassemble(1L, (String) preview.get("previewId")));
        rows.get(0).setContentState("PENDING");
        assertEquals(true, service.preview(1L).get("blocked"));
        verify(chapters, never()).deleteAll(anyList());
        rows.get(0).setContentState("READY");
        service.reassemble(1L, (String) service.preview(1L).get("previewId"));
        assertEquals(1, last.getChapterNo());
        assertEquals(21, last.getSourceChapterNo());
        verify(progress).syncChapterNoByArticleId(1L);
    }
}
