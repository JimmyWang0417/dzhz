package com.xjtu.toolbox.feedback

import com.xjtu.toolbox.home.AppServices
import io.github.xjtudzhz.pinyin.PinyinSearch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** 离线词条见 feature/community/dictionary/。服务名仍来自 AppServices。 */
@Serializable
internal data class QaLexicon(
    val synonyms: List<List<String>>,
    val expandWhenAlone: Map<String, List<String>>,
    val filters: Filters,
    val serviceKeywords: Map<String, List<String>>,
    val phrases: Map<String, List<String>>,
    val tokenization: Tokenization,
    val ranking: Ranking,
    val labels: Labels,
) {
    @Serializable
    data class Tokenization(
        val fragmentSize: Int,
        val minDraftLatinLength: Int,
        val minPinyinLength: Int,
        val minPinyinAliasLength: Int,
        val maxPinyinLength: Int,
        val maxFragments: Int,
    )

    @Serializable
    data class Ranking(
        val titleWeight: Double,
        val answerWeight: Double,
        val searchCoverage: Double,
        val draftCoverage: Double,
        val maxDraftThreshold: Double,
        val suggestionLimit: Int,
        val preferExactTitle: Boolean,
    )

    @Serializable
    data class Labels(
        val draftMatches: String,
        val emptyDraft: String,
        val showAll: String,
        val search: String,
        val searchCategory: String,
        val clearCategory: String,
        val onlyCategory: String,
        val loadError: String,
        val emptyListTitle: String,
        val emptyListHint: String,
        val noResults: String,
        val noResultsHint: String,
    )

    @Serializable
    data class Filters(
        val stopWords: List<String>,
        val draftOnly: Set<String>,
        val noServiceExpansion: Set<String>,
    )
}

internal val lexicon = Json.decodeFromString<QaLexicon>(QA_DICTIONARY_JSON)
private val aliases = lexicon.synonyms
private val byAlias = buildMap {
    for (group in aliases) for (term in group) {
        check(put(term, group) == null) { "问答同义词重复：$term" } // l10n-ignore
    }
}
// 按字面值匹配，长词优先。中文和拉丁字母混写的别名在切词前独立出来。
private fun literals(terms: Collection<String>) =
    terms.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) }

private val rules = lexicon.tokenization
private val phrases = lexicon.phrases.keys.takeIf { it.isNotEmpty() }?.let { Regex(literals(it)) }
private val filler = lexicon.filters.stopWords.takeIf { it.isNotEmpty() }?.let { Regex(literals(it)) }
private val mixedWords = byAlias.keys.filter { word ->
    word.any { it.isLatinWord() } && word.any { it in '一'..'鿿' }
}.takeIf { it.isNotEmpty() }?.let { Regex("(?:${literals(it)})(?![a-z0-9])") }
private val words = Regex("[a-z0-9]+|[一-鿿]+") // l10n-ignore
private val campusWord = byAlias.keys.filter { word -> word.all { it in '一'..'鿿' } }
    .takeIf { it.isNotEmpty() }?.let { Regex(literals(it)) }

// 按字符归一化以保留原文下标，匹配到全角英文时也能标亮。
internal fun String.foldWidth() = buildString(length) {
    for (ch in this@foldWidth) append((if (ch in '！'..'～') ch - 0xfee0 else ch).lowercaseChar())
}

// 只去掉首尾标点和空白，不能把带其他实词的查询也当作独立词。
internal fun String.trimQueryEdges() = trim {
    it.isWhitespace() || when (it.category) {
        CharCategory.START_PUNCTUATION, CharCategory.END_PUNCTUATION,
        CharCategory.INITIAL_QUOTE_PUNCTUATION, CharCategory.FINAL_QUOTE_PUNCTUATION,
        CharCategory.OTHER_PUNCTUATION, CharCategory.DASH_PUNCTUATION,
        CharCategory.CONNECTOR_PUNCTUATION -> true
        else -> false
    }
}

