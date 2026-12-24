package com.synccloud.filesync.service.novel;

import com.synccloud.filesync.entity.NovelArticle;
import com.synccloud.filesync.repository.NovelArticleRepository;
import com.synccloud.filesync.repository.NovelChapterRepository;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Query;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class NovelWordCountServiceTest {
    @Test
    void recalcUsesCurrentChapterSumOnInsertReplacementAndDeletion() {
        var books = mock(NovelArticleRepository.class);
        var chapters = mock(NovelChapterRepository.class);
        var service = new NovelWordCountService(chapters, books);
        var book = NovelArticle.builder().id(1L).wordCount(1511L).build();
        when(books.lockArticle(1L)).thenReturn(Optional.of(book));
        when(chapters.sumReadyWordCount(1L)).thenReturn(29022L, 29030L, 0L);
        for (long expected : new long[]{29022, 29030, 0}) {
            assertEquals(expected, service.recalc(1L));
            assertEquals(expected, book.getWordCount());
        }
    }

    @Test
    void previewCountsOnlyVisibleReadyPartsAndIncrementalLookupReturnsOriginalId() throws Exception {
        var ds = new SingleConnectionDataSource("jdbc:h2:mem:words;MODE=PostgreSQL", true);
        try {
            var sql = new NamedParameterJdbcTemplate(ds);
            var db = sql.getJdbcTemplate();
            db.execute("CREATE TABLE novel_article(id bigint primary key, site_code varchar, content_type varchar, word_count bigint)");
            db.execute("CREATE TABLE novel_chapter(id bigint primary key, article_id bigint, source_site varchar, source_id varchar, chapter_role varchar, content_state varchar, word_count bigint, merged_into_id bigint, content_text varchar, audio_url varchar, image_object_keys varchar)");
            db.execute("CREATE TABLE novel_content_segment(chapter_id bigint)");
            db.execute("CREATE TABLE novel_chapter_source(site_code varchar, source_id varchar, chapter_source_id varchar, chapter_id bigint)");
            db.execute("INSERT INTO novel_article VALUES (1,'pixiv','novel',100),(2,'pixiv','novel',700)");
            db.execute("""
                    INSERT INTO novel_chapter VALUES
                     (1,1,'pixiv','999','collection','READY',315,2,'backup',null,null),
                     (2,1,'pixiv','split:1:1','main','READY',100,null,'one',null,null),
                     (3,1,'pixiv','split:1:2','main','READY',200,null,null,null,null),
                     (4,1,'pixiv','other','main','READY',100,2,'duplicate',null,null),
                     (5,1,'pixiv','pending','main','PENDING',50,null,null,null,null),
                     (6,2,'pixiv','stub','main','PENDING',0,null,null,null,null)
                    """);
            db.execute("INSERT INTO novel_content_segment VALUES(3)");
            String preview = NovelChapterRepository.class.getMethod("findWordCountDifferences",
                    String.class, long.class, int.class).getAnnotation(Query.class).value();
            var params = Map.of("site", "pixiv", "afterId", 0, "batchSize", 100);
            assertEquals(List.of("1:100:300"), sql.query(preview, params,
                    (rs, i) -> rs.getLong(1) + ":" + rs.getLong(2) + ":" + rs.getLong(3)));
            String lookup = NovelChapterRepository.class.getMethod("readySourceIds",
                    String.class, String.class, Long.class, String.class).getAnnotation(Query.class).value();
            assertEquals(List.of("999"), sql.queryForList(lookup,
                    Map.of("site", "pixiv", "source", "series-9", "primarySite", "pixiv", "article", 1), String.class));
            db.update("UPDATE novel_article SET word_count=300 WHERE id=1");
            assertEquals(0, sql.queryForList(preview, params).size());
        } finally {
            ds.destroy();
        }
    }
}
