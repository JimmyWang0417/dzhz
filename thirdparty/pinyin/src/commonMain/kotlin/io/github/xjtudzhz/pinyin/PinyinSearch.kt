package io.github.xjtudzhz.pinyin

/**
 * 搜索框用的匹配：原文包含（不分大小写、全角半角）之外，汉字还能用拼音搜到。
 *
 * - 全拼 `kebiao`、首字母 `kb`、混打 `keb` / `ke表`、最后一个音节打一半 `kebi` 都算；
 * - 多音字取全部读音（`重庆` 用 chongqing、zhongqing 都能搜到），搜索宁可多出一条；
 * - 模糊音（[fuzzy]）：z/zh、c/ch、s/sh、an/ang、en/eng、in/ing 互通；
 * - 匹配的是原文里**连续**的一段字，和「包含」同一个意思；
 * - 只有一个字母时只按原文比，不展开拼音（`k` 不该搜出所有 k 开头的字）；
 * - 首字母只对短文本（名称、标题，不超过 [INITIALS_MAX_TEXT] 字）生效：长文里随便两个相邻字的首字母
 *   撞上 `kb` 的机会接近一半，正文、描述只认原文和全拼。
 *
 * 英文、数字照原样比，所以中英混排的内容（「GPA 计算」）用 `gpa`、`jisuan` 都能搜到。
 */
public object PinyinSearch {

    /** 首字母匹配只对这么长以内的文本生效。 */
    public const val INITIALS_MAX_TEXT: Int = 32

    /** 匹配得有多「直接」，排序用：越靠前越像用户要找的。 */
    public enum class Kind { Literal, Pinyin, Initials }

    /** [text] 能否被 [query] 搜到，能的话是哪一种；搜不到或关键词为空时为 null。 */
    public fun match(text: String, query: String, fuzzy: Boolean = true): Kind? {
        val q = query.trim()
        if (q.isEmpty()) return null
        if (normalize(text).contains(normalize(q))) return Kind.Literal
        val compact = buildString { for (c in normalize(q)) if (!c.isWhitespace() && c != '\'') append(c) }
        if (compact.length < 2 || compact.none { it in 'a'..'z' }) return null
        val t = normalize(text)
        return when {
            Matcher(t, compact, fuzzy, initials = false).any() -> Kind.Pinyin
            t.length <= INITIALS_MAX_TEXT && Matcher(t, compact, fuzzy, initials = true).any() -> Kind.Initials
            else -> null
        }
    }

    /** 几段文字里最好的一种匹配（标题、副标题、别名一起搜时用）。 */
    public fun bestMatch(texts: Iterable<String>, query: String, fuzzy: Boolean = true): Kind? =
        texts.mapNotNull { match(it, query, fuzzy) }.minOrNull()

    /** 小写、全角 ASCII 转半角。 */
    internal fun normalize(s: String): String = buildString(s.length) {
        for (c in s) {
            val h = if (c.code in 0xFF01..0xFF5E) (c.code - 0xFEE0).toChar() else if (c == '　') ' ' else c
            append(h.lowercaseChar())
        }
    }

    /**
     * 从原文每个位置起试着把整串关键词吃完：一个字要么原样对上一个字母，要么用它某个读音（的前缀）对上一段字母。
     * 读音前缀只许三种：整个音节；声母（`zh`/`ch`/`sh` 或首字母，仅 [initials] 时）；关键词的最后一截（还没打完）。
     * 原文里的空白可以跳过。失败的 (原文位置, 关键词位置) 记下来不再试，最坏 O(原文 × 关键词 × 读音)。
     */
    private class Matcher(val text: String, val query: String, val fuzzy: Boolean, val initials: Boolean) {
        private val failed = BooleanArray((text.length + 1) * (query.length + 1))

        fun any(): Boolean = text.indices.any { start -> !text[start].isWhitespace() && from(start, 0) }

        private fun from(ti: Int, qi: Int): Boolean {
            if (qi == query.length) return true
            if (ti == text.length) return false
            val key = ti * (query.length + 1) + qi
            if (failed[key]) return false
            val c = text[ti]
            val ok = (c == query[qi] && from(ti + 1, qi + 1)) ||
                (c.isWhitespace() && qi > 0 && from(ti + 1, qi)) ||
                Pinyin.anyReading(c) { id -> spellings(id).any { s -> viaReading(s, ti, qi) } }
            if (!ok) failed[key] = true
            return ok
        }

        private fun viaReading(spelling: String, ti: Int, qi: Int): Boolean {
            if (spelling.firstOrNull() != query[qi]) return false
            val left = query.length - qi
            for (k in minOf(spelling.length, left) downTo 1) {
                if (!query.regionMatches(qi, spelling, 0, k)) continue
                val allowed = k == spelling.length || k == left ||
                    (initials && (k == 1 || k == initialLength(spelling)))
                if (allowed && from(ti + 1, qi + k)) return true
            }
            return false
        }

        private fun spellings(id: Int): List<String> = if (fuzzy) fuzzySpellings[id] else exactSpellings[id]
    }

    private fun initialLength(s: String): Int = if (s.length > 2 && s[1] == 'h' && s[0] in "zcs") 2 else 1

    private val exactSpellings: List<List<String>> by lazy {
        List(Pinyin.syllableCount) { id ->
            val s = Pinyin.syllable(id)
            // ü 在键盘上打 v，也有人打 u（lv / lu）
            if ('v' in s) listOf(s, s.replace('v', 'u')) else listOf(s)
        }
    }

    private val fuzzySpellings: List<List<String>> by lazy {
        exactSpellings.map { forms -> forms.flatMap(::fuzzyForms).distinct() }
    }

    private val initialPairs = listOf("zh" to "z", "ch" to "c", "sh" to "s")
    private val finalPairs = listOf("ang" to "an", "eng" to "en", "ing" to "in")

    /** 声母、韵母各自换一次模糊音，组合起来最多四种拼法。 */
    private fun fuzzyForms(s: String): List<String> {
        val heads = buildList {
            add(s)
            initialPairs.forEach { (long, short) ->
                if (s.startsWith(long)) add(short + s.removePrefix(long))
                else if (s.startsWith(short) && !s.startsWith(short + "h")) add(long + s.removePrefix(short))
            }
        }
        return heads.flatMap { h ->
            buildList {
                add(h)
                finalPairs.forEach { (long, short) ->
                    if (h.endsWith(long)) add(h.removeSuffix(long) + short)
                    else if (h.endsWith(short)) add(h.removeSuffix(short) + long)
                }
            }
        }
    }
}

/** 搜索框统一用这个代替 `contains(query, ignoreCase = true)`：原文包含，或者汉字的拼音 / 首字母对得上。 */
public fun String.matchesSearch(query: String): Boolean = PinyinSearch.match(this, query) != null
