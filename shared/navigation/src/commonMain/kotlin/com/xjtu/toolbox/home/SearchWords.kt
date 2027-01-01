package com.xjtu.toolbox.home

import com.xjtu.toolbox.l10n.ResolvedLanguage
import io.github.xjtudzhz.pinyin.PinyinSearch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** 搜索共用的说法，词条见 shared/navigation/search-words/。首页搜索和反馈问答读同一份，加词只改那里。 */
object SearchWords {
    @Serializable
    private class Data(
        val synonyms: List<List<String>>,
        val serviceKeywords: Map<String, List<String>>,
        val stopWords: List<String>,
        val genericWords: Set<String>,
        val answers: Map<Answer, Asking>,
        val askWords: List<String>,
    )

    /** [ask] 是问法；句子里有 [except] 的说的是别的事，不答。 */
    @Serializable
    private class Asking(val ask: List<String>, val except: List<String>)

    /** 首页手上就有答案的几种问法。 */
    @Suppress("EnumEntryName")
    @Serializable
    enum class Answer { balance, week, next, exam }

    /** 一个功能的全部叫法，都已折成半角小写。[title] 是中文名。 */
    class Service(val routeId: String, val title: String, val names: Set<String>)

    private val data = Json.decodeFromString<Data>(SEARCH_WORDS_JSON)

    val synonyms: List<List<String>> get() = data.synonyms

    /** 键是功能的中文名。 */
    val serviceKeywords: Map<String, List<String>> get() = data.serviceKeywords

    /** 太宽泛、不能据此认定是哪个功能的词。 */
    val genericWords: Set<String> get() = data.genericWords
    internal val stopWords: List<String> get() = data.stopWords

    /** 一个词所在的那组同义词。 */
    val synonymsOf: Map<String, List<String>> = buildMap {
        for (group in data.synonyms) for (term in group) {
            check(put(term, group) == null) { "同义词重复：$term" } // l10n-ignore
        }
    }

    /** 按中文规范名索引，英文界面下也认中文说法，同时带上英文名。 */
    val services: List<Service> by lazy {
        val english = AppServices.allFor(ResolvedLanguage.EN).associateBy { it.route.id }
        AppServices.allFor(ResolvedLanguage.ZH_CN).map { service ->
            val names = service.aliases + service.features.map { it.substringBefore('：') } +
                data.serviceKeywords[service.title].orEmpty() + service.title + listOfNotNull(english[service.route.id]?.title)
            Service(service.route.id, service.title.foldWidth(), names.mapTo(LinkedHashSet()) { it.trim().foldWidth() })
        }
    }

    /** 每种说法能到的功能，键和查询一样去掉套话；同义词算在它那一组的功能名下。 */
    private val routesByTerm: Map<String, Set<String>> by lazy {
        buildMap<String, MutableSet<String>> {
            fun key(term: String) = core(term).takeIf { it.length >= 2 } ?: term
            for (service in services) for (name in service.names) getOrPut(key(name)) { linkedSetOf() }.add(service.routeId)
            for (group in data.synonyms) {
                val routes = group.flatMapTo(linkedSetOf()) { get(key(it)).orEmpty() }
                if (routes.isNotEmpty()) for (term in group) getOrPut(key(term)) { linkedSetOf() }.addAll(routes)
            }
        }
    }

