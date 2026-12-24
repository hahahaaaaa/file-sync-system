package io.legado.app.help.http

import okhttp3.OkHttpClient
import java.util.Collections

/**
 * G21: 代理 OkHttpClient 缓存。
 *
 * 上游 HttpHelper 用无上限、无过期的 ConcurrentHashMap 按代理字符串缓存 client，
 * 长时间运行会随书源代理漂移持续累积连接池。这里改为 LRU + TTL 的有界缓存；
 * 按 A13 保留 unsafeSSLSocketFactory 与关闭 hostname 校验，不改 TLS 策略。
 */
object HttpClientCache {

    const val MAX_ENTRIES = 64
    const val TTL_MILLIS = 10 * 60 * 1000L

    private data class CacheEntry(val client: OkHttpClient, val createdAt: Long)

    private val entries: MutableMap<String, CacheEntry> = Collections.synchronizedMap(
        object : LinkedHashMap<String, CacheEntry>(MAX_ENTRIES, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CacheEntry>?): Boolean =
                size > MAX_ENTRIES
        }
    )

    @JvmStatic
    fun get(key: String): OkHttpClient? = synchronized(entries) {
        val entry = entries[key] ?: return null
        if (System.currentTimeMillis() - entry.createdAt > TTL_MILLIS) {
            entries.remove(key)
            return null
        }
        entry.client
    }

    @JvmStatic
    fun put(key: String, client: OkHttpClient) {
        synchronized(entries) { entries[key] = CacheEntry(client, System.currentTimeMillis()) }
    }

    @JvmStatic
    fun clear() {
        synchronized(entries) { entries.clear() }
    }
}
