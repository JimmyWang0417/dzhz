package com.xjtu.toolbox.feedback

import com.xjtu.toolbox.home.foldWidth
import com.xjtu.toolbox.home.trimQueryEdges
import io.github.xjtudzhz.pinyin.PinyinSearch

internal fun Char?.isLatinWord() = this != null && (this in 'a'..'z' || this in '0'..'9')

// AI 不匹配 mail，404 不匹配 4040。搜索和标亮共用同样的边界。
private fun String.indexOfTerm(term: String, start: Int = 0): Int {
    var at = indexOf(term, start)
    if (!term.first().isLatinWord() && !term.last().isLatinWord()) return at
    while (at >= 0 && (
        term.first().isLatinWord() && getOrNull(at - 1).isLatinWord() ||
            term.last().isLatinWord() && getOrNull(at + term.length).isLatinWord()
    )) {
        at = indexOf(term, at + term.length)
    }
    return at
}

internal data class QaMatch(val qa: FeedbackPublicQa, val terms: List<String> = emptyList())

// 调用前已排除合法的字面命中。屏蔽单词内的同形片段，避免拼音库优先返回 Literal。
// 使用等长的非空白分隔符，保留原文下标和首字母匹配的长度限制。
private fun String.pinyinText(term: String): String =
    if (term in this) replace(term, "\u0000".repeat(term.length)) else this

private fun String.matchesTitle(term: String): Boolean {
    if (indexOfTerm(term) >= 0) return true
    if (!term.isPinyinQuery()) return false
    val kind = PinyinSearch.match(pinyinText(term), term)
    return kind == PinyinSearch.Kind.Pinyin || kind == PinyinSearch.Kind.Initials
}

private data class Ranked(val hit: QaMatch, val score: Double, val exact: Boolean)

/** 只在本地比较草稿，同一片段命中标题和回答时只计一次。 */
internal fun searchQa(query: String, items: List<FeedbackPublicQa>, drafting: Boolean = false): List<QaMatch> {
    if (query.isBlank()) return if (drafting) emptyList() else items.map { QaMatch(it) }
    val parts = queryParts(query, drafting)
    val phrase = query.foldWidth().trimQueryEdges()
    if (phrase.isEmpty()) return emptyList()
    val serviceTerm = isServiceTerm(phrase)
    if (parts.isEmpty() && (!serviceTerm || drafting)) return emptyList()
    val related = if (drafting) null else relatedService(phrase)
    val r = lexicon.ranking
    val total = parts.size.coerceAtLeast(1) * r.titleWeight
    val threshold = if (drafting) minOf(total * r.draftCoverage, r.maxDraftThreshold) else total * r.searchCoverage
    val ranked = items.mapNotNull { qa ->
        val title = qa.question.foldWidth()
        val answer = qa.answer.foldWidth()
        var score = 0.0
        val hits = mutableListOf<String>()
        for (group in parts) {
            val titles = group.filter { title.matchesTitle(it) }
            val answers = group.filter { answer.indexOfTerm(it) >= 0 }
            score += when {
                titles.isNotEmpty() -> r.titleWeight
                answers.isNotEmpty() -> r.answerWeight
                else -> 0.0
            }
            hits.addAll(titles)
            hits.addAll(answers)
        }
        // 只在同分时优先标题原文连续命中，避免同义词覆盖更准确的结果。
        val exact = title.indexOfTerm(phrase) >= 0
        if (serviceTerm && (exact || answer.indexOfTerm(phrase) >= 0)) {
            hits.add(phrase)
            score = maxOf(score, parts.size.coerceAtLeast(1) * if (exact) r.titleWeight else r.answerWeight)
        }
        when {
            score > 0 && score >= threshold -> Ranked(QaMatch(qa, hits.distinct()), score, exact && r.preferExactTitle)
            related != null && title.indexOfTerm(related) >= 0 -> Ranked(QaMatch(qa, listOf(related)), 0.0, false)
            else -> null
        }
    }.sortedWith(compareByDescending<Ranked> { it.score }.thenByDescending { it.exact })
    return (if (drafting) ranked.take(r.suggestionLimit) else ranked).map { it.hit }
}

/** 拼音库只返回是否命中。在可见卡片上缩短命中窗口得到对应原文。 */
private fun matchedPinyin(text: String, term: String): String? {
    if (!term.isPinyinQuery()) return null
    val source = text.pinyinText(term)
    val kind = PinyinSearch.match(source, term) ?: return null
    var low = 1
    var high = text.length
    while (low < high) {
        val mid = (low + high) / 2
        if (PinyinSearch.match(source.take(mid), term) == kind) high = mid else low = mid + 1
    }
    val end = low
    // 拼音匹配会跳过字间空白，只有非空白字符才消耗查询长度。
    var consumed = 0
    for (start in end - 1 downTo 0) {
        if (source[start].isWhitespace()) continue
        if (++consumed > term.length) break
        if (PinyinSearch.match(source.substring(start, end), term) == kind) return text.substring(start, end)
    }
    return null
}

internal fun qaHighlights(text: String, terms: List<String>, pinyin: Boolean): List<IntRange> = buildList {
    val folded = text.foldWidth()
    for (term in terms) {
        val hit = if (pinyin && folded.indexOfTerm(term) < 0) matchedPinyin(folded, term) ?: continue else term
        var at = folded.indexOfTerm(hit)
        while (at >= 0) {
            add(at until at + hit.length)
            at = folded.indexOfTerm(hit, at + hit.length)
        }
    }
}
