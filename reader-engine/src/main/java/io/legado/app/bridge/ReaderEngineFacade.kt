package io.legado.app.bridge

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.SearchBook
import io.legado.app.help.ReaderEnv
import io.legado.app.help.ReaderScriptGuard
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.model.webBook.BookChapterList
import io.legado.app.model.webBook.BookContent
import io.legado.app.model.webBook.BookInfo
import io.legado.app.model.webBook.BookList
import io.legado.app.model.webBook.WebBook
import io.legado.app.utils.GSON
import kotlinx.coroutines.runBlocking

/**
 * G32/G16: 供 backend Java 适配层调用的薄桥接层。
 *
 * WebBook 的四阶段方法都是 Kotlin suspend，Java 侧无法直接调用；
 * 这里用 runBlocking 包装，并且只输出简单 Map/List 的 JSON，避免把
 * Kotlin data class 的 lazy 属性暴露给 Gson。
 *
 * 浏览器回退（A5/G32）：内核 AnalyzeUrl 遇到 `{"webView": true}` 会抛
 * 「不支持webview」，这里统一转成 [WebViewRequiredException]，由 backend
 * 调用 Go worker `/internal/browser/fetch` 渲染后，再用 `*FromHtml`
 系列方法把 HTML 交回 AnalyzeRule 继续解析。
 */
class WebViewRequiredException(val targetUrl: String, val stage: String) :
    RuntimeException("WEBVIEW_REQUIRED")

object ReaderEngineFacade {

    /** backend 启动时调用：注入缓存目录并安装 Rhino 沙箱（G20/G24）。 */
    @JvmStatic
    fun install(cacheDir: String) {
        ReaderEnv.init(cacheDir)
        ReaderScriptGuard.install()
    }

    /** G23: 在引擎线程池的当前线程设置出口代理（直连传 null）；调用方必须在 finally 清理。 */
    @JvmStatic
    fun setProxy(proxy: String?) {
        ReaderEnv.setProxy(proxy)
    }

    @JvmStatic
    fun clearProxy() {
        ReaderEnv.clearProxy()
    }

    private fun source(sourceJson: String): BookSource =
        BookSource.fromJson(sourceJson).getOrThrow()

    private fun webBook(sourceJson: String): WebBook = WebBook(source(sourceJson), false)

    /** 计算某阶段真正要请求的 URL，供浏览器回退渲染使用。 */
    @JvmStatic
    fun resolveUrl(
        sourceJson: String, stage: String, keyword: String?, page: Int,
        bookUrl: String?, tocUrl: String?, chapterUrl: String?
    ): String {
        val src = source(sourceJson)
        val book = Book().apply {
            this.bookUrl = bookUrl ?: ""
            this.tocUrl = (tocUrl?.takeIf { it.isNotBlank() } ?: bookUrl) ?: ""
            this.origin = src.bookSourceUrl
            this.originName = src.bookSourceName
            this.type = src.bookSourceType
        }
        val chapter = BookChapter().apply {
            this.url = chapterUrl ?: ""
            this.bookUrl = book.bookUrl
            this.baseUrl = book.tocUrl
        }
        return when (stage.lowercase()) {
            "search" -> AnalyzeUrl(
                mUrl = src.searchUrl ?: "", key = keyword, page = page,
                baseUrl = src.bookSourceUrl, source = src,
                ruleData = SearchBook(), headerMapF = src.getHeaderMap(true)
            ).url
            "info" -> AnalyzeUrl(
                mUrl = book.bookUrl, baseUrl = src.bookSourceUrl, source = src,
                ruleData = book, headerMapF = src.getHeaderMap(true)
            ).url
            "toc" -> AnalyzeUrl(
                mUrl = book.tocUrl, baseUrl = book.bookUrl, source = src,
                ruleData = book, headerMapF = src.getHeaderMap(true)
            ).url
            else -> AnalyzeUrl(
                mUrl = chapter.url, baseUrl = book.tocUrl, source = src,
                ruleData = book, chapter = chapter, headerMapF = src.getHeaderMap(true)
            ).url
        }
    }

    private fun isWebViewRequired(t: Throwable): Boolean {
        var cursor: Throwable? = t
        while (cursor != null) {
            val msg = cursor.message.orEmpty()
            if (msg.contains("不支持webview", true) || msg.contains("webview", true)) return true
            cursor = cursor.cause
        }
        return false
    }

    private inline fun <T> withFallback(
        stage: String, sourceJson: String, keyword: String?, page: Int,
        bookUrl: String?, tocUrl: String?, chapterUrl: String?, block: () -> T
    ): T = try {
        block()
    } catch (t: Throwable) {
        if (isWebViewRequired(t)) {
            throw WebViewRequiredException(
                resolveUrl(sourceJson, stage, keyword, page, bookUrl, tocUrl, chapterUrl), stage
            )
        }
        throw t
    }

    private fun searchItems(list: List<SearchBook>): String = GSON.toJson(list.map {
        mapOf(
            "bookUrl" to it.bookUrl, "origin" to it.origin, "originName" to it.originName,
            "name" to it.name, "author" to it.author, "kind" to (it.kind ?: ""),
            "coverUrl" to (it.coverUrl ?: ""), "intro" to (it.intro ?: ""),
            "wordCount" to (it.wordCount ?: ""), "latestChapterTitle" to (it.latestChapterTitle ?: ""),
            "tocUrl" to it.tocUrl, "type" to it.type, "infoHtml" to (it.infoHtml ?: "")
        )
    })

