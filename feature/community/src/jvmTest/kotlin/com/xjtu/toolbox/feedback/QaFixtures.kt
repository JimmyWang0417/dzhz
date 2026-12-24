package com.xjtu.toolbox.feedback

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// 预期结果独立维护，不读取生产词典。public 组节选自 https://api.dzhz.top/feedback/public-qa，
// ranking 和 windows 只使用公开标题，其余测试场景包含合成数据。
private inline fun <reified T> fixture(name: String): T {
    val stream = checkNotNull(QaSearchTest::class.java.getResourceAsStream("/feedback/$name.json")) { name }
    return Json.decodeFromString<T>(stream.bufferedReader(Charsets.UTF_8).use { it.readText() })
}

@Serializable
internal data class DictionaryCases(val aliasPairs: List<List<String>>, val queryParts: List<PartsCase>)

@Serializable
internal data class PartsCase(val query: String, val drafting: Boolean, val expected: List<List<String>>)

internal val dictionaryCases by lazy { fixture<DictionaryCases>("qa-dictionary") }

@Serializable
private data class Example(val question: String, val answer: String)

@Serializable
private data class SearchCases(
    val questions: Map<String, Example>,
    val sets: Map<String, List<String>>,
    val cases: Map<String, List<SearchCase>>,
)

@Serializable
private data class SearchCase(
    val items: String,
    val query: String,
    val mode: String = "search",
    val order: List<String>? = null,
    val first: String? = null,
    val contains: String? = null,
    val terms: List<String> = emptyList(),
    val titleSpan: List<Int>? = null,
    val answerSpan: List<Int>? = null,
    val pinyinSpan: List<Int>? = null,
    val noLiteralHighlight: Boolean = false,
    val prefix: String = "",
    val repeat: Int = 0,
    val logLines: Int = 0,
    val before: String = "",
    val after: String = "",
    val suffix: String = "",
) {
    // 只展开重复段，避免在 JSON 里手写上千行日志。
    fun input(): String {
        if (logLines == 0) return prefix.repeat(repeat) + query
        fun log(label: String) = (1..logLines).joinToString(" ") { "$label$it" }
        return "${log(before)} $query ${log(after)} $suffix"
    }
}

private val searchCases by lazy { fixture<SearchCases>("qa-search") }
private val questions by lazy {
    searchCases.questions.mapValues { (_, item) -> FeedbackPublicQa(item.question, item.answer) }
}

internal fun checkSearchCases(group: String) {
    val cases = searchCases.cases.getValue(group)
    assertTrue(cases.isNotEmpty(), group)
    for (case in cases) {
        val ids = searchCases.sets[case.items] ?: listOf(case.items)
        val input = ids.map(questions::getValue)
        val modes = when (case.mode) {
            "both" -> listOf(false, true)
            "search" -> listOf(false)
            "draft" -> listOf(true)
            else -> error("未知测试模式 ${case.mode}")
        }
        for (drafting in modes) {
            val context = "$group · ${case.query} · drafting=$drafting"
            val hits = searchQa(case.input(), input, drafting)
            val results = hits.map { it.qa }
            when {
                case.order != null -> assertEquals(case.order.map(questions::getValue), results, context)
                case.first != null -> assertEquals(questions.getValue(case.first), results.firstOrNull(), context)
                case.contains != null -> assertTrue(questions.getValue(case.contains) in results, context)
                else -> error("缺少预期结果 $context")
            }
            if (hits.isEmpty()) continue
            val hit = hits.first()
            assertTrue(hit.terms.containsAll(case.terms), context)
            val title = hit.qa.question
            fun span(pair: List<Int>) = listOf(pair[0]..pair[1])
            case.titleSpan?.let { assertEquals(span(it), qaHighlights(title, hit.terms, true), context) }
            case.answerSpan?.let { assertEquals(span(it), qaHighlights(hit.qa.answer, hit.terms, false), context) }
            case.pinyinSpan?.let { assertEquals(span(it), qaHighlights(title, listOf(case.query), true), context) }
            if (case.noLiteralHighlight) assertTrue(qaHighlights(title, hit.terms, false).isEmpty(), context)
        }
    }
}