    private val askWords = data.askWords.sortedByDescending { it.length }
    private val blank = Regex("[\\s\u3000\u00a0]+")
    private val filler = Regex(data.stopWords.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) })

    /** 把「怎么」「请问」这类套话换成空格。[text] 要先经过 [foldWidth]。 */
    fun dropFiller(text: String): String = filler.replace(text, " ")

    /** 去掉首尾的标点、符号和表情；中文里的空白没有意义，连起来。 */
    private fun join(text: String): String =
        text.split(blank).filter { it.isNotEmpty() }.joinToString(if (text.any { it.isHan() }) "" else " ").trim { !it.isLetterOrDigit() }

    /** 去掉套话后剩下的实词。 */
    private fun core(query: String): String = join(dropFiller(query.foldWidth()))

    /** 从首尾去掉「在哪」「多少」这类问法：「余额是多少」剩「余额」。 */
    private fun dropAsking(core: String): String {
        var text = core
        while (true) {
            val word = askWords.firstOrNull { text.startsWith(it) || text.endsWith(it) } ?: return text
            text = text.removePrefix(word).removeSuffix(word).trim()
        }
    }

    /**
     * [query] 说的是哪些功能，最贴切的在前，返回路由 id。
     * [loose] 时还从整句里找认得的词，「我想查一下挂科」也能到成绩。
     */
    fun routesFor(query: String, loose: Boolean): List<String> {
        val text = core(query)
        if (text.length >= 2) {
            val ascii = text.none { it.isHan() }
            val spelled = text.length >= MIN_PINYIN && text.all { it in 'a'..'z' }
            val named = routesByTerm.mapNotNull { (term, routes) ->
                val rank = when {
                    term == text -> 0
                    // 字母要从单词开头对上，两个字母的太短，不猜
                    ascii && text.length >= 3 && term.hasWordStart(text) -> 1
                    !ascii && text in term -> 1
                    spelled && PinyinSearch.match(term, text) == PinyinSearch.Kind.Pinyin -> 2
                    else -> return@mapNotNull null
                }
                rank to routes
            }.sortedBy { it.first }.flatMap { it.second }.distinct()
            if (named.isNotEmpty()) return named
        }
        if (!loose) return emptyList()
        // 「怎么走」这类词本身带着套话，所以原句也要看
        val whole = join(query.foldWidth())
        val found = routesByTerm.keys.filter { it.length >= 2 && it !in data.genericWords && (text.hasWord(it) || whole.hasWord(it)) }
        return found.filter { word -> found.none { it != word && word in it } }
            .sortedByDescending { it.length }.flatMap { routesByTerm.getValue(it) }.distinct()
    }

    /** [query] 问的是不是首页手上就有的那几样。两个字的说法只认句末，「考试成绩」不是在问考试。 */
    fun answersFor(query: String): List<Answer> {
        val whole = join(query.foldWidth())
        val texts = core(query).let { setOf(it, dropAsking(it)) }
        return data.answers.filterValues { asking ->
            asking.except.none { it in whole } && asking.ask.any { phrase ->
                val word = core(phrase)
                texts.any { if (word.length > 2) it.hasWord(word) else word.length == 2 && it.endsWith(word) }
            }
        }.keys.sortedBy { it.ordinal }
    }

    /** 问地点、电话时说的是什么：「校医院的电话是多少」给「校医院」。太短、认不准的给空。 */
    fun subjectOf(query: String): String {
        // 教室号里的字母分大小写，不转小写
        val text = dropAsking(join(dropFiller(query.halfWidth())))
        if (text.any { it.isHan() }) return text.takeIf { it.length >= 2 }.orEmpty()
        // gpa、bus 本来就是某个功能的说法，不拿去碰地名
        return text.takeIf { it.length >= 3 && it.lowercase() !in routesByTerm }.orEmpty()
    }

    private const val MIN_PINYIN = 4
}

private fun Char.isHan() = this in '一'..'鿿'

/** 含有 [word]；字母数字要整词对上，map 不算在 maple 里。 */
private fun String.hasWord(word: String) = hasWordStart(word, whole = true)

/** 有一个词以 [word] 开头；[whole] 时还要在那里结束。 */
private fun String.hasWordStart(word: String, whole: Boolean = false): Boolean {
    fun Char?.joins(edge: Char) = this != null && edge.isAsciiWord() && isAsciiWord()
    var at = indexOf(word)
    while (at >= 0) {
        if (!getOrNull(at - 1).joins(word.first()) && !(whole && getOrNull(at + word.length).joins(word.last()))) return true
        at = indexOf(word, at + 1)
    }
    return false
}

private fun Char.isAsciiWord() = this in 'a'..'z' || this in '0'..'9'

private fun Char.halfWidth() = if (this in '！'..'～') this - 0xfee0 else this

private fun String.halfWidth() = buildString(length) { for (ch in this@halfWidth) append(ch.halfWidth()) }

/** 全角折成半角、转小写。逐字对应，保留原文下标。 */
fun String.foldWidth() = buildString(length) { for (ch in this@foldWidth) append(ch.halfWidth().lowercaseChar()) }

/** 只去掉首尾标点和空白，不动中间的词。 */
fun String.trimQueryEdges() = trim {
    it.isWhitespace() || when (it.category) {
        CharCategory.START_PUNCTUATION, CharCategory.END_PUNCTUATION,
        CharCategory.INITIAL_QUOTE_PUNCTUATION, CharCategory.FINAL_QUOTE_PUNCTUATION,
        CharCategory.OTHER_PUNCTUATION, CharCategory.DASH_PUNCTUATION,
        CharCategory.CONNECTOR_PUNCTUATION -> true
        else -> false
    }
}
