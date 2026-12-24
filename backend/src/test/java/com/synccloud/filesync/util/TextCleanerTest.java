package com.synccloud.filesync.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class TextCleanerTest {

    @Test
    void cleanShouldStripNulButKeepLayout() {
        String raw = "第一段\u0000内容\n第二段\t结尾";
        assertEquals("第一段内容\n第二段\t结尾", TextCleaner.clean(raw));
    }

    @Test
    void cleanShouldReturnSameInstanceWhenNothingToFix() {
        String raw = "正常正文\n第二行";
        assertSame(raw, TextCleaner.clean(raw));
    }

    @Test
    void cleanShouldHandleNullAndEmpty() {
        assertNull(TextCleaner.clean(null));
        assertEquals("", TextCleaner.clean(""));
        assertEquals("", TextCleaner.clean("\u0000\u0000"));
    }
}