// 与全局搜索共用内置服务目录。按中文规范名索引，避免英文界面下与中文 lexicon.serviceKeywords 失配，同时支持英文服务名反查。
private val serviceNames by lazy {
    val zhServices = AppServices.allFor(com.xjtu.toolbox.l10n.ResolvedLanguage.ZH_CN)
    val enByRouteId = AppServices.allFor(com.xjtu.toolbox.l10n.ResolvedLanguage.EN).associateBy { it.route.id }
    buildMap<String, MutableSet<String>> {
        for (service in zhServices) {
            val title = service.title.foldWidth()
            val enService = enByRouteId[service.route.id]
            val names = service.aliases + service.features.map { it.substringBefore('：') } +
                lexicon.serviceKeywords[service.title].orEmpty() + title +
                listOfNotNull(enService?.title)
            for (name in names) getOrPut(name.trim().foldWidth()) { mutableSetOf() }.add(title)
        }
    }
}

internal fun String.isPinyinQuery() = length in rules.minPinyinLength..rules.maxPinyinLength && all { it in 'a'..'z' } && this !in byAlias

private fun equivalents(word: String): List<String> {
    lexicon.phrases[word]?.let { return listOf(word) + it }
    byAlias[word]?.let { return it }
    if (word.isPinyinQuery() && word.length >= rules.minPinyinAliasLength) {
        // 只扩展全拼命中的别名，首字母不扩展。
        aliases.firstOrNull { group -> group.any { PinyinSearch.match(it, word) == PinyinSearch.Kind.Pinyin } }
            ?.let { return it + word }
    }
    return listOf(word)
}

internal fun queryParts(query: String, drafting: Boolean): List<List<String>> {
    val tokens = linkedSetOf<String>()
    fun fragments(part: String) {
        for (end in rules.fragmentSize..part.length) tokens.add(part.substring(end - rules.fragmentSize, end))
    }
    val normalized = query.foldWidth()
    // 先识别含停用词的完整短语，再处理普通文本。
    val remaining = phrases?.replace(normalized) {
        tokens.add(it.value)
        " "
    } ?: normalized
    val separated = mixedWords?.replace(remaining) { match ->
        " " + byAlias.getValue(match.value).first() + " "
    } ?: remaining
    val cleaned = (filler?.replace(separated, " ") ?: separated).trimQueryEdges()
    if (tokens.isEmpty()) {
        lexicon.expandWhenAlone[cleaned]?.let { targets ->
            return listOf((equivalents(cleaned) + targets.flatMap { byAlias[it] ?: listOf(it) }).distinct())
        }
    }
    if (!drafting && cleaned.length == 1 && cleaned.first() in '一'..'鿿') tokens.add(cleaned)
    for (match in words.findAll(cleaned)) {
        val word = match.value
        if (word.first().isLatinWord()) {
            if (!drafting || word.length >= rules.minDraftLatinLength) tokens.add(word)
            continue
        }
        var start = 0
        for (alias in campusWord?.findAll(word) ?: emptySequence()) {
            fragments(word.substring(start, alias.range.first))
            tokens.add(alias.value)
            start = alias.range.last + 1
        }
        fragments(word.substring(start))
    }
    if (drafting) tokens.removeAll(lexicon.filters.draftOnly)
    // 长报告的故障描述可能在日志中间。优先保留全文中的已知功能名，再限制普通片段的逐条比较量。
    val limit = rules.maxFragments
    val selected = if (tokens.size <= limit) tokens else {
        // 保留实际出现的目录词所产生的片段，不把服务名关联到草稿里没有的其他词。
        val protected = buildSet {
            for (name in serviceNames.keys) {
                if (name.isEmpty() || name !in normalized) continue
                add(name)
                addAll(words.findAll(name).map { it.value })
                addAll(name.windowed(rules.fragmentSize))
            }
        }
        val (known, ordinary) = tokens.partition { it in byAlias || it in lexicon.phrases || it in protected }
        known + ordinary.take(limit - limit / 2) + ordinary.takeLast(limit / 2)
    }
    return selected.map(::equivalents).distinct()
}

internal fun isServiceTerm(phrase: String) = phrase in serviceNames

// 仅搜索时扩展到唯一所属服务。「课件」有多个归属，「今天」等通用词不推断服务。
private val genericTerms = lexicon.filters.noServiceExpansion
internal fun relatedService(phrase: String): String? =
    serviceNames[phrase]?.singleOrNull()?.takeIf {
        it != phrase && phrase !in byAlias && phrase !in genericTerms
    }
