package io.legado.app.help

import java.io.File

/**
 * G20: 内核宿主环境注入点。
 *
 * 上游 reader-server 的 io.legado 内核通过 `com.htmake.reader.init.appCtx.cacheDir`
 * 反向依赖 Spring/Vert.x Web 层；并入 file-sync-system 后 Web 层整体不迁入，
 * 改由 backend 适配层在启动时调用 [init] 注入缓存目录。
 * 内核本身不依赖 Spring，也不反向依赖 com.synccloud.*。
 */
object ReaderEnv {

    @Volatile
    private var cacheDirValue: String =
        System.getProperty("java.io.tmpdir") + File.separator + "reader-engine-cache"

    /** 阅读缓存根目录，所有 readFile/deleteFile/importScript 的相对路径都以此为根。 */
    @JvmStatic
    fun cacheDir(): String = cacheDirValue

    @JvmStatic
    fun init(cacheDir: String) {
        if (cacheDir.isBlank()) return
        cacheDirValue = cacheDir
        runCatching { File(cacheDirValue).mkdirs() }
    }

    /**
     * G23: 引擎 HTTP 分支的出口代理，由 backend 适配层按 rule 站点解析后，
     * 在独立线程池的当前线程内设置。用 ThreadLocal 而不是全局单例，避免
     * 多个书源并发抓取时互相串代理；浏览器渲染回退分支不走这里（G37）。
     */
    private val proxyOverride = ThreadLocal<String?>()

    @JvmStatic
    fun setProxy(proxy: String?) {
        if (proxy.isNullOrBlank()) proxyOverride.remove() else proxyOverride.set(proxy)
    }

    @JvmStatic
    fun proxy(): String? = proxyOverride.get()

    @JvmStatic
    fun clearProxy() {
        proxyOverride.remove()
    }
}
