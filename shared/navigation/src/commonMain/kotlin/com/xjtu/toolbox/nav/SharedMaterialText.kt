package com.xjtu.toolbox.nav

import kotlinx.serialization.json.Json

/** System share records are draft content, even when one happens to be a deep link. */
object SharedMaterialText {
    const val MAX_CHARS = 30_000
    private val bareUrl = Regex("""https?://\S+""")

    /** A subject is useful for a bare link, but usually repeats the first line of shared messages. */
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

    /** Preserve record boundaries across the string bridge. A single record may itself span lines. */
    fun fromRecordsJson(value: String): String? {
        // The transport budget includes JSON escaping, unlike the final text limit.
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
