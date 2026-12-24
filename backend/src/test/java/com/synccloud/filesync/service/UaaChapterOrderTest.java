package com.synccloud.filesync.service;

import com.synccloud.filesync.dto.NovelChapterVolumeBackfillRequest.Item;
import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.repository.NovelChapterRepository;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class UaaChapterOrderTest {
    private static NovelChapter chapter(long book, String sourceId, int seq) {
        return NovelChapter.builder().articleId(book).sourceId(sourceId).sourceSite("uaa").sourceSeq(seq)
                .chapterNo(seq).title("第一章").contentText("正文" + sourceId).build();
    }

    private static Item item(String id, int seq) {
        var item = new Item();
        item.setSourceId(id);
        item.setSourceSeq(seq);
        item.setChapterNo(seq);
        return item;
    }

    @Test
    void swapsAndInsertsRespectImmediateUniqueIndex() {
        try (var factory = new Configuration().addAnnotatedClass(NovelChapter.class)
                .setProperty("hibernate.connection.url", "jdbc:h2:mem:uaa_order;MODE=PostgreSQL")
                .setProperty("hibernate.hbm2ddl.auto", "create-drop").buildSessionFactory();
             var session = factory.openSession()) {
            var tx = session.beginTransaction();
            session.createNativeMutationQuery("create unique index uk_novel_chapter_source on novel_chapter "
                    + "(article_id, source_site, source_seq)").executeUpdate();
            var repo = mock(NovelChapterRepository.class);
            doAnswer(i -> { session.flush(); return null; }).when(repo).flush();

            var a = chapter(12148, "a", 4);
            var b = chapter(12148, "b", 3);
            var hidden = chapter(12148, "old", 2);
            hidden.setMergedIntoId(9L);
            var other = chapter(12148, "other", 2);
            other.setSourceSite("pixiv");
            var rows = List.of(a, b, hidden, other);
            rows.forEach(session::persist);
            var order = List.of(item("first", 1), item("missing", 2), item("a", 3), item("b", 4));
            assertEquals(3, UaaChapterOrder.align(repo, rows, order, "uaa", false).size());
            session.flush();
            session.persist(chapter(12148, "missing", 2));
            assertTrue(UaaChapterOrder.align(repo, rows, order, "uaa", false).isEmpty());
            assertEquals(4, a.getSequenceNo(), "跨站阅读顺序应保持独立");
            assertEquals(2, other.getSourceSeq());
            assertEquals(5, hidden.getSourceSeq());
            assertEquals(9L, hidden.getMergedIntoId());

            var old = chapter(47115, "later", 2);
            session.persist(old);
            var inserted = chapter(47115, "new", 2);
            when(repo.findByArticleIdAndSourceSiteAndSourceSeq(47115L, "uaa", 2)).thenReturn(Optional.of(old));
            when(repo.maxSourceSeq(47115L, "uaa")).thenReturn(2);
            UaaChapterOrder.reserve(repo, inserted, 2);
            session.persist(inserted);
            var incoming = chapter(52, "pending", 1);
            var occupant = chapter(52, "occupied", 4);
            session.persist(incoming);
            session.persist(occupant);
            when(repo.findByArticleIdAndSourceSiteAndSourceSeq(52L, "uaa", 4)).thenReturn(Optional.of(occupant));
            UaaChapterOrder.reserve(repo, incoming, 4);
            incoming.setSourceSeq(4);
            tx.commit();
            session.clear();
            assertEquals(1, session.find(NovelChapter.class, occupant.getId()).getSourceSeq());
            assertEquals(4, session.find(NovelChapter.class, incoming.getId()).getSourceSeq());
            assertEquals(3, session.find(NovelChapter.class, a.getId()).getSourceSeq());
            assertEquals(4, session.find(NovelChapter.class, b.getId()).getSourceSeq());
            assertEquals("正文a", session.find(NovelChapter.class, a.getId()).getContentText());
            assertEquals(3, session.find(NovelChapter.class, old.getId()).getSourceSeq());
            assertEquals(2, session.find(NovelChapter.class, inserted.getId()).getSourceSeq());
        }
    }
}
