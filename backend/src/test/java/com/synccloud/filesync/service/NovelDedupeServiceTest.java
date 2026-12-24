package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.entity.CrawlerSite;
import com.synccloud.filesync.entity.NovelArticle;
import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.repository.CrawlerSiteRepository;
import com.synccloud.filesync.repository.NovelArticleFavoriteRepository;
import com.synccloud.filesync.repository.NovelArticleRepository;
import com.synccloud.filesync.repository.NovelArticleTagRepository;
import com.synccloud.filesync.repository.NovelChapterRepository;
import com.synccloud.filesync.repository.NovelContentSegmentRepository;
import com.synccloud.filesync.repository.NovelDedupeIgnoreRepository;
import com.synccloud.filesync.repository.NovelMergeLogRepository;
import com.synccloud.filesync.repository.NovelReadingProgressRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/**
 * 书级排重与按章合并的判定规则（§B3.5、§B3.6）。
 */
@ExtendWith(MockitoExtension.class)
class NovelDedupeServiceTest {
    @Mock
    private NovelArticleRepository articleRepository;
    @Mock
    private NovelChapterRepository chapterRepository;
    @Mock
    private NovelContentSegmentRepository segmentRepository;
    @Mock
    private NovelArticleFavoriteRepository favoriteRepository;
    @Mock
    private NovelReadingProgressRepository progressRepository;
    @Mock
    private NovelArticleTagRepository articleTagRepository;
    @Mock
    private NovelMergeLogRepository mergeLogRepository;
    @Mock
    private CrawlerSiteRepository siteRepository;
    @Mock
    private NovelDedupeIgnoreRepository ignoreRepository;

    private NovelDedupeService service;

    @BeforeEach
    void setUp() {
        service = new NovelDedupeService(articleRepository, chapterRepository, segmentRepository,
                favoriteRepository, progressRepository, articleTagRepository,
                mergeLogRepository, ignoreRepository, siteRepository, new ObjectMapper(),
                new com.synccloud.filesync.service.novel.ChapterMatcher(chapterRepository, null),
                org.mockito.Mockito.mock(com.synccloud.filesync.media.MediaGarbageCollectService.class));
    }

    @Test
    void migrateShouldKeepFavoriteAndRedirectProgressFromDroppedChapter() {
        var favorite = com.synccloud.filesync.entity.NovelArticleFavorite.builder().userId(1L).articleId(2L).build();
        var progress = com.synccloud.filesync.entity.NovelReadingProgress.builder().userId(1L).articleId(2L)
                .chapterId(20L).paragraphIndex(42).contentHash("old").build();
        when(favoriteRepository.findByArticleId(2L)).thenReturn(List.of(favorite));
        when(progressRepository.findByArticleId(1L)).thenReturn(List.of());
        when(progressRepository.findByArticleId(2L)).thenReturn(List.of(progress));
        service.migrateUserData(1L, 2L, java.util.Map.of(20L, chapter(3, "保留章", "new", "READY", 40)));
        assertEquals(1L, favorite.getArticleId());
        assertEquals(1L, progress.getArticleId());
        assertEquals(3L, progress.getChapterId());
        assertEquals(3, progress.getChapterNo());
        assertEquals(0, progress.getParagraphIndex());
        assertEquals("new", progress.getContentHash());
        org.mockito.Mockito.verify(favoriteRepository).save(favorite);
        org.mockito.Mockito.verify(progressRepository).save(progress);
    }

    @Test
    void newerProgressShouldReplaceOldRowWithoutLosingPositionForIdenticalText() {
        var old = com.synccloud.filesync.entity.NovelReadingProgress.builder().userId(4L).articleId(1L)
                .chapterId(3L).lastReadAt(java.time.LocalDateTime.of(2026, 1, 1, 0, 0)).build();
        var recent = com.synccloud.filesync.entity.NovelReadingProgress.builder().userId(4L).articleId(2L)
                .chapterId(9L).contentHash("same").paragraphIndex(12)
                .lastReadAt(java.time.LocalDateTime.of(2026, 2, 1, 0, 0)).build();
        when(progressRepository.findByArticleId(1L)).thenReturn(List.of(old));
        when(progressRepository.findByArticleId(2L)).thenReturn(List.of(recent));
        when(progressRepository.findByUserIdAndArticleId(4L, 1L)).thenReturn(java.util.Optional.of(old));
        service.migrateUserData(1L, 2L, java.util.Map.of(9L, chapter(3, "第三章", "same", "READY", 40)));
        var order = org.mockito.Mockito.inOrder(progressRepository);
        order.verify(progressRepository).delete(old);
        order.verify(progressRepository).flush();
        order.verify(progressRepository).save(recent);
        assertEquals(1L, recent.getArticleId());
        assertEquals(3L, recent.getChapterId());
        assertEquals(12, recent.getParagraphIndex());
    }

