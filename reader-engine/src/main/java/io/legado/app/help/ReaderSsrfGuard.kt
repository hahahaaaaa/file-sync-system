package io.legado.app.help

import java.net.URI

/**
 * G24: 书源脚本 ajax/connect 出站前的 SSRF / 内网 / 元数据地址拦截。
 *
 * 书源是可执行规则，脚本内的 `java.ajax(...)` 可以任意指定 URL，
 * 因此必须在真正发起网络请求之前做一次白名单式校验。
 * 这里只做字面量与 IP 段判断（不解析 DNS，避免引入额外网络行为），
 * 后端适配层在图片代理 / 浏览器回退链路上复用同一工具类。
 */
object ReaderSsrfGuard {

    private val blockedHosts = setOf(
        "localhost", "localhost.localdomain", "metadata", "metadata.google.internal",
        "instance-data", "169.254.169.254", "100.100.100.200"
    )

    private val blockedIpv4Prefixes = listOf(
        "127.", "10.", "169.254.", "0.", "192.168.", "172.16.", "172.17.",
        "172.18.", "172.19.", "172.20.", "172.21.", "172.22.", "172.23.",
        "172.24.", "172.25.", "172.26.", "172.27.", "172.28.", "172.29.",
        "172.30.", "172.31.", "::1", "fc", "fd", "fe80"
    )

    /** 校验不通过时抛 IllegalArgumentException，由适配层映射为 BLOCKED。 */
    @JvmStatic
    fun assertSafe(url: String?) {
        if (url.isNullOrBlank()) throw IllegalArgumentException("BLOCKED: 空 URL")
        val uri = runCatching { URI(url.trim()) }.getOrElse {
            throw IllegalArgumentException("BLOCKED: 非法 URL")
        }
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") {
            throw IllegalArgumentException("BLOCKED: 仅允许 http/https")
        }
        val host = (uri.host ?: throw IllegalArgumentException("BLOCKED: 缺少 host")).lowercase()
        if (host in blockedHosts || blockedIpv4Prefixes.any { host == it || host.startsWith(it) }) {
            throw IllegalArgumentException("BLOCKED: 禁止访问内网/元数据地址")
        }
        if (uri.userInfo != null) {
            throw IllegalArgumentException("BLOCKED: URL 不允许携带用户信息")
        }
    }
}
