package io.legado.app.utils

import org.w3c.dom.Node
import org.w3c.dom.NodeList
import org.xml.sax.InputSource
import java.io.InputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * G20: 从上游 `com.htmake.reader.utils.Ext.kt` 下沉的两个纯工具函数。
 * CbzFile 依赖它们，但 Web 层整体不并入，故在内核包内重新提供；
 * 同时把 XML 解析加固为禁用 DTD/外部实体，避免书源包触发 XXE。
 */

fun getFileExtetion(url: String, defaultExt: String = ""): String {
    return try {
        val file = url.split("?", ignoreCase = true, limit = 2)[0].split("/").last()
        val dotPos = file.lastIndexOf('.')
        if (dotPos >= 0) file.substring(dotPos + 1) else defaultExt
    } catch (e: Exception) {
        defaultExt
    }
}

fun xml2map(source: Any): MutableMap<String, Any> {
    val result = mutableMapOf<String, Any>()
    return try {
        val factory = DocumentBuilderFactory.newInstance()
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false)
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        factory.isXIncludeAware = false
        factory.isExpandEntityReferences = false
        val builder = factory.newDocumentBuilder()
        val document = when (source) {
            is String -> builder.parse(source)
            is InputStream -> builder.parse(source)
            is InputSource -> builder.parse(source)
            else -> return result
        }
        parseNode(document.childNodes)
    } catch (e: Exception) {
        result
    }
}

fun parseNode(list: NodeList): MutableMap<String, Any> {
    val doc = mutableMapOf<String, Any>()
    for (i in 0 until list.length) {
        val node = list.item(i)
        if (node.nodeType == Node.ELEMENT_NODE) {
            val childNodes = node.childNodes
            if (childNodes.length == 1 && node.firstChild.nodeType == Node.TEXT_NODE) {
                doc[node.nodeName] = node.firstChild.nodeValue
            } else if (childNodes.length > 1) {
                doc[node.nodeName] = parseNode(childNodes)
            }
        }
    }
    return doc
}