    private NovelChapter chapter(int no, String title, String hash, String state, long words) {
        return NovelChapter.builder()
                .id((long) no)
                .chapterNo(no)
                .title(title)
                .contentHash(hash)
                .contentState(state)
                .wordCount(words)
                .build();
    }

    @Test
    void comparisonUsesSamePlanAndRejectsChangedOrWhitelistedGroups() {
        when(articleRepository.findById(1L)).thenReturn(Optional.of(
                NovelArticle.builder().id(1L).siteCode("uaa").bookKey("book").build()));
        when(articleRepository.findById(2L)).thenReturn(Optional.of(
                NovelArticle.builder().id(2L).siteCode("uaa").bookKey("book").build()));
        var first = chapter(1, "原章", "a", "READY", 100);
        when(chapterRepository.findByArticleIdOrderByChapterNoAsc(1L)).thenReturn(List.of(first));
        when(chapterRepository.findByArticleIdOrderByChapterNoAsc(2L)).thenReturn(List.of(
                chapter(2, "相同正文", "a", "READY", 80),
                chapter(3, "独有一", "b", "READY", 70),
                chapter(4, "独有二", "c", "READY", 90),
                chapter(5, "独有三", "d", "READY", 95)));
        var result = service.mergeArticleInto(1L, 2L, true);
        assertTrue(result.blocked());
        assertEquals(0.25, result.coverage());
        var page = service.compare(1L, 2L, result.chapterVersion(), 1, false);
        assertEquals(4, page.total());
        assertEquals("DROP", page.rows().get(0).action());
        assertEquals("content_hash", page.rows().get(0).reason());
        assertEquals(3, service.compare(1L, 2L, result.chapterVersion(), 1, true).total());
        first.setContentHash("changed");
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> service.compare(1L, 2L, result.chapterVersion(), 1, false));
        when(ignoreRepository.existsById("book")).thenReturn(true);
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> service.compare(1L, 2L, result.chapterVersion(), 1, false));
    }

    @Test
    void coverageShouldCountHashAndNormalizedTitleMatches() {
        List<NovelChapter> existing = List.of(
                chapter(1, "第1章 因果与交易", "h1", "READY", 1000),
                chapter(2, "第2章 因果与交易续", "h2", "READY", 1000),
                chapter(3, "第3章 夜色", "h3", "READY", 1000));
        List<NovelDedupeService.IncomingChapter> incoming = List.of(
                new NovelDedupeService.IncomingChapter(1, "第01章 因果与交易", null),
                new NovelDedupeService.IncomingChapter(2, "第2章 因果与交易续", ""),
                new NovelDedupeService.IncomingChapter(3, "第3章 夜色", "h3"),
                new NovelDedupeService.IncomingChapter(4, "第4章 全新章节", "h4"));

        // 前 3 章都能匹配（标题归一化 / hash），第 4 章是新增
        assertEquals(0.75, NovelDedupeService.coverage(incoming, existing), 0.0001);
    }

    @Test
    void chooseCanonicalShouldPreferMoreChaptersThenWordsThenPriority() {
        NovelArticle many = NovelArticle.builder().id(1L).siteCode("uaa").build();
        NovelArticle fat = NovelArticle.builder().id(2L).siteCode("sis001").build();
        NovelArticle thin = NovelArticle.builder().id(3L).siteCode("pixiv").build();

        NovelDedupeService.ArticleStat canonical = NovelDedupeService.chooseCanonical(List.of(
                new NovelDedupeService.ArticleStat(thin, 5, 1000, 30),
                new NovelDedupeService.ArticleStat(fat, 20, 9000, 20),
                new NovelDedupeService.ArticleStat(many, 20, 9000, 10)));
        assertEquals(1L, canonical.article().getId());
    }

    @Test
    void decideSkipShouldSkipWhenCoverageHighAndPriorityLower() {
        NovelArticle existing = NovelArticle.builder()
                .id(3781L).siteCode("uaa").title("爱与欲的年华").build();
        when(articleRepository.findByBookKeyAndIdNotOrderByIdAsc("k", -1L)).thenReturn(List.of(existing));
        when(chapterRepository.findByArticleIdOrderByChapterNoAsc(3781L)).thenReturn(List.of(
                chapter(1, "第1章", "h1", "READY", 100),
                chapter(2, "第2章", "h2", "READY", 100)));
        when(siteRepository.findById("sis001")).thenReturn(Optional.of(CrawlerSite.builder().code("sis001").dedupePriority(20).build()));
        when(siteRepository.findById("uaa")).thenReturn(Optional.of(CrawlerSite.builder().code("uaa").dedupePriority(10).build()));

        NovelDedupeService.SkipDecision decision = service.decideSkip("k", "sis001", List.of(
                new NovelDedupeService.IncomingChapter(1, "第1章", "h1"),
                new NovelDedupeService.IncomingChapter(2, "第2章", "h2")));

        assertTrue(decision.skip());
        assertEquals(3781L, decision.matchedArticleId());
        assertEquals(1.0, decision.coverage(), 0.0001);
    }

    @Test
    void decideSkipShouldNotSkipWhenOurSiteHasHigherPriority() {
        NovelArticle existing = NovelArticle.builder().id(2L).siteCode("pixiv").build();
        when(articleRepository.findByBookKeyAndIdNotOrderByIdAsc("k", -1L)).thenReturn(List.of(existing));
        when(chapterRepository.findByArticleIdOrderByChapterNoAsc(2L)).thenReturn(List.of(
                chapter(1, "第1章", "h1", "READY", 100),
                chapter(2, "第2章", "h2", "READY", 100)));
        when(siteRepository.findById("uaa")).thenReturn(Optional.of(CrawlerSite.builder().code("uaa").dedupePriority(10).build()));
        when(siteRepository.findById("pixiv")).thenReturn(Optional.of(CrawlerSite.builder().code("pixiv").dedupePriority(30).build()));

        NovelDedupeService.SkipDecision decision = service.decideSkip("k", "uaa", List.of(
                new NovelDedupeService.IncomingChapter(1, "第1章", "h1"),
                new NovelDedupeService.IncomingChapter(2, "第2章", "h2")));

        assertFalse(decision.skip(), "本站优先级更高时应抓取后按章择优，而不是整本跳过");
    }

    @Test
    void decideSkipShouldNotSkipLowCoverage() {
        NovelArticle existing = NovelArticle.builder().id(3L).siteCode("uaa").build();
        when(articleRepository.findByBookKeyAndIdNotOrderByIdAsc("k", -1L)).thenReturn(List.of(existing));
        when(chapterRepository.findByArticleIdOrderByChapterNoAsc(3L)).thenReturn(List.of(
                chapter(1, "第1章", "h1", "READY", 100)));
        when(siteRepository.findById("sis001")).thenReturn(Optional.of(CrawlerSite.builder().code("sis001").dedupePriority(20).build()));

        NovelDedupeService.SkipDecision decision = service.decideSkip("k", "sis001", List.of(
                new NovelDedupeService.IncomingChapter(1, "第1章", "h1"),
                new NovelDedupeService.IncomingChapter(2, "第2章", "h2"),
                new NovelDedupeService.IncomingChapter(3, "第3章", "h3"),
                new NovelDedupeService.IncomingChapter(4, "第4章", "h4")));

        assertFalse(decision.skip());
    }

    @Test
    void decideSkipShouldIgnoreSameSiteDuplicates() {
        NovelArticle existing = NovelArticle.builder().id(4L).siteCode("sis001").build();
        when(articleRepository.findByBookKeyAndIdNotOrderByIdAsc("k", -1L)).thenReturn(List.of(existing));

        NovelDedupeService.SkipDecision decision = service.decideSkip("k", "sis001",
                List.of(new NovelDedupeService.IncomingChapter(1, "第1章", "h1")));

        assertFalse(decision.skip());
    }

    @Test
    void decideSkipShouldRespectL4Whitelist() {
        when(ignoreRepository.existsById("k")).thenReturn(true);

        NovelDedupeService.SkipDecision decision = service.decideSkip("k", "sis001",
                List.of(new NovelDedupeService.IncomingChapter(1, "第1章", "h1")));

        assertFalse(decision.skip(), "L4 白名单里的书不应被整本跳过");
    }

    @Test
    void mergeBookKeyShouldSkipWhitelistedGroup() {
        when(ignoreRepository.existsById("k")).thenReturn(true);

        assertTrue(service.mergeBookKey("k", false).isEmpty(), "白名单组不应参与合并");
    }

    @Test
    void decideSkipShouldDoNothingWithoutBookKey() {
        assertFalse(service.decideSkip(null, "uaa", List.of(new NovelDedupeService.IncomingChapter(1, "第1章", "h"))).skip());
        assertFalse(service.decideSkip("k", "uaa", List.of()).skip());
    }
}
