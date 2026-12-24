package com.synccloud.filesync.reader;

import io.legado.app.help.ReaderScriptGuard;
import io.legado.app.help.ReaderSsrfGuard;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** G24: Rhino 沙箱与 SSRF 拦截的行为验证（不需要网络与浏览器）。 */
class ReaderEngineGuardTest {

    @Test
    void instructionLimitShouldMatchA13() {
        assertEquals(50_000_000, ReaderScriptGuard.INSTRUCTION_LIMIT);
    }

    @Test
    void scriptGuardShouldBlockReflectionAndScriptImport() {
        assertThrows(IllegalArgumentException.class,
                () -> ReaderScriptGuard.checkScript("importScript('http://evil/x.js')"));
        assertThrows(IllegalArgumentException.class,
                () -> ReaderScriptGuard.checkScript("java.lang.Runtime.getRuntime()"));
        assertThrows(IllegalArgumentException.class,
                () -> ReaderScriptGuard.checkScript("Packages.java.io.File"));
    }

    @Test
    void scriptGuardShouldAllowPlainRuleExpressions() {
        assertDoesNotThrow(() -> ReaderScriptGuard.checkScript("result.replace(/\\s/g, '')"));
        assertDoesNotThrow(() -> ReaderScriptGuard.checkScript("java.ajax(url)"));
    }

    @Test
    void ssrfGuardShouldBlockInternalAndMetadataAddresses() {
        assertThrows(IllegalArgumentException.class, () -> ReaderSsrfGuard.assertSafe("http://127.0.0.1/admin"));
        assertThrows(IllegalArgumentException.class, () -> ReaderSsrfGuard.assertSafe("http://192.168.1.6/api"));
        assertThrows(IllegalArgumentException.class, () -> ReaderSsrfGuard.assertSafe("http://169.254.169.254/latest/meta-data"));
        assertThrows(IllegalArgumentException.class, () -> ReaderSsrfGuard.assertSafe("file:///etc/passwd"));
        assertThrows(IllegalArgumentException.class, () -> ReaderSsrfGuard.assertSafe("http://localhost:8080"));
    }

    @Test
    void ssrfGuardShouldAllowPublicHttpUrls() {
        assertDoesNotThrow(() -> ReaderSsrfGuard.assertSafe("https://example.com/search?q=test"));
        assertDoesNotThrow(() -> ReaderSsrfGuard.assertSafe("http://www.qidian.com/book/123"));
    }
}
