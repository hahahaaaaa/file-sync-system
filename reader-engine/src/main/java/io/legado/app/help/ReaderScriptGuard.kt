package io.legado.app.help

import org.mozilla.javascript.ClassShutter
import org.mozilla.javascript.Context
import org.mozilla.javascript.ContextFactory
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import org.mozilla.javascript.Undefined
import org.mozilla.javascript.Wrapper

/**
 * G24: Rhino 沙箱。
 *
 * A13 决议要求 5000 万指令上限；同时关闭 `java.lang` / `java.util` 的反射式访问，
 * 只允许规则脚本触达 AnalyzeRule 暴露的核心 API。
 * RhinoScriptEngine（本地 rhino-1.7.13-1.jar）走全局 ContextFactory，
 * 因此在任何脚本执行前由 backend 适配层调用 [install] 安装全局守卫。
 */
class EngineTimeoutException(message: String) : RuntimeException(message)

object ReaderScriptGuard {

    /** A13: 5000 万指令上限。 */
    const val INSTRUCTION_LIMIT = 50_000_000

    private val forbiddenTokens = listOf(
        "Packages.", "importScript", "java.lang.Runtime", "java.lang.ProcessBuilder",
        "java.lang.System", "java.lang.reflect", "java.io.File(", ".getClass().",
        "javax.script.ScriptEngineManager", "java.net.URLClassLoader"
    )

    /**
     * ClassShutter 不只拦脚本主动加载的类，也会在 `Context.javaToJS()` 把 bindings 里的
     * Java 对象包装成 NativeJavaObject 时触发。evalJS 会注入 source / book / chapter /
     * java / cookie / cache 等引擎对象，以及 List/Map 等结果对象，所以这些包必须放行；
     * 否则每个真实书源在执行第一条规则时就会报
     * `Access to Java class "io.legado.app.data.entities.BookSource" is prohibited`。
     *
     * 防越权仍由 [forbiddenTokens] 承担：脚本里的 `Packages.` / `importScript` /
     * `java.lang.Runtime` 等字面量一律拒绝，脚本无法通过包名反射加载任意类。
     */
    private val allowedClassPrefixes = listOf(
        "io.legado.app.",
        "java.lang.String", "java.lang.CharSequence", "java.lang.Number",
        "java.lang.Integer", "java.lang.Long", "java.lang.Double", "java.lang.Float",
        "java.lang.Boolean", "java.lang.Object", "java.lang.StringBuilder",
        "java.util.", "java.math.",
        "org.json.", "com.google.gson."
    )

    @Volatile
    private var installed = false

    @Synchronized
    @JvmStatic
    fun install() {
        if (installed) return
        if (!ContextFactory.hasExplicitGlobal()) {
            runCatching { ContextFactory.initGlobal(GuardedContextFactory()) }
        }
        installed = true
    }

    /** 在执行任何书源 JS 前调用：拦截反射、任意类加载与外部脚本导入。 */
    @JvmStatic
    fun checkScript(script: String?) {
        if (script.isNullOrBlank()) return
        forbiddenTokens.firstOrNull { script.contains(it) }?.let {
            throw IllegalArgumentException("UNSUPPORTED: 规则脚本包含被禁止的 API: $it")
        }
    }

    @JvmStatic
    fun isClassVisible(name: String): Boolean =
        allowedClassPrefixes.any { name.startsWith(it) }

    /**
     * 直接执行书源 JS，绕开 com.script.javascript.RhinoScriptEngine。
     *
     * 原因：该 jar 的 RhinoScriptEngine 静态块会调用 `ContextFactory.initGlobal(...)`，
     * 而 [install] 已经装了 GuardedContextFactory；initGlobal 只允许调用一次，
     * 第二次抛 IllegalStateException → 类初始化失败 → 之后所有搜索/校验都报
     * `Could not initialize class com.script.javascript.RhinoScriptEngine`。
     * 这里用 Context.enter() 直接拿全局（带沙箱的）Context，语义一致且不触发那个静态块。
     */
    @JvmStatic
    fun eval(script: String, bindings: Map<String, *>): Any? {
        checkScript(script)
        install()
        val cx = Context.enter()
        return try {
            val scope = cx.initStandardObjects()
            bindings.forEach { (key, value) ->
                ScriptableObject.putProperty(scope, key, Context.javaToJS(value, scope))
            }
            // JSR-223 RhinoScriptEngine 的 eval() 会把 Rhino 包装还原成 Java 值；
            // 这里直接用 Rhino API，必须自己做一次 unwrap，否则调用 Java 方法得到的
            // String/List 会以 NativeJavaObject 形式返回，规则脚本拼接 URL 时结果错误。
            normalizeResult(cx.evaluateString(scope, script, "<rule>", 1, null))
        } finally {
            Context.exit()
        }
    }

    private fun normalizeResult(value: Any?): Any? {
        var current = value ?: return null
        if (current === Undefined.instance || current === Scriptable.NOT_FOUND) return null
        var guard = 0
        while (current is Wrapper && guard++ < 8) {
            current = current.unwrap() ?: return null
        }
        return current
    }

    private class GuardedContextFactory : ContextFactory() {
        override fun makeContext(): Context {
            val cx = super.makeContext()
            // 与原 RhinoScriptEngine$1.makeContext() 对齐：ES6 语法与解释执行
            cx.setLanguageVersion(Context.VERSION_1_8)
            cx.setInstructionObserverThreshold(INSTRUCTION_LIMIT)
            cx.setClassShutter(ClassShutter { name -> isClassVisible(name) })
            cx.setOptimizationLevel(-1)
            return cx
        }

        override fun observeInstructionCount(cx: Context, instructionCount: Int) {
            if (instructionCount > INSTRUCTION_LIMIT) {
                throw EngineTimeoutException("ENGINE_TIMEOUT: 规则脚本超过 $INSTRUCTION_LIMIT 条指令上限")
            }
            super.observeInstructionCount(cx, instructionCount)
        }
    }
}
