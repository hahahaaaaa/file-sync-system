package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.client.UaaReadWorkerClient;
import com.synccloud.filesync.dto.NovelChapterImagePayload;
import com.synccloud.filesync.dto.UaaWorkerChapterContent;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.media.MediaObjectResolver;
import com.synccloud.filesync.entity.NovelArticle;
import java.util.List;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.repository.NovelArticleRepository;
import com.synccloud.filesync.repository.NovelChapterRepository;
import com.synccloud.filesync.repository.NovelContentSegmentRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/** UAA 按需入库的判定口径（md/UAA在线阅读按需入库方案.md §5.3）。 */
@ExtendWith(MockitoExtension.class)
class UaaReadServiceTest {
    @Mock
    private NovelArticleRepository articleRepository;
    @Mock
    private NovelChapterRepository chapterRepository;
    @Mock
    private NovelContentSegmentRepository segmentRepository;
    @Mock
    private UaaReadWorkerClient workerClient;
    @Mock
    private UaaChapterFetchLock chapterLock;
    @Mock
    private PlatformTransactionManager transactionManager;

    @Mock
    private com.synccloud.filesync.repository.CrawlerSiteRepository sites;
    @Mock
    private com.synccloud.filesync.service.novel.NovelWordCountService wordCounts;

    private NovelIllustrationService illustrations() {
        return new NovelIllustrationService(new MediaObjectResolver(null, new ObjectMapper()), chapterRepository,
                chapterLock, new TransactionTemplate(transactionManager), workerClient, sites,
                new NovelContentReadService(chapterRepository, segmentRepository),
                new NovelContentWriteService(segmentRepository), wordCounts);
    }

    @Mock
    private org.springframework.beans.factory.ObjectProvider<ComicService> comics;

    private UaaReadService service() {
        return new UaaReadService(
                articleRepository,
                chapterRepository,
                segmentRepository,
                new NovelContentWriteService(segmentRepository),
                workerClient,
                chapterLock,
                new ObjectMapper(),
                new TransactionTemplate(transactionManager),
                illustrations(), comics
        );
    }

    @Test
    void needsFetchShouldApplyToAnyUaaChapterWithoutContent() {
        UaaReadService service = service();
        assertTrue(service.needsFetch(article("uaa", "LAZY"), chapter("chapter-1")));
        // CRAWL 书在 UAA 更新后补出的 PENDING 壳也要能点开即读
        assertTrue(service.needsFetch(article("uaa", "CRAWL"), chapter("chapter-1")));
        assertFalse(service.needsFetch(article("sis001", "LAZY"), chapter("chapter-1")));
        assertFalse(service.needsFetch(article("uaa", "LAZY"), chapter(" ")));
    }

    @Test
    void needsFetchShouldSkipChaptersThatAlreadyHaveTextOrSegments() {
        UaaReadService service = service();
        NovelChapter withText = chapter("chapter-1");
        withText.setContentText("正文");
        assertFalse(service.needsFetch(article("uaa", "LAZY"), withText));

        NovelChapter withSegments = chapter("chapter-2");
        withSegments.setId(9L);
        when(segmentRepository.existsByChapterId(9L)).thenReturn(true);
        assertFalse(service.needsFetch(article("uaa", "LAZY"), withSegments));
        assertTrue(service.hasContent(withSegments));
    }

    /**
     * 漫画章节的正文是图片：已采集的话不能因为「没有文本」就当成未入库去在线拉取，
     * 否则每次打开都会打需要登录账号的 worker 接口，账号额度用尽时直接报「没有可用账户/额度不足」。
     */
    @Test
    void comicChaptersShouldNotBeTreatedAsMissingContent() {
        UaaReadService service = service();

        NovelChapter comicChapter = chapter("comic-chapter-1");
        comicChapter.setContentType("comic");
        comicChapter.setImageObjectKeys("[{\"objectKey\":\"media/comic-chapter/1/202611/a.webp\"}]");
        assertTrue(service.hasContent(comicChapter));
        assertFalse(service.needsFetch(article("uaa", "CRAWL"), comicChapter));

        // 连图片都没落下来（采集失败）的漫画章节也不去拉文本正文：拉了也不是漫画内容
        NovelChapter emptyComicChapter = chapter("comic-chapter-2");
        emptyComicChapter.setContentType("comic");
        assertFalse(service.needsFetch(article("uaa", "CRAWL"), emptyComicChapter));

        // article 侧标记为漫画时同样跳过
        NovelArticle comicArticle = article("uaa", "CRAWL");
        comicArticle.setContentType("comic");
        assertFalse(service.needsFetch(comicArticle, chapter("chapter-1")));
        emptyComicChapter.setContentState("PENDING");
        assertTrue(service.needsFetch(comicArticle, emptyComicChapter));
        emptyComicChapter.setImageObjectKeys("[{\"objectKey\":\"page.webp\"}]");
        assertFalse(service.needsFetch(comicArticle, emptyComicChapter));
    }

