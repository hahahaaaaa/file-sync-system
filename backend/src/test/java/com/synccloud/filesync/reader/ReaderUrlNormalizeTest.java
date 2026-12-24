package com.synccloud.filesync.reader;

import com.synccloud.filesync.reader.service.ReaderEngineOnlineReadService;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 回归：目录返回相对章节地址时，正文接口必须能补全成同源绝对 URL。 */
class ReaderUrlNormalizeTest {

    @Test
    void rootRelativeChapterUrlShouldResolve() {
        assertEquals("https://www.wcshuba.com/read/4367/5698964.html",
                ReaderEngineOnlineReadService.absoluteUrl(
                        "/read/4367/5698964.html", "https://www.wcshuba.com"));
    }

    @Test
    void pathRelativeChapterUrlShouldResolve() {
        assertEquals("https://www.wcshuba.com/book/read/1.html",
                ReaderEngineOnlineReadService.absoluteUrl(
                        "read/1.html", "https://www.wcshuba.com/book/4367.html"));
    }

    @Test
    void absoluteUrlShouldStayUntouched() {
        String url = "https://other.example.com/read/1.html";
        assertEquals(url, ReaderEngineOnlineReadService.absoluteUrl(url, "https://www.wcshuba.com"));
    }

    @Test
    void invalidBaseShouldKeepOriginal() {
        assertEquals("/read/1.html",
                ReaderEngineOnlineReadService.absoluteUrl("/read/1.html", "not a url"));
    }
}
