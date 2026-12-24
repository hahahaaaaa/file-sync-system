package com.synccloud.filesync.service.novel;

import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.NovelChapterRepository;
import com.synccloud.filesync.service.NovelContentReadService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CrossSiteChapterTest {
    private final NovelChapterRepository repo = mock(NovelChapterRepository.class);
    private final NovelContentReadService reader = mock(NovelContentReadService.class);
    private final ChapterMatcher matcher = new ChapterMatcher(repo, reader);
    private final ChapterPurgeService purge = mock(ChapterPurgeService.class);
    private final NovelWordCountService words = mock(NovelWordCountService.class);
    private final ReadingOrderService order = mock(ReadingOrderService.class);
    private final org.springframework.jdbc.core.JdbcTemplate jdbc = mock(org.springframework.jdbc.core.JdbcTemplate.class);
    private final ChapterDuplicateService service = new ChapterDuplicateService(repo, matcher, order, words, purge, jdbc);
    private final String body = "清晨沿着河边散步远处的桥上有人走过".repeat(20);

    private NovelChapter chapter(long id, String site, String text) {
        var row = NovelChapter.builder().id(id).sourceId("source" + id).articleId(5L).sourceSite(site)
                .sourceSeq((int) id).chapterNo((int) id).contentState("READY").title("同名")
                .contentText(text).wordCount(text == null ? 0L : (long) text.length()).build();
        when(repo.findById(id)).thenReturn(Optional.of(row));
        return row;
    }

    @Test
    void whitelistSkipsAutomaticCleanupAndRejectsStaleChapterPairs() {
        when(jdbc.queryForObject(contains("novel_dedupe_ignore"), eq(Boolean.class), eq(5L))).thenReturn(true);
        assertEquals(0, service.process(5L, null, false, true).deleted());
        assertThrows(BusinessException.class, () -> service.process(5L, List.<Long[]>of(new Long[]{1L, 2L}), false, true));
        verifyNoInteractions(purge);
    }

    @Test
    void volumeAndChapterPrefixesDoNotCountAsTitleEvidence() {
        assertEquals("回家", ChapterMatcher.titleKey("第三卷 第二十七章：回家！"));
        assertEquals("回家", ChapterMatcher.titleKey("第２７章 回家"));
        assertNull(ChapterMatcher.titleKey("第三卷第二十七章"));
        assertNull(ChapterMatcher.titleKey("第27章"));
    }

    @Test
    void sameTitleWithLongerEditionUsesShorterCoverageInEditorAndBatch() {
        var a = chapter(1, "uaa", "甲".repeat(101));
        var b = chapter(2, "pixiv", "甲".repeat(81) + "乙".repeat(120));
        a.setTitle("第27章 回家");
        b.setTitle("第三卷第二十七章：回家");
        when(repo.findByArticleIdOrderByChapterNoAsc(5L)).thenReturn(List.of(a, b));
        assertEquals(1, service.scan(5L).size());
        for (boolean cross : List.of(true, false)) {
            var details = service.process(5L, null, true, cross).details();
            assertEquals(1, details.size());
            assertEquals(1L, details.get(0).get("keepId"));
            assertEquals("title_coverage", details.get(0).get("reason"));
            assertEquals(0.8, details.get(0).get("coverage"));
        }
        b.setContentText("甲".repeat(80) + "乙".repeat(121));
        assertEquals("title_key", service.scan(5L).get(0).reason());
        assertEquals(0, service.process(5L, null, true, false).matched());
        assertEquals(0, service.process(5L, null, true, true).matched());
        verifyNoInteractions(purge);
    }

    @Test
    void betterDifferentTitleVetoesCoverageAndNumbersAloneDoNotQualify() {
        var a = chapter(1, "uaa", "甲".repeat(101));
        var b = chapter(2, "pixiv", "甲".repeat(81) + "乙".repeat(120));
        var closer = chapter(3, "pixiv", "甲".repeat(85) + "丙".repeat(16));
        closer.setTitle("另一个标题");
        assertTrue(matcher.matchPair(List.of(a), List.of(b, closer)).isEmpty());
        a.setTitle("第1章");
        b.setTitle("第一卷第一章");
        assertTrue(matcher.matchPair(List.of(a), List.of(b)).isEmpty());
    }

    @Test
    void tieKeepsAllUaaAndRedirectsEachPixivByNumberThenOrder() {
        var first = chapter(1, "uaa", body);
        var second = chapter(2, "uaa", body);
        var p = chapter(3, "pixiv", body + "后记");
        p.setChapterNo(2);
        var q = chapter(4, "pixiv", body + "后记");
        when(repo.findByArticleIdOrderByChapterNoAsc(5L)).thenReturn(List.of(p, second, q, first));
        var preview = service.process(5L, null, true, true);
        assertEquals(2, preview.matched());
        verifyNoInteractions(purge, order, words);
        var targets = Map.of(3L, 2L, 4L, 1L);
        when(purge.purge(5L, targets, true)).thenReturn(2);
        assertEquals(2, service.process(5L, List.of(new Long[]{2L, 3L}, new Long[]{1L, 4L}), false, true).deleted());
        verify(words).lock(5L);
        verify(order).rebuild(5L);
        verify(words).recalc(5L);
    }

    @Test
    void editorMustNotDeleteTiedUaaChaptersEvenWithIdenticalHashes() {
        var one = chapter(1, "uaa", body);
        var two = chapter(2, "uaa", body);
        var p = chapter(3, "pixiv", body);
        var rows = List.of(one, two, p);
        rows.forEach(c -> c.setContentHash("same"));
        when(repo.findByArticleIdOrderByChapterNoAsc(5L)).thenReturn(rows);
        var preview = service.process(5L, null, true, false);
        assertEquals(1, preview.matched());
        assertEquals(3L, preview.details().get(0).get("duplicateId"));
    }

    @Test
    void sameTitleAndStaleOrReversedPairsDoNotAuthorizeDeletion() {
        var a = chapter(1, "uaa", body);
        var b = chapter(2, "pixiv", "其它内容".repeat(80));
        when(repo.findByArticleIdOrderByChapterNoAsc(5L)).thenReturn(List.of(a, b));
        assertEquals(0, service.process(5L, null, true, true).matched());
        assertThrows(BusinessException.class, () -> service.process(5L, List.<Long[]>of(new Long[]{1L, 2L}), false, true));
        b.setContentText(body);
        assertThrows(BusinessException.class, () -> service.process(5L, List.<Long[]>of(new Long[]{2L, 1L}), false, true));
        verifyNoInteractions(purge);
    }

    @Test
    void segmentedTextAndExactShortTextMatchButPendingAndSplitAreExcluded() {
        var a = chapter(1, "uaa", body);
        var b = chapter(2, "pixiv", null);
        when(reader.rawChapterText(b)).thenReturn(body);
        var pending = chapter(3, "pixiv", body);
        pending.setContentState("PENDING");
        var split = chapter(4, "pixiv", body);
        split.setSourceId("split:123");
        when(repo.findByArticleIdOrderByChapterNoAsc(5L)).thenReturn(List.of(a, b, pending, split));
        assertEquals(1, service.process(5L, null, true, true).matched());
        assertNull(b.getContentText());
        assertEquals(1, matcher.matchPair(List.of(chapter(5, "uaa", "完全相同")),
                List.of(chapter(6, "pixiv", "完全相同"))).size());
    }
}
