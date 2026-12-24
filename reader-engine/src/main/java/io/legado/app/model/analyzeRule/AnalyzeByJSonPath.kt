package io.legado.app.model.analyzeRule

import com.jayway.jsonpath.InvalidPathException
import com.jayway.jsonpath.JsonPath
import com.jayway.jsonpath.PathNotFoundException
import com.jayway.jsonpath.ReadContext
import mu.KotlinLogging
import java.util.*

@Suppress("RegExpRedundantEscape")
class AnalyzeByJSonPath(json: Any) {

    companion object {

        private val logger = KotlinLogging.logger {}

        fun parse(json: Any): ReadContext {
            return when (json) {
                is ReadContext -> json
                // 站点偶发返回空响应（或上一步 JS 规则产出空串）时，JsonPath.parse("") 会抛
                // IllegalArgumentException: json string can not be null or empty，直接把整个
                // 书源搜索打成失败。空内容按空对象处理，读取规则自然返回空结果。
                is String -> JsonPath.parse(if (json.isBlank()) "{}" else json) //JsonPath.parse<String>(json)
                else -> JsonPath.parse(json) //JsonPath.parse<Any>(json)
            }
        }
    }

    private var ctx: ReadContext = parse(json)

    /**
     * 规则解析失败时的可诊断日志：书源里的 JSONPath 写错（例如 `$.[i]`）以前只 printStackTrace，
     * 线上既看不出是哪条规则在失败，又会把整段堆栈刷进日志。这里只打一行，带上规则原文。
     */
    private val jsonPreview: String = when (json) {
        is String -> json.take(200).replace("\n", " ")
        else -> json.javaClass.simpleName
    }

    private fun logRuleFailure(rule: String, e: Exception) {
        // 规则本身语法错误才值得 WARN（多半是书源写错，或响应被站点换成了 challenge JSON）。
        // 注意 PathNotFoundException 继承自 InvalidPathException，它只是"这条数据没有"，
        // 一次搜索能刷上千行，必须降到 DEBUG。
        if (e is PathNotFoundException) {
            logger.debug("jsonPath 读取为空 rule={} err={}", rule.take(300), e.toString())
        } else if (e is InvalidPathException) {
            logger.warn(
                "jsonPath 规则无法解析 rule={} err={} json={}",
                rule.take(300), e.toString(), jsonPreview
            )
        } else {
            logger.debug("jsonPath 读取失败 rule={} err={}", rule.take(300), e.toString())
        }
    }

    /**
     * 改进解析方法
     * 解决阅读”&&“、”||“与jsonPath支持的”&&“、”||“之间的冲突
     * 解决{$.rule}形式规则可能匹配错误的问题，旧规则用正则解析内容含‘}’的json文本时，用规则中的字段去匹配这种内容会匹配错误.现改用平衡嵌套方法解决这个问题
     * */
    fun getString(rule: String): String? {
        if (rule.isEmpty()) return null
        var result: String
        val ruleAnalyzes = RuleAnalyzer(rule, true) //设置平衡组为代码平衡
        val rules = ruleAnalyzes.splitRule("&&", "||")

        if (rules.size == 1) {

            ruleAnalyzes.reSetPos() //将pos重置为0，复用解析器

            result = ruleAnalyzes.innerRule("{$.") { getString(it) } //替换所有{$.rule...}

            if (result.isEmpty()) { //st为空，表明无成功替换的内嵌规则

                try {

                    val ob = ctx.read<Any>(rule)
                    result = if (ob is List<*>) {
                        ob.joinToString("\n")
                    } else {
                        ob.toString()
                    }

                } catch (e: Exception) {
                    logRuleFailure(rule, e)
                }

            }

            return result

        } else {
            val textList = arrayListOf<String>()
            for (rl in rules) {
                val temp = getString(rl)
                if (!temp.isNullOrEmpty()) {
                    textList.add(temp)
                    if (ruleAnalyzes.elementsType == "||") {
                        break
                    }
                }
            }
            return textList.joinToString("\n")
        }
    }

    internal fun getStringList(rule: String): List<String> {
        val result = ArrayList<String>()
        if (rule.isEmpty()) return result
        val ruleAnalyzes = RuleAnalyzer(rule, true) //设置平衡组为代码平衡
        val rules = ruleAnalyzes.splitRule("&&", "||", "%%")

        if (rules.size == 1) {

            ruleAnalyzes.reSetPos() //将pos重置为0，复用解析器

            val st = ruleAnalyzes.innerRule("{$.") { getString(it) } //替换所有{$.rule...}

            if (st.isEmpty()) { //st为空，表明无成功替换的内嵌规则

                try {

                    val obj = ctx.read<Any>(rule) //kotlin的Any型返回值不包含null ，删除赘余 ?: return result

                    if (obj is List<*>) {

                        for (o in obj) result.add(o.toString())

                    } else {
                        result.add(obj.toString())
                    }
                } catch (e: Exception) {
                    logRuleFailure(rule, e)
                }
            } else {
                result.add(st)
            }
            return result
        } else {
            val results = ArrayList<List<String>>()
            for (rl in rules) {
                val temp = getStringList(rl)
                if (temp.isNotEmpty()) {
                    results.add(temp)
                    if (temp.isNotEmpty() && ruleAnalyzes.elementsType == "||") {
                        break
                    }
                }
            }
            if (results.size > 0) {
                if ("%%" == ruleAnalyzes.elementsType) {
                    for (i in results[0].indices) {
                        for (temp in results) {
                            if (i < temp.size) {
                                result.add(temp[i])
                            }
                        }
                    }
                } else {
                    for (temp in results) {
                        result.addAll(temp)
                    }
                }
            }
            return result
        }
    }

    internal fun getObject(rule: String): Any? {
        return try {
            ctx.read(rule)
        } catch (e: Exception) {
            logRuleFailure(rule, e)
            null
        }
    }

    internal fun getList(rule: String): ArrayList<Any>? {
        val result = ArrayList<Any>()
        if (rule.isEmpty()) return result
        val ruleAnalyzes = RuleAnalyzer(rule, true) //设置平衡组为代码平衡
        val rules = ruleAnalyzes.splitRule("&&", "||", "%%")
        if (rules.size == 1) {
            ctx.let {
                try {
                    return it.read<ArrayList<Any>>(rules[0])
                } catch (e: Exception) {
                    logRuleFailure(rules[0], e)
                }
            }
        } else {
            val results = ArrayList<ArrayList<*>>()
            for (rl in rules) {
                val temp = getList(rl)
                if (temp != null && temp.isNotEmpty()) {
                    results.add(temp)
                    if (temp.isNotEmpty() && ruleAnalyzes.elementsType == "||") {
                        break
                    }
                }
            }
            if (results.size > 0) {
                if ("%%" == ruleAnalyzes.elementsType) {
                    for (i in 0 until results[0].size) {
                        for (temp in results) {
                            if (i < temp.size) {
                                temp[i]?.let { result.add(it) }
                            }
                        }
                    }
                } else {
                    for (temp in results) {
                        result.addAll(temp)
                    }
                }
            }
        }
        return result
    }

}
