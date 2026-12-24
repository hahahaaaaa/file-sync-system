package com.synccloud.filesync.service.novel;

import com.synccloud.filesync.entity.NovelArticle;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.NovelArticleRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ChapterDeleteServiceTest {
    private final NovelWordCountService words = mock(NovelWordCountService.class);
    private final NovelArticleRepository books = mock(NovelArticleRepository.class);
    private final JdbcTemplate db = new JdbcTemplate(new DriverManagerDataSource(
            "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1"));
    private final com.synccloud.filesync.media.MediaGarbageCollectService cleanup =
            mock(com.synccloud.filesync.media.MediaGarbageCollectService.class);
    private final ChapterDeleteService service = new ChapterDeleteService(books, words, new NamedParameterJdbcTemplate(db), cleanup);

    @BeforeEach
    void setup() {
        when(books.lockArticle(5L)).thenReturn(Optional.of(new NovelArticle()));
        db.execute("""
                create table novel_chapter(id bigint primary key, article_id bigint, chapter_no int, sequence_no int,
                    content_hash varchar, source_id varchar, merged_into_id bigint);
                insert into novel_chapter values (1,5,7,1,'a','a',null),(2,5,8,2,'b','b',null),
                    (3,5,1,3,'c','c',null),(4,6,1,1,'d','d',null);
                create table novel_reading_progress(article_id bigint,chapter_id bigint,chapter_no int,content_hash varchar,
                    paragraph_index int, paragraph_offset int, progress_percent int, finished_at timestamp, updated_at timestamp);
                insert into novel_reading_progress(article_id,chapter_id) values (5,2);
                create table novel_bookmark(article_id bigint,chapter_id bigint);
                insert into novel_bookmark values (5,2),(5,3);
                create table novel_chapter_source(chapter_id bigint);
                insert into novel_chapter_source values (2);
                create table novel_content_segment(chapter_id bigint);
                insert into novel_content_segment values (2);
                create table novel_crawl_history(chapter_id bigint);
                insert into novel_crawl_history values (2);
                """);
    }

    @Test
    void removesOnlySelectedAndResumesAtNextChapterAcrossVolumes() {
        assertEquals(2, service.deleteSelected(5L, List.of(1L,2L,2L)));
        assertEquals(3L, db.queryForObject("select chapter_id from novel_bookmark", Long.class));
        assertEquals(3L, db.queryForObject("select chapter_id from novel_reading_progress where chapter_no=1 and paragraph_index=0", Long.class));
        assertEquals(1, db.queryForObject("select sequence_no from novel_chapter where id=3", Integer.class));
        assertNull(db.queryForObject("select chapter_id from novel_crawl_history", Long.class));
        for (String table : List.of("novel_chapter_source", "novel_content_segment"))
            assertEquals(0, db.queryForObject("select count(*) from " + table, Integer.class));
        verify(cleanup).deletingChapters(5L, java.util.Set.of(1L, 2L));
        verify(words).recalc(5L);
    }

    @Test
    void rejectsForeignAndStaleIdsBeforeDeleting() {
        assertThrows(BusinessException.class, () -> service.deleteSelected(5L, List.of(2L,4L)));
        assertThrows(BusinessException.class, () -> service.deleteSelected(5L, List.of(2L,99L)));
        assertThrows(BusinessException.class, () -> service.deleteSelected(5L, List.of()));
        assertEquals(4, db.queryForObject("select count(*) from novel_chapter", Integer.class));
    }

    @Test
    void fallsBackToPreviousThenClearsProgressForEmptyBook() {
        db.execute("drop table novel_bookmark");
        service.deleteSelected(5L, List.of(2L,3L));
        assertEquals(1L, db.queryForObject("select chapter_id from novel_reading_progress", Long.class));
        service.deleteSelected(5L, List.of(1L));
        assertEquals(0, db.queryForObject("select count(*) from novel_reading_progress", Integer.class));
    }
}
