package com.synccloud.filesync.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * book_key / chapter_key 归一化样例。规则与 PostgreSQL 的 novel_book_key() /
 * novel_chapter_key() 共用同一组样例，改动必须同步迁移。
 */
class NovelBookKeysTest {

    @Test
    void bookKeyShouldIgnoreWhitespacePunctuationAndLeadingZeros() {
        assertEquals(
                NovelBookKeys.bookKey("爱与欲的年华", "Racheal"),
                NovelBookKeys.bookKey(" 爱与欲的年华 ", " racheal "));
        assertEquals(
                NovelBookKeys.bookKey("【爱与欲的年华】", "Racheal"),
                NovelBookKeys.bookKey("爱与欲的年华", "Racheal"));
    }

    @Test
    void bookKeyShouldBeNullWhenAuthorMissing() {
        assertNull(NovelBookKeys.bookKey("爱与欲的年华", null));
        assertNull(NovelBookKeys.bookKey("爱与欲的年华", "   "));
        assertNull(NovelBookKeys.bookKey("", "Racheal"));
    }

    @Test
    void bookKeyShouldSeparateTitleAndAuthor() {
        String key = NovelBookKeys.bookKey("书名", "作者");
        assertEquals("书名\u001f作者", key);
        assertNotEquals(NovelBookKeys.bookKey("书名作者", "x"), key);
    }

    @Test
    void normalizeTitleShouldStripNoiseWords() {
        assertEquals("爱与欲的年华", NovelBookKeys.normalizeTitle("爱与欲的年华 连载中"));
        assertEquals("第1章因果", NovelBookKeys.normalizeTitle("第01章 因果"));
    }

    @Test
    void chapterKeyShouldPreferMeaningfulTitle() {
        assertEquals(NovelBookKeys.chapterKey("第12章 因果与交易", 12),
                NovelBookKeys.chapterKey("第12章：因果与交易", 12));
        assertEquals(NovelBookKeys.chapterKey("第01章:因果与交易", 1),
                NovelBookKeys.chapterKey("第1章 因果与交易", 1));
    }

    @Test
    void chapterKeyShouldFallbackToChapterNumber() {
        assertEquals("no:7", NovelBookKeys.chapterKey("第7章", 7));
        assertEquals("no:7", NovelBookKeys.chapterKey(null, 7));
        assertNull(NovelBookKeys.chapterKey(null, 0));
    }

    @Test
    void chapterNumberShouldSupportChineseNumerals() {
        assertEquals(12, NovelBookKeys.chapterNumber("第12章 因果"));
        assertEquals(12, NovelBookKeys.chapterNumber("第十二章 因果"));
        assertEquals(103, NovelBookKeys.chapterNumber("第一百零三章 因果"));
        assertEquals(0, NovelBookKeys.chapterNumber("没有章号"));
    }
}
