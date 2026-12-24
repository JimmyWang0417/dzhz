package com.xjtu.toolbox.nav

import kotlinx.serialization.json.Json

/** 系统分享记录一律视作草稿内容，即使某条恰为深链。 */
object SharedMaterialText {
    const val MAX_CHARS = 30_000
    private val bareUrl = Regex("""https?://\S+""")

    /** 主题对纯链接有帮助，但在分享文本中通常与首行重复。 */
    fun normalize(texts: List<String>, uris: List<String> = emptyList(), subject: String? = null): String {
        val body = (texts + uris.filter { it.startsWith("https://") || it.startsWith("http://") })
            .map { it.trim() }.filter { it.isNotBlank() }.distinct()
        val title = subject?.trim()?.takeIf { it.isNotEmpty() && body.singleOrNull()?.matches(bareUrl) == true }
        return limit((listOfNotNull(title) + body).joinToString("\n\n"))
    }

    fun limit(text: String): String {
        if (text.length <= MAX_CHARS) return text
        val end = if (text[MAX_CHARS - 1].isHighSurrogate()) MAX_CHARS - 1 else MAX_CHARS
        return text.substring(0, end)
    }

    /** 在字符串桥接时保留记录边界；单条记录本身可跨多行。 */
    fun fromRecordsJson(value: String): String? {
        // 与最终文本长度上限不同，传输预算包含 JSON 转义字符。
        if (value.length !in 2..262_144) return null
        val records = try {
            Json.decodeFromString<List<String>>(value)
        } catch (_: IllegalArgumentException) {
            return null
        }
        if (records.any { '\u0000' in it }) return null
        return normalize(records).takeIf { it.isNotBlank() }
    }
}