    private fun bookInfoMap(book: Book): String = GSON.toJson(
        mapOf(
            "bookUrl" to book.bookUrl, "tocUrl" to book.tocUrl, "origin" to book.origin,
            "originName" to book.originName, "name" to book.name, "author" to book.author,
            "kind" to (book.kind ?: ""), "coverUrl" to (book.coverUrl ?: ""),
            "intro" to (book.intro ?: ""), "wordCount" to (book.wordCount ?: ""),
            "latestChapterTitle" to (book.latestChapterTitle ?: ""), "type" to book.type,
            "totalChapterNum" to book.totalChapterNum
        )
    )

    private fun chapterRefs(list: List<BookChapter>): String = GSON.toJson(list.map {
        mapOf(
            "url" to it.url, "title" to it.title, "index" to it.index,
            "isVolume" to it.isVolume, "bookUrl" to it.bookUrl, "baseUrl" to it.baseUrl,
            "tag" to (it.tag ?: ""), "resourceUrl" to (it.resourceUrl ?: "")
        )
    })

    // ---------------- 搜索 ----------------

    @JvmStatic
    fun search(sourceJson: String, keyword: String, page: Int): String =
        withFallback("search", sourceJson, keyword, page, null, null, null) {
            searchItems(runBlocking { webBook(sourceJson).searchBook(keyword, page) })
        }

    @JvmStatic
    fun searchFromHtml(
        sourceJson: String, keyword: String, page: Int, html: String, finalUrl: String
    ): String {
        val src = source(sourceJson)
        val variableBook = SearchBook()
        val analyzeUrl = AnalyzeUrl(
            mUrl = src.searchUrl ?: "", key = keyword, page = page,
            baseUrl = src.bookSourceUrl, source = src,
            ruleData = variableBook, headerMapF = src.getHeaderMap(true)
        )
        val list = BookList.analyzeBookList(
            html, src, analyzeUrl, finalUrl, variableBook, true, null
        )
        return searchItems(list)
    }

    // ---------------- 详情 ----------------

    @JvmStatic
    fun bookInfo(sourceJson: String, bookUrl: String): String =
        withFallback("info", sourceJson, null, 1, bookUrl, null, null) {
            bookInfoMap(runBlocking { webBook(sourceJson).getBookInfo(bookUrl) })
        }

    @JvmStatic
    fun bookInfoFromHtml(
        sourceJson: String, bookUrl: String, html: String, finalUrl: String
    ): String {
        val src = source(sourceJson)
        val book = Book().apply {
            this.bookUrl = bookUrl
            this.tocUrl = bookUrl
            this.origin = src.bookSourceUrl
            this.originName = src.bookSourceName
            this.type = src.bookSourceType
        }
        BookInfo.analyzeBookInfo(book, html, src, bookUrl, finalUrl, true, null)
        return bookInfoMap(book)
    }

    // ---------------- 目录 ----------------

    @JvmStatic
    fun chapterList(sourceJson: String, bookUrl: String, tocUrl: String): String =
        withFallback("toc", sourceJson, null, 1, bookUrl, tocUrl, null) {
            val book = Book().apply {
                this.bookUrl = bookUrl
                this.tocUrl = tocUrl.ifBlank { bookUrl }
            }
            chapterRefs(runBlocking { webBook(sourceJson).getChapterList(book) })
        }

    @JvmStatic
    fun chapterListFromHtml(
        sourceJson: String, bookUrl: String, tocUrl: String, html: String, finalUrl: String
    ): String {
        val src = source(sourceJson)
        val book = Book().apply {
            this.bookUrl = bookUrl
            this.tocUrl = tocUrl.ifBlank { bookUrl }
            this.type = src.bookSourceType
        }
        val list = runBlocking {
            BookChapterList.analyzeChapterList(
                book, html, src, tocUrl.ifBlank { bookUrl }, finalUrl, null
            )
        }
        return chapterRefs(list)
    }

    // ---------------- 正文 ----------------

    @JvmStatic
    fun chapterContent(
        sourceJson: String, bookUrl: String, tocUrl: String, chapterUrl: String,
        chapterTitle: String, nextChapterUrl: String?
    ): String = withFallback("content", sourceJson, null, 1, bookUrl, tocUrl, chapterUrl) {
        val src = source(sourceJson)
        val book = Book().apply {
            this.bookUrl = bookUrl
            this.tocUrl = tocUrl.ifBlank { bookUrl }
            this.type = src.bookSourceType
        }
        val chapter = BookChapter().apply {
            this.url = chapterUrl
            this.title = chapterTitle
            this.bookUrl = bookUrl
            this.baseUrl = tocUrl.ifBlank { bookUrl }
        }
        val content = runBlocking { webBook(sourceJson).getBookContent(book, chapter, nextChapterUrl) }
        GSON.toJson(mapOf("content" to content, "resourceUrl" to (chapter.resourceUrl ?: "")))
    }

    @JvmStatic
    fun chapterContentFromHtml(
        sourceJson: String, bookUrl: String, tocUrl: String, chapterUrl: String,
        chapterTitle: String, html: String, finalUrl: String, nextChapterUrl: String?
    ): String {
        val src = source(sourceJson)
        val book = Book().apply {
            this.bookUrl = bookUrl
            this.tocUrl = tocUrl.ifBlank { bookUrl }
            this.type = src.bookSourceType
        }
        val chapter = BookChapter().apply {
            this.url = chapterUrl
            this.title = chapterTitle
            this.bookUrl = bookUrl
            this.baseUrl = tocUrl.ifBlank { bookUrl }
        }
        val content = runBlocking {
            BookContent.analyzeContent(
                html, book, chapter, src, chapterUrl, finalUrl, nextChapterUrl, null
            )
        }
        return GSON.toJson(mapOf("content" to content, "resourceUrl" to (chapter.resourceUrl ?: "")))
    }
}
