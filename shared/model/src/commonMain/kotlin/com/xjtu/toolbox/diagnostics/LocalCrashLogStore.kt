package com.xjtu.toolbox.diagnostics

import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.util.LogRedact
import com.xjtu.toolbox.util.campusDateTimeOf
import com.xjtu.toolbox.util.formatTwoDigits
import kotlin.time.Clock

/** Shared preference store name for bounded, redacted local crash logs. */
const val LOCAL_CRASH_LOG_STORE = "local_crash_logs"

private val URL_QUERY_RE = Regex("""\?[^\s"')]*""")

/**
 * Redacts credentials, tokens, PII, and remaining URL query strings before saving or displaying
 * crash diagnostics. Delegates core redaction rules to [LogRedact] so rules live in one place.
 */
fun redactCrashText(raw: String): String =
    LogRedact.redact(raw).replace(URL_QUERY_RE, "?…")

/** A single redacted local crash diagnostic entry. */
data class CrashLogEntry(
    val recordedAtMs: Long,
    val content: String,
) {
    /** Exact UTF-8 byte size of [content]. */
    val byteSize: Int get() = content.encodeToByteArray().size
}

/**
 * Bounded, privacy-first local crash log store backed by [KeyValueStore].
 *
 * Invariants:
 * - **Default OFF**: [record] is a no-op and returns `null` when
 *   [DiagnosticsPreferences.localCrashLogEnabled] is `false`.
 * - **Redact before truncate**: [redactCrashText] always runs on the full raw input before any
 *   length trimming so tokens split across boundaries cannot leak.
 * - **Strictly bounded**: retains at most [maxEntries] entries, truncates each entry to at most
 *   [maxEntryChars] characters, and evicts oldest entries so total UTF-8 content stays within
 *   [maxTotalBytes].
 * - **Local-only**: supports manual view, copy, and clear only; never uploads automatically.
 */
class LocalCrashLogStore(
    private val store: KeyValueStore = keyValueStore(LOCAL_CRASH_LOG_STORE),
    private val preferences: DiagnosticsPreferences = DiagnosticsPreferences(),
    val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    val maxEntryChars: Int = DEFAULT_MAX_ENTRY_CHARS,
    val maxTotalBytes: Int = DEFAULT_MAX_TOTAL_BYTES,
) {
    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
        require(maxEntryChars > 0) { "maxEntryChars must be positive" }
        require(maxTotalBytes > 0) { "maxTotalBytes must be positive" }
    }

    /**
     * Records a crash diagnostic locally if and only if local crash logging is enabled.
     *
     * Returns the stored redacted entry, or `null` when disabled, blank after redaction,
     * or when persistence fails.
     */
    fun record(
        raw: String,
        recordedAtMs: Long = Clock.System.now().toEpochMilliseconds(),
    ): CrashLogEntry? {
        if (!preferences.localCrashLogEnabled) return null
        val redacted = redactCrashText(raw).trim()
        if (redacted.isEmpty()) return null
        val bounded = trimToUtf8Bytes(redacted.take(maxEntryChars), maxTotalBytes)
        if (bounded.isEmpty()) return null
        val entry = CrashLogEntry(recordedAtMs = recordedAtMs, content = bounded)
        // Stored internally oldest-first so eviction drops from the front cleanly.
        val updated = (readOldestFirst() + entry).toMutableList()
        while (updated.size > maxEntries) {
            updated.removeAt(0)
        }
        while (updated.size > 1 && totalBytesOf(updated) > maxTotalBytes) {
            updated.removeAt(0)
        }
        val saved = runCatching {
            store.putStringDurably(KEY_ENTRIES, encode(updated))
        }.isSuccess
        return if (saved) entry else null
    }

    /** Returns stored entries ordered newest-first. Malformed persisted payloads yield an empty list. */
    fun entries(): List<CrashLogEntry> = readOldestFirst().asReversed()

    /** Total UTF-8 byte count across all currently stored entry contents. */
    fun totalBytes(): Int = totalBytesOf(readOldestFirst())

    /** Formats all stored redacted entries for manual viewing or user-initiated copying. */
    fun formatForViewing(): String {
        val list = entries()
        if (list.isEmpty()) return ""
        return list.joinToString("\n\n---\n\n") { entry ->
            "[${formatTimestamp(entry.recordedAtMs)}]\n${entry.content}"
        }
    }

    /** Durably removes all stored local crash entries. */
    fun clear(): Boolean = runCatching {
        store.putStringDurably(KEY_ENTRIES, null)
    }.isSuccess

    private fun readOldestFirst(): List<CrashLogEntry> {
        val raw = store.getString(KEY_ENTRIES) ?: return emptyList()
        return decode(raw)
    }

    private fun totalBytesOf(entries: List<CrashLogEntry>): Int =
        entries.sumOf { it.byteSize }

    private fun trimToUtf8Bytes(text: String, maxBytes: Int): String {
        if (text.encodeToByteArray().size <= maxBytes) return text
        var end = text.length
        while (end > 0) {
            // Avoid slicing inside a UTF-16 surrogate pair.
            if (end < text.length && text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) {
                end--
            }
            val candidate = text.substring(0, end)
            if (candidate.encodeToByteArray().size <= maxBytes) return candidate
            end = if (candidate.encodeToByteArray().size > maxBytes * 2) end / 2 else end - 1
        }
        return ""
    }

    private fun encode(entries: List<CrashLogEntry>): String = buildString {
        for (entry in entries) {
            append(entry.recordedAtMs)
            append(':')
            append(entry.content.length)
            append(':')
            append(entry.content)
        }
    }

    private fun decode(raw: String): List<CrashLogEntry> {
        val result = ArrayList<CrashLogEntry>()
        var cursor = 0
        while (cursor < raw.length) {
            val firstColon = raw.indexOf(':', cursor)
            if (firstColon <= cursor) break
            val secondColon = raw.indexOf(':', firstColon + 1)
            if (secondColon <= firstColon + 1) break
            val timestamp = raw.substring(cursor, firstColon).toLongOrNull() ?: break
            val length = raw.substring(firstColon + 1, secondColon).toIntOrNull() ?: break
            if (length < 0) break
            val start = secondColon + 1
            val end = start + length
            if (end > raw.length) break
            result += CrashLogEntry(recordedAtMs = timestamp, content = raw.substring(start, end))
            cursor = end
        }
        return result
    }

    private fun formatTimestamp(epochMs: Long): String {
        val dt = campusDateTimeOf(epochMs)
        return "${dt.year}-${formatTwoDigits(dt.monthNumber)}-${formatTwoDigits(dt.dayOfMonth)} " +
            "${formatTwoDigits(dt.hour)}:${formatTwoDigits(dt.minute)}:${formatTwoDigits(dt.second)}"
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 10
        const val DEFAULT_MAX_ENTRY_CHARS = 8_000
        const val DEFAULT_MAX_TOTAL_BYTES = 64 * 1024
        private const val KEY_ENTRIES = "entries"
    }
}
