package com.xjtu.toolbox.guard

/** 源码里的一个字符串字面量。[content] 是引号里的原文，转义不还原，`${…}` 模板不算在内。 */
internal class StringLiteral(val start: Int, val content: String)

/**
 * 一份 Kotlin 源码，分清哪些是代码、哪些是注释和字符串。
 *
 * 只做词法扫描，不解析语法。模板 `${…}` 里嵌套的字符串会单独成为一项 [literals]。
 */
internal class KotlinText(val raw: String) {
    private val masked = raw.toCharArray()
    private val found = mutableListOf<StringLiteral>()

    init {
        scan(0, inTemplate = false)
    }

    /**
     * 注释、字符串、字符字面量换成等长空格后的源码，换行保留，所以下标和行号与 [raw] 一致。
     * 模板 `${…}` 里的表达式是会执行的代码，留着。
     */
    val code = String(masked)

    /** 所有字符串字面量，按出现顺序。 */
    val literals: List<StringLiteral> = found.sortedBy { it.start }

    /** [index] 所在的行号，从 1 起。 */
    fun lineOf(index: Int): Int = 1 + raw.substring(0, index).count { it == '\n' }

    /** [index] 所在那一行的原文。 */
    fun lineTextAt(index: Int): String =
        raw.substring(raw.lastIndexOf('\n', index - 1) + 1, endOfLine(index))

    /** 从 [from] 扫到文件末尾；[inTemplate] 时扫到与模板配对的 `}`。返回停下的位置。 */
    private fun scan(from: Int, inTemplate: Boolean): Int {
        var at = from
        var depth = 0
        while (at < raw.length) {
            at = when {
                raw.startsWith("//", at) -> mask(at, endOfLine(at))
                raw.startsWith("/*", at) -> mask(at, endOfBlockComment(at))
                raw.startsWith(RAW_QUOTE, at) -> readString(at, RAW_QUOTE)
                raw[at] == '"' -> readString(at, "\"")
                raw[at] == '\'' -> mask(at, endOfQuoted(at, '\''))
                // 反引号里的名字是代码，但其中的引号不是字符串
                raw[at] == '`' -> endOfQuoted(at, '`')
                inTemplate && depth == 0 && raw[at] == '}' -> return at + 1
                else -> {
                    if (raw[at] == '{') depth++ else if (raw[at] == '}') depth--
                    at + 1
                }
            }
        }
        return raw.length
    }

    /** 读一个以 [quote] 起止的字符串，记进 [literals]，抹掉模板表达式以外的部分，返回结束位置。 */
    private fun readString(start: Int, quote: String): Int {
        val isRaw = quote == RAW_QUOTE
        val content = StringBuilder()
        var at = start + quote.length
        var textStart = start
        while (at < raw.length) {
            if (raw.startsWith("\${", at)) {
                mask(textStart, at + 2)
                at = scan(at + 2, inTemplate = true)
                textStart = at - 1
            } else if (!isRaw && raw[at] == '\\') {
                val end = minOf(at + 2, raw.length)
                content.append(raw, at, end)
                at = end
            } else if (raw.startsWith(quote, at)) {
                at += quote.length
                // 三引号字符串结尾多出来的引号属于正文
                while (isRaw && raw.getOrNull(at) == '"') {
                    content.append('"')
                    at++
                }
                break
            } else if (!isRaw && raw[at] == '\n') {
                break
            } else {
                content.append(raw[at])
                at++
            }
        }
        found += StringLiteral(start, content.toString())
        return mask(textStart, at)
    }

    private fun endOfLine(from: Int): Int = raw.indexOf('\n', from).let { if (it < 0) raw.length else it }

    /** 块注释可以嵌套。 */
    private fun endOfBlockComment(start: Int): Int {
        var depth = 0
        var at = start
        while (at < raw.length) {
            when {
                raw.startsWith("/*", at) -> { depth++; at += 2 }
                raw.startsWith("*/", at) -> { at += 2; if (--depth == 0) return at }
                else -> at++
            }
        }
        return raw.length
    }

    /** 字符字面量或反引号名字的结束位置，都不跨行。 */
    private fun endOfQuoted(start: Int, quote: Char): Int {
        var at = start + 1
        while (at < raw.length && raw[at] != quote && raw[at] != '\n') {
            at += if (raw[at] == '\\' && quote == '\'') 2 else 1
        }
        return minOf(at + 1, raw.length)
    }

    private fun mask(from: Int, to: Int): Int {
        for (i in from until to) if (masked[i] != '\n') masked[i] = ' '
        return to
    }

    private companion object {
        const val RAW_QUOTE = "\"\"\""
    }
}
