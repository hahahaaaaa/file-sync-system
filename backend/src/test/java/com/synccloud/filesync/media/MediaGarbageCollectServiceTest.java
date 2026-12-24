package com.synccloud.filesync.media;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MediaGarbageCollectServiceTest {
    private final DriverManagerDataSource dataSource = new DriverManagerDataSource(
            "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
    private final JdbcTemplate db = new JdbcTemplate(dataSource);
    private final TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
    private final MediaObjectStorage storage = mock(MediaObjectStorage.class);
    private final MediaGarbageCollectService cleanup = new MediaGarbageCollectService(
            storage, new NamedParameterJdbcTemplate(db), new ObjectMapper(), new MediaStorageProperties());

    @BeforeEach
    void setup() {
        when(storage.enabled()).thenReturn(true);
        db.execute("""
                create table novel_article(id bigint, cover_object_key varchar);
                create table novel_online_shelf(cover_object_key varchar);
                create table novel_chapter(id bigint, article_id bigint, image_object_keys varchar);
                create table novel_content_segment(article_id bigint, chapter_id bigint, image_object_keys varchar);
                insert into novel_article values (5,'media/cover'), (6,'media/other');
                insert into novel_online_shelf values ('media/cover');
                insert into novel_chapter values (1,5,'[{"objectKey":"media/novel"},{"objectKey":"media/shared"},
                    {"objectKey":"media/other"},{"sourceUrl":"https://example.org/a.jpg"},{"objectKey":"outside/b"}]'),
                    (2,5,'[{"objectKey":"media/comic"},{"objectKey":"media/comic"},{"objectKey":"media/in-use"}]'),
                    (3,6,'[{"objectKey":"media/shared"}]');
                insert into novel_content_segment values (5,1,'[{"objectKey":"media/segment"}]'),
                    (6,3,'[{"objectKey":"media/in-use"}]');
                """);
    }

    @Test
    void deletesOnlyUnreferencedObjectsOnceAfterBatchCommit() {
        tx.executeWithoutResult(status -> {
            cleanup.deletingChapters(5L, Set.of(1L, 2L));
            cleanup.deletingArticle(5L, "media/cover");
            db.update("delete from novel_content_segment where article_id=5");
            db.update("delete from novel_chapter where article_id=5");
            db.update("delete from novel_article where id=5");
            verify(storage, never()).delete(anyString());
        });
        verify(storage).delete("media/novel");
        verify(storage).delete("media/comic");
        verify(storage).delete("media/segment");
        verify(storage, times(3)).delete(anyString());
    }

    @Test
    void rollbackLeavesAllFilesIntact() {
        tx.executeWithoutResult(status -> {
            cleanup.deletingChapters(5L, Set.of(2L));
            db.update("delete from novel_chapter where id=2");
            status.setRollbackOnly();
        });
        verify(storage, never()).delete(anyString());
        assertEquals(3, db.queryForObject("select count(*) from novel_chapter", Integer.class));
    }

    @Test
    void singleChapterSkipsReferencesAddedBeforeCommit() {
        tx.executeWithoutResult(status -> {
            cleanup.deletingChapters(5L, Set.of(1L));
            db.update("delete from novel_chapter where id=1");
            db.update("delete from novel_content_segment where chapter_id=1");
            db.update("insert into novel_online_shelf values ('media/novel')");
        });
        verify(storage).delete("media/segment");
        verify(storage, times(1)).delete(anyString());
    }

    @Test
    void invalidRemainingIndexPreventsDeletion() {
        tx.executeWithoutResult(status -> {
            cleanup.deletingChapters(5L, Set.of(2L));
            db.update("delete from novel_chapter where id=2");
            db.update("update novel_chapter set image_object_keys='[123]' where id=3");
        });
        verify(storage, never()).delete(anyString());
        assertEquals(2, db.queryForObject("select count(*) from novel_chapter", Integer.class));
    }

    @Test
    void failureDoesNotUndoDeletionAndOrphanCanBeRetried() {
        doThrow(new RuntimeException("offline")).doNothing().when(storage).delete("media/comic");
        tx.executeWithoutResult(status -> {
            cleanup.deletingChapters(5L, Set.of(2L));
            db.update("delete from novel_chapter where id=2");
        });
        when(storage.listAll("media/")).thenReturn(List.of("media/comic", "media/cover", "media/in-use"));
        var preview = cleanup.collect(null, true, 0);
        assertEquals(1, preview.get("orphans"));
        assertEquals(0, preview.get("deleted"));
        assertEquals(1, cleanup.collect(null, false, 1).get("deleted"));
        verify(storage, times(2)).delete("media/comic");
    }
}
