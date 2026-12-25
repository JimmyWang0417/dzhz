// 断字规则改写自 Mochi `effect/content/MochiStreamingText.kt`（c3a44e2，Apache-2.0，Copyright 2026 mochi-compose contributors）。
// 原版用 `java.text.BreakIterator`，iOS 和网页没有，换成逐条规则，各端结果一样。
package com.xjtu.toolbox.ui.effect

/** 按人眼看到的「一个字」切开：表情、肤色、旗帜、连成一个的表情和附加符号都不拆。 */
internal fun graphemes(text: String): List<String> {
    val out = ArrayList<String>(text.length)
    var start = 0
    var index = 0
    var previous = 0
    // 当前这组里连着几个地区标识符：两个凑成一面旗，第三个另起
    var flags = 0
    while (index < text.length) {
        val code = text.codePoint(index)
        val joins = index > start && (
            previous == ZeroWidthJoiner || code == ZeroWidthJoiner ||
                code in 0xFE00..0xFE0F || code in 0x1F3FB..0x1F3FF || code in 0xE0020..0xE007F ||
                (code in RegionalIndicators && flags == 1) ||
                (code <= 0xFFFF && text[index].category in Marks) ||
                (code == '\n'.code && previous == '\r'.code)
            )
        if (!joins) {
            if (index > start) out += text.substring(start, index)
            start = index
            flags = 0
        }
        if (code in RegionalIndicators) flags++
        previous = code
        index += if (code > 0xFFFF) 2 else 1
    }
    if (start < text.length) out += text.substring(start)
    return out
}

/** 换行变空格；末尾是半个表情（代理对的前一半、等着接下去的连接符）时先不放出来。 */
internal fun singleLine(text: String): String =
    text.replace("\r\n", " ").replace('\r', ' ').replace('\n', ' ').trimEnd { it.isHighSurrogate() || it.code == ZeroWidthJoiner }

private const val ZeroWidthJoiner = 0x200D
private val RegionalIndicators = 0x1F1E6..0x1F1FF
private val Marks = setOf(CharCategory.NON_SPACING_MARK, CharCategory.COMBINING_SPACING_MARK, CharCategory.ENCLOSING_MARK)

private fun String.codePoint(index: Int): Int {
    val high = this[index]
    if (!high.isHighSurrogate() || index + 1 >= length) return high.code
    val low = this[index + 1]
    return if (low.isLowSurrogate()) 0x10000 + (high.code - 0xD800 shl 10) + (low.code - 0xDC00) else high.code
}
