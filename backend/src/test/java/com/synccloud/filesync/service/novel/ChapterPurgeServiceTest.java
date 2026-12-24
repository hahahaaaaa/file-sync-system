package com.synccloud.filesync.service.novel;

import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.media.MediaGarbageCollectService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ChapterPurgeServiceTest {
    private final JdbcTemplate db = mock(JdbcTemplate.class);
    private final ChapterPurgeService service = new ChapterPurgeService(db, mock(MediaGarbageCollectService.class));
    private final Map<Long, Long> pairs = Map.of(2L, 1L);

    @BeforeEach
    void setup() {
        when(db.queryForMap(anyString(), eq(5L), eq(2L), eq(1L))).thenReturn(Map.of(
                "source_site", "pixiv", "source_id", "chapter", "chapter_no", 1, "content_hash", "hash"));
        when(db.update(startsWith("DELETE FROM novel_chapter "), eq(2L), eq(5L))).thenReturn(1);
    }

    @Test
    void confirmedPairsMigrateLinksWithoutGuessingAmongBooks() {
        when(db.queryForList(anyString(), eq(5L), eq(5L))).thenReturn(List.of(
                Map.of("site_code", "pixiv", "source_id", "a"),
                Map.of("site_code", "pixiv", "source_id", "b")));
        assertEquals(1, service.purge(5L, pairs, true));
        verify(db).update(startsWith("UPDATE novel_chapter_source "), eq(1L), eq(2L));
        verify(db, never()).update(contains("INSERT INTO novel_chapter_source"), any(Object[].class));
    }

    @Test
    void missingBookRequiresExplicitConfirmation() {
        assertThrows(BusinessException.class, () -> service.purge(5L, pairs, false));
        assertEquals(1, service.purge(5L, pairs, true));
    }

    @Test
    void confirmedPairsStillRejectConflictingLink() {
        when(db.queryForList(anyString(), eq(5L), eq(5L))).thenReturn(List.of(
                Map.of("site_code", "pixiv", "source_id", "a")));
        assertThrows(BusinessException.class, () -> service.purge(5L, pairs, true));
        verify(db).update(contains("INSERT INTO novel_chapter_source"), eq("pixiv"), eq("a"), eq("chapter"), eq(1L));
        verify(db, never()).update(startsWith("DELETE FROM novel_chapter "), eq(2L), eq(5L));
    }
}
