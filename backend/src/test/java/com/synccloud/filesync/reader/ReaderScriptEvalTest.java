package com.synccloud.filesync.reader;

import io.legado.app.data.entities.BookSource;
import io.legado.app.help.ReaderScriptGuard;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 回归：修复 `Could not initialize class com.script.javascript.RhinoScriptEngine` 后，
 * 规则脚本必须能在 GuardedContextFactory 沙箱里真实执行，而不只是编译通过。
 */
class ReaderScriptEvalTest {

    @Test
    void simpleExpressionShouldEvaluate() {
        Object result = ReaderScriptGuard.eval("1 + 2", Map.of());
        assertNotNull(result);
        assertEquals(3.0, ((Number) result).doubleValue(), 0.0001);
    }

    @Test
    void bindingsShouldBeVisibleToScript() {
        Map<String, Object> bindings = new HashMap<>();
        bindings.put("baseUrl", "https://example.com");
        Object result = ReaderScriptGuard.eval("baseUrl + '/search'", bindings);
        assertEquals("https://example.com/search", String.valueOf(result));
    }

    @Test
    void forbiddenApiShouldBeRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> ReaderScriptGuard.eval("java.lang.Runtime.getRuntime()", Map.of()));
    }

    /** 真实书源规则会把 source(BookSource) 等引擎实体注入 bindings，包装不能被 ClassShutter 拦住。 */
    @Test
    void engineEntityBindingShouldBeWrappable() {
        BookSource source = new BookSource();
        source.setBookSourceName("测试书源");
        Map<String, Object> bindings = new HashMap<>();
        bindings.put("source", source);
        Object result = ReaderScriptGuard.eval("source.getBookSourceName()", bindings);
        assertEquals("测试书源", String.valueOf(result));
    }

    /** 规则结果常以 JDK 集合回传，同样经过 javaToJS 包装。 */
    @Test
    void jdkCollectionBindingShouldBeWrappable() {
        Map<String, Object> bindings = new HashMap<>();
        bindings.put("result", new ArrayList<>(List.of("剑来", "雪中悍刀行")));
        Object result = ReaderScriptGuard.eval("result.get(0)", bindings);
        assertEquals("剑来", String.valueOf(result));
    }
}
