package com.synccloud.filesync.reader;

import com.synccloud.filesync.reader.service.ReaderUrlContext;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 验证 legado url,{...} 请求头参数在 bookUrl / tocUrl / chapterUrl 之间的继承。 */
class ReaderUrlContextTest {

    private static final String OPTIONS = ",{\"headers\":{\"app-version\":\"51110\"}}";
    private static final String BOOK = "https://api-bc.wtzw.com/api/v4/book/detail?&id=1" + OPTIONS;
    private static final String TOC = "https://api-ks.wtzw.com/api/v1/chapter/chapter-list?&id=1&sign=abc,";

    @Test
    void shouldSplitUrlOptionWithoutTouchingQuery() {
        assertEquals(OPTIONS, ReaderUrlContext.optionsOf(BOOK));
        assertEquals("https://api-bc.wtzw.com/api/v4/book/detail?&id=1",
                ReaderUrlContext.stripOptions(BOOK));
        assertEquals("api-bc.wtzw.com", ReaderUrlContext.hostOf(BOOK));
        assertEquals("api-ks.wtzw.com", ReaderUrlContext.hostOf(TOC));
    }

    /** 实测：tocUrl 只有孤立逗号时，继承 bookUrl 的 headers 才能解析出 1663 章目录。 */
    @Test
    void shouldInheritOptionsAndDropTrailingComma() {
        String inherited = ReaderUrlContext.inherit(TOC, BOOK);
        assertTrue(inherited.startsWith("https://api-ks.wtzw.com/api/v1/chapter/chapter-list?&id=1&sign=abc,"));
        assertTrue(inherited.endsWith("{\"app-version\":\"51110\"}}"));
        assertFalse(inherited.contains("abc,,"));
        assertTrue(ReaderUrlContext.optionsOf(inherited).length() > 0);
    }

    @Test
    void shouldKeepTargetOptionsWhenPresent() {
        String target = "https://host/toc, {\"headers\":{\"x\":\"1\"}}";
        assertEquals(target, ReaderUrlContext.inherit(target, BOOK));
        assertEquals(TOC.replace(",", ""), ReaderUrlContext.stripOptions(TOC));
        assertEquals(TOC, ReaderUrlContext.inherit(TOC, null));
    }

    @Test
    void shouldResolveRelativeUrlAndKeepOptions() {
        assertEquals("https://api-bc.wtzw.com/read/1.html",
                ReaderUrlContext.absolute("/read/1.html", BOOK));
        assertEquals("https://api-bc.wtzw.com/read/1.html" + OPTIONS,
                ReaderUrlContext.absolute("/read/1.html" + OPTIONS, BOOK));
        assertEquals(BOOK, ReaderUrlContext.absolute(BOOK, "https://other.host"));
    }
}