    @Test
    void restoreShouldOnlyFillMissingKeysOnceAndKeepText() {
        NovelIllustrationService service = illustrations();
        NovelArticle article = article("uaa", "CRAWL");
        NovelChapter chapter = chapter("1331981053396652033");
        String text = "开头\n\n[插图]\n尾声";
        chapter.setContentText(text);
        chapter.setContentState("READY");
        UaaWorkerChapterContent fetched = new UaaWorkerChapterContent();
        fetched.setChapterId(chapter.getSourceId());
        fetched.setLines(List.of("不同正文", "[插图]"));
        NovelChapterImagePayload image = new NovelChapterImagePayload();
        image.setOrder(1);
        image.setSourceUrl("https://example.org/a.jpg");
        fetched.setImages(List.of(image));
        when(chapterLock.tryLock(1L)).thenReturn("token");
        when(workerClient.chapter(article.getSourceId(), chapter.getSourceId(), 7L)).thenReturn(fetched);
        when(chapterRepository.lockForReaderCache(1L, 1L)).thenReturn(Optional.of(chapter));

        service.restore(article, chapter, 7L);
        service.restore(article, chapter, 7L);

        assertEquals(text, chapter.getContentText());
        assertTrue(chapter.getImageObjectKeys().contains(image.getSourceUrl()));
        verify(workerClient, times(1)).chapter(article.getSourceId(), chapter.getSourceId(), 7L);
        verify(chapterLock).unlock(1L, "token");
    }

    @Test
    void restoreShouldRejectMismatchedImageCount() {
        NovelArticle article = article("uaa", "CRAWL");
        NovelChapter chapter = chapter("42");
        UaaWorkerChapterContent fetched = new UaaWorkerChapterContent();
        fetched.setChapterId("42");
        chapter.setContentText("【插图】");
        when(chapterLock.tryLock(1L)).thenReturn("token");
        when(workerClient.chapter(article.getSourceId(), "42", null)).thenReturn(fetched);
        assertThrows(BusinessException.class, () ->
                illustrations().restore(article, chapter, null));
        verify(chapterLock).unlock(1L, "token");
    }

    @Test
    void pixivRestoreUsesChapterSiteAndSkipsAlreadyFilledChapter() {
        NovelArticle article = article("uaa", "CRAWL");
        NovelChapter chapter = chapter("123");
        chapter.setSourceSite("pixiv");
        chapter.setContentText("前[uploadedimage:4]后");
        NovelChapterImagePayload image = new NovelChapterImagePayload();
        image.setOrder(1);
        image.setSourceUrl("https://i.pximg.net/a.jpg");
        String text = "前\n[插图]\n后";
        when(sites.findByCodeAndDeletedAtIsNull("pixiv")).thenReturn(Optional.of(
                com.synccloud.filesync.entity.CrawlerSite.builder().profileId("profile").build()));
        when(chapterLock.tryLock(1L)).thenReturn("token");
        when(workerClient.pixivIllustrations("123", "profile")).thenReturn(
                new UaaReadWorkerClient.Illustrations("123", chapter.getContentText(), text, "hash", List.of(image)));
        when(chapterRepository.lockForReaderCache(1L, 1L)).thenReturn(Optional.of(chapter));
        var service = illustrations();
        service.restore(article, chapter, null);
        service.restore(article, chapter, null);
        assertEquals(text, chapter.getContentText());
        assertEquals(text, chapter.getContentMarkdown());
        assertEquals("hash", chapter.getContentHash());
        assertTrue(chapter.getImageObjectKeys().contains(image.getSourceUrl()));
        verify(workerClient, times(1)).pixivIllustrations("123", "profile");
        verify(wordCounts).recalc(1L);
    }

    @Test
    void pixivRestorePreservesEditedBody() {
        NovelChapter chapter = chapter("123");
        chapter.setContentText("修改后[pixivimage:5]");
        when(sites.findByCodeAndDeletedAtIsNull("pixiv")).thenReturn(Optional.of(
                com.synccloud.filesync.entity.CrawlerSite.builder().profileId("profile").build()));
        when(chapterLock.tryLock(1L)).thenReturn("token");
        when(workerClient.pixivIllustrations("123", "profile")).thenReturn(
                new UaaReadWorkerClient.Illustrations("123", "旧版[pixivimage:5]", "[插图]", "hash", List.of()));
        assertThrows(BusinessException.class, () -> illustrations().restore(article("pixiv", "CRAWL"), chapter, null));
        assertEquals("修改后[pixivimage:5]", chapter.getContentText());
        verify(chapterLock).unlock(1L, "token");
    }

    private NovelArticle article(String siteCode, String fetchMode) {
        NovelArticle article = new NovelArticle();
        article.setId(1L);
        article.setSiteCode(siteCode);
        article.setSourceId("1076966694439751680");
        article.setTitle("书名");
        article.setFetchMode(fetchMode);
        return article;
    }

    private NovelChapter chapter(String sourceId) {
        NovelChapter chapter = new NovelChapter();
        chapter.setId(1L);
        chapter.setArticleId(1L);
        chapter.setSourceId(sourceId);
        chapter.setChapterNo(1);
        chapter.setTitle("第 1 章");
        chapter.setContentState(UaaReadService.STATE_PENDING);
        return chapter;
    }
}
