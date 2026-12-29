package com.xjtu.toolbox.l10n

/**
 * 剥离不可见标记后的待定译文区间 `[start, end)`（左闭右开，均在 [ParsedTbdText.plainText] 范围内）。
 */
data class TbdRange(val start: Int, val end: Int)

/** [L10nTbdMarkers.parse] 的解析结果。 */
data class ParsedTbdText(
    val plainText: String,
    val ranges: List<TbdRange>,
)

/**
 * 待定译文（TBD）不可见区间标记协议。
 *
 * `toolbox.kmp.l10n` 在编译期将 `[?term?]` 与整句尾标 `(?)` 编译为
 * `[START]term[END]`，供 UI 层的 `TbdTextDecorator` 渲染点状基线下划线与上标 `?` 徽标。
 * 选用的 U+2063 / U+2064 属于 Unicode `Cf`（`Default_Ignorable_Code_Point`），
 * 即使字符串直接流向非 Compose 场景也不会渲染为缺失字形或引入意外断行。
 */
object L10nTbdMarkers {
    /** 与 `build-logic` 中 `L10nTbd.RANGE_START` 保持一致。 */
    const val START: Char = '\u2063'

    /** 与 `build-logic` 中 `L10nTbd.RANGE_END` 保持一致。 */
    const val END: Char = '\u2064'

    fun containsTbdMarkers(text: CharSequence): Boolean {
        for (i in 0 until text.length) {
            val c = text[i]
            if (c == START || c == END) return true
        }
        return false
    }

    /** 剥离所有不可见 TBD 区间标记，返回纯文本（无标记时直接返回原字符串）。 */
    fun strip(text: String): String {
        if (!containsTbdMarkers(text)) return text
        return buildString(text.length) {
            for (c in text) {
                if (c != START && c != END) append(c)
            }
        }
    }

    /**
     * 解析文本中的 `[START]...[END]` 区间，返回剥离标记后的纯文本与按升序排列的非空不重叠区间列表。
     * 未闭合的 [START]、孤立的 [END] 或嵌套标记都会被安全忽略，不会抛异常。
     */
    fun parse(text: CharSequence): ParsedTbdText {
        if (!containsTbdMarkers(text)) {
            return ParsedTbdText(text.toString(), emptyList())
        }
        val sb = StringBuilder(text.length)
        val ranges = mutableListOf<TbdRange>()
        var openStart = -1
        for (i in 0 until text.length) {
            when (val c = text[i]) {
                START -> if (openStart < 0) openStart = sb.length
                END -> {
                    if (openStart >= 0) {
                        val end = sb.length
                        if (end > openStart) {
                            ranges.add(TbdRange(openStart, end))
                        }
                        openStart = -1
                    }
                }
                else -> sb.append(c)
            }
        }
        return ParsedTbdText(sb.toString(), ranges)
    }
}
