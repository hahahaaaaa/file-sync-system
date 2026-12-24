package io.legado.app.bridge

import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.RssSource
import io.legado.app.model.DebugLog
import io.legado.app.model.Debugger
import io.legado.app.model.analyzeRule.RuleData
import io.legado.app.model.rss.RssParserByRule
import io.legado.app.model.webBook.WebBook
import io.legado.app.utils.GSON
import kotlinx.coroutines.runBlocking
import java.util.function.Consumer

/**
 * G33: RSS 规则解析与书源调试的 Java 友好门面。
 *
 * 内核里的 Rss / Debugger 都是 Kotlin suspend / 函数类型 API，backend（Java）
 * 无法直接调用。这里统一用 @JvmStatic 包一层，返回 Gson JSON 字符串，
 * 日志通过 java.util.function.Consumer 逐条回调，供 backend 的 SseEmitter 推送。
 * 与 ReaderEngineFacade 一样，本文件不反向依赖 com.synccloud.*。
 */
object ReaderExtraFacade {

    /**
     * 用 legado 的 RssParserByRule 解析一段已抓取的 RSS/网页内容。
     *
     * @param sourceJson legado RssSource JSON；为空时按「标准 RSS/Atom 默认规则」构造
     * @param sortUrl    本次实际请求的 URL，同时用作文章 origin 兜底
     * @param body       已抓取的响应体（网络请求由 backend 侧发起，便于统一走 SSRF 校验）
     * @param sink       调试日志回调，可为空
     * @return {"articles":[{title,link,origin,sort,pubDate,description,content,image}],"nextUrl":""}
     */
    @JvmStatic
    fun rssArticles(sourceJson: String?, sortUrl: String, body: String?, sink: Consumer<String>?): String {
        val source = parseRssSource(sourceJson, sortUrl)
        val debugLog: DebugLog? = sink?.let { consumer ->
            object : DebugLog {
                override fun log(sourceUrl: String?, msg: String?, isHtml: Boolean) {
                    if (!msg.isNullOrBlank()) consumer.accept(msg)
                }

                override fun log(message: String) {
                    consumer.accept(message)
                }
            }
        }
        val result = RssParserByRule.parseXML(
            source.sourceName.ifBlank { sortUrl },
            source.sortUrl?.takeIf { it.isNotBlank() } ?: sortUrl,
            body, source, RuleData(), debugLog
        )
        val articles = result.first.map { article ->
            mapOf(
                "title" to article.title,
                "link" to article.link,
                "origin" to article.origin,
                "sort" to article.sort,
                "pubDate" to (article.pubDate ?: ""),
                "description" to (article.description ?: ""),
                "content" to (article.content ?: ""),
                "image" to (article.image ?: "")
            )
        }
        return GSON.toJson(mapOf("articles" to articles, "nextUrl" to (result.second ?: "")))
    }

    /** 判断一段 RssSource JSON 是否配置了自定义列表规则，供 backend 决定走内核还是默认解析。 */
    @JvmStatic
    fun hasCustomRssRule(sourceJson: String?): Boolean {
        if (sourceJson.isNullOrBlank() || !sourceJson.trim().startsWith("{")) return false
        val source = runCatching { GSON.fromJson(sourceJson, RssSource::class.java) }.getOrNull()
        return source != null && !source.ruleArticles.isNullOrBlank()
    }

    /**
     * 跑一次书源调试（search / info / toc / content 四阶段由 Debugger 按 key 前缀自动分派）。
     * 每条日志实时回调给 sink，返回值是最终状态字符串（OK 或 FAILED: 原因）。
     */
    @JvmStatic
    fun debugBookSource(sourceJson: String, key: String, sink: Consumer<String>): String {
        val source = BookSource.fromJson(sourceJson).getOrThrow()
        val debugger = Debugger { msg -> sink.accept(msg) }
        return runBlocking {
            runCatching {
                debugger.startDebug(WebBook(source, false), key)
                "OK"
            }.getOrElse { "FAILED: ${it.message ?: it.javaClass.simpleName}" }
        }
    }

    private fun parseRssSource(json: String?, sortUrl: String): RssSource {
        if (!json.isNullOrBlank() && json.trim().startsWith("{")) {
            val parsed = runCatching { GSON.fromJson(json, RssSource::class.java) }.getOrNull()
            if (parsed != null) {
                if (parsed.sourceUrl.isBlank()) parsed.sourceUrl = sortUrl
                if (parsed.sourceName.isBlank()) parsed.sourceName = sortUrl
                return parsed
            }
        }
        return RssSource().apply {
            sourceUrl = sortUrl
            sourceName = sortUrl
        }
    }
}
